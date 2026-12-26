package dev.herdroid.ui.terminal

import dev.herdroid.ui.components.CancelInputs
import dev.herdroid.herdr.AgentStatus
import dev.herdroid.ui.components.AgentKeyReplies
import dev.herdroid.terminal.PromptAsks
import dev.herdroid.connection.ConnectionStatus
import dev.herdroid.ui.components.PromptChangedException
import dev.herdroid.ui.components.QuickReply
import dev.herdroid.herdr.TerminalOpenException
import dev.herdroid.herdr.TerminalStream
import dev.herdroid.ssh.CommandChannel
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.util.concurrent.CopyOnWriteArrayList

@OptIn(ExperimentalCoroutinesApi::class)
class TerminalRecoveryTest {
    private val connection = FakeConnection()
    private lateinit var controller: TerminalController

    @Before fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        controller = TerminalController(connection, "pane")
    }
    @After fun tearDown() {
        controller.dispose()
        connection.opened.forEach { it.close() }
        Dispatchers.resetMain()
    }

    @Test(timeout = 10_000) fun promptOptionsAreReadFromEveryFrameWithoutAToggle(): Unit = runBlocking {
        startLive()
        assertEquals(PromptOptions(), controller.promptOptions)
        // "❯ 1. Yes\r\n  2. No"
        connection.opened.last().record("""{"type":"terminal.frame","width":80,"height":24,"full":true,"bytes":"4p2vIDEuIFllcw0KICAyLiBObw=="}""")
        await { controller.promptOptions.options.isNotEmpty() }
        assertEquals(listOf(1, 2), controller.promptOptions.options.map { it.number })
        assertEquals(1, controller.promptOptions.options.single { it.focused }.number)
    }

    @Test(timeout = 10_000) fun channelFailureWhileConnectedRetriesThePaneWithoutStealingControl(): Unit = runBlocking {
        startLive()
        connection.opened.last().remote.close()
        // A pane-level failure: the pane retries by itself and the host is never touched.
        await { connection.opened.size == 2 }
        assertEquals(ConnectionStatus.Connected, connection.status.value)
        assertFalse(connection.takeovers.last())
        connection.opened.last().record("""{"type":"terminal.closed","reason":"use --takeover"}""")
        await { controller.state is PaneState.Busy }
        assertTrue((controller.state as PaneState.Busy).afterReconnect)
        assertEquals(2, connection.opened.size)
        controller.open(takeover = true)
        await { connection.opened.size == 3 }
        assertTrue(connection.takeovers.last())
    }

    @Test(timeout = 15_000) fun refusedOpensRetryThenOfferReconnectOnAConnectedHost(): Unit = runBlocking {
        connection.refuse = 10
        controller.onGridSize(80, 24, 8, 16)
        await(8_000) { controller.state is PaneState.Closed }
        assertEquals(PaneState.Closed("open refused", interrupted = true), controller.state)
        assertEquals(4, connection.attempts)
        assertEquals(PaneRecovery.Actions(controller.state), recoveryUi(connection.status.value, controller.state))
        connection.refuse = 0
        controller.open()
        await { connection.opened.size == 1 }
    }

    @Test(timeout = 10_000) fun sshFailureBeforeChannelCloseRecoversAndKeepsObserveMode(): Unit = runBlocking {
        startLive(observe = true)
        reconnect()
        await { connection.opened.size == 2 }
        assertTrue(connection.observers.last())
        assertFalse(connection.takeovers.last())
        connection.opened.last().frame()
        await { controller.state == PaneState.Live }
    }

    @Test(timeout = 10_000) fun closedPaneIsRecheckedAfterSshReconnectWithoutTakingControl(): Unit = runBlocking {
        startLive()
        connection.opened.last().record("""{"type":"terminal.closed","reason":"pane exited"}""")
        await { controller.state == PaneState.Closed("pane exited") }
        // While the host is away the pane only waits; the banner owns recovery.
        connection.status.value = ConnectionStatus.Reconnecting(1, "fixture", 0)
        assertEquals(PaneState.Offline, controller.state)
        connection.status.value = ConnectionStatus.Connected
        await { connection.opened.size == 2 }
        assertFalse(connection.takeovers.last())
        connection.opened.last().record("""{"type":"terminal.closed","reason":"pane exited"}""")
        await { controller.state == PaneState.Closed("pane exited") }
        assertEquals(2, connection.opened.size)
    }

    @Test(timeout = 10_000) fun takenOverPaneIsWatchedUntilTheUserTakesControlBack(): Unit = runBlocking {
        startLive()
        connection.opened.last().record("""{"type":"terminal.closed","reason":"taken over"}""")
        // No modal: the pane reopens as a watcher right away, without taking control back.
        await { connection.opened.size == 2 }
        assertTrue(connection.observers.last())
        assertFalse(connection.takeovers.last())
        assertTrue(controller.readOnly)
        assertTrue(controller.controlMoved)
        connection.opened.last().frame()
        await { controller.state == PaneState.Live }

        controller.takeControl()
        await { connection.opened.size == 3 }
        assertTrue(connection.takeovers.last())
        assertFalse(connection.observers.last())
        assertFalse(controller.readOnly)
        assertFalse(controller.controlMoved)
    }

    @Test(timeout = 10_000) fun aComposerReplyIsOnlySentToALivePaneInControl(): Unit = runBlocking {
        val esc = QuickReply("Esc", "\u001b")
        val lock = AnswerLock { 0L }
        assertTrue("not open yet", controller.sendReply(esc, claude = true, lock).isFailure)
        startLive()
        assertTrue(controller.sendReply(esc, claude = true, lock).isSuccess)
        controller.setObserveOnly(true)
        assertTrue("watching", controller.sendReply(esc, claude = true, lock).isFailure)
        connection.status.value = ConnectionStatus.Reconnecting(1, "fixture", 0)
        assertEquals(PaneState.Offline, controller.state)
        assertTrue("offline", controller.sendReply(esc, claude = true, lock).isFailure)
    }

    /** Draws "❯ 1. Yes / 2. No" on the open pane. */
    private suspend fun drawPrompt() {
        connection.opened.last().record("""{"type":"terminal.frame","width":80,"height":24,"full":true,"bytes":"4p2vIDEuIFllcw0KICAyLiBObw=="}""")
        await { controller.promptOptions.options.isNotEmpty() }
    }

    @Test(timeout = 10_000) fun aComposerAnswerIsOnlySentWhileItsPromptIsOnScreen(): Unit = runBlocking {
        startLive()
        drawPrompt()
        val stale = controller.sendReply(QuickReply("2 Maybe", "2"), claude = true, AnswerLock { 0L })
        assertTrue(stale.exceptionOrNull() is PromptChangedException)
        assertTrue(controller.sendReply(QuickReply("2 No", "2"), claude = true, AnswerLock { 0L }).isSuccess)
    }

    @Test(timeout = 10_000) fun aDoubleTapOnAComposerAnswerSendsOnce(): Unit = runBlocking {
        startLive()
        drawPrompt()
        for (claude in listOf(true, false)) {
            var now = 0L
            val lock = AnswerLock { now }
            val yes = QuickReply("1 Yes", "1")
            assertTrue(controller.sendReply(yes, claude, lock).isSuccess)
            now += 200
            val second = controller.sendReply(yes, claude, lock)
            assertEquals("Not sent: the last input is still going through.", second.exceptionOrNull()?.message)
            // The quick answers over the terminal wait too, and the keys that cancel don't.
            assertFalse(lock.digit(controller.promptOptions, 1, claude) { error("sent") })
            assertTrue(controller.sendReply(QuickReply("Esc", "\u001b"), claude, lock).isSuccess)
            now += AdvancePendingMillis
            assertTrue(controller.sendReply(yes, claude, lock).isSuccess)
        }
    }

    @Test(timeout = 10_000) fun quickTicksInTheComposerAllGoOutAndSubmitWaits(): Unit = runBlocking {
        startLive()
        val rows = "❯ 1. [ ] Red\r\n  2. [ ] Blue\r\n  3. [ ] Type something\r\n     Submit"
        connection.opened.last().record("""{"type":"terminal.frame","width":80,"height":24,"full":true,"bytes":"${java.util.Base64.getEncoder().encodeToString(rows.toByteArray())}"}""")
        await { controller.promptOptions.advance != null }
        var now = 0L
        val lock = AnswerLock { now }
        val (red, blue, field, submit) = composerAnswers(controller.promptOptions, claude = true)
        assertEquals(listOf(1, 2, null, null), listOf(red, blue, field, submit).map { it.ticks })
        for (reply in listOf(red, blue, blue)) assertTrue(controller.sendReply(reply, claude = true, lock).isSuccess)
        assertEquals("Not sent: the last input is still going through.", controller.sendReply(submit, claude = true, lock).exceptionOrNull()?.message)
        now += StaleInputMillis
        assertTrue(controller.sendReply(submit, claude = true, lock).isSuccess)
    }

    @Test(timeout = 10_000) fun choosingToWatchReleasesTheModifiers(): Unit = runBlocking {
        startLive()
        val changes = armModifiers()
        controller.toggleWatching()
        assertTrue(controller.readOnly)
        assertModifiersReleased()
        assertTrue("The bar was not told", changes() > 0)
        controller.takeControl()
        assertModifiersReleased()
    }

    @Test(timeout = 10_000) fun losingControlReleasesTheModifiers(): Unit = runBlocking {
        startLive()
        val changes = armModifiers()
        connection.opened.last().record("""{"type":"terminal.closed","reason":"taken over"}""")
        await { connection.opened.size == 2 }
        assertTrue(controller.readOnly)
        assertModifiersReleased()
        assertTrue("The bar was not told", changes() > 0)
        controller.takeControl()
        assertModifiersReleased()
    }

    /** Locks Ctrl, arms Alt and Shift; returns how many changes the bar was told of since. */
    private fun armModifiers(): () -> Int {
        var changes = 0
        with(controller.modifiers) {
            ctrl = true; ctrlLocked = true; alt = true; shift = true
            onChange = { changes++ }
        }
        return { changes }
    }

    private fun assertModifiersReleased() = with(controller.modifiers) {
        assertFalse(ctrl || alt || shift || ctrlLocked || altLocked || shiftLocked)
    }

    @Test(timeout = 10_000) fun takeoverIsNotUndoneBySshRecovery(): Unit = runBlocking {
        startLive()
        connection.opened.last().record("""{"type":"terminal.closed","reason":"taken over"}""")
        await { connection.opened.size == 2 }
        connection.opened.last().frame()
        await { controller.state == PaneState.Live }
        connection.status.value = ConnectionStatus.Reconnecting(1, "fixture", 0)
        assertEquals(PaneState.Offline, controller.state)
        connection.status.value = ConnectionStatus.Connected
        // The reopen keeps watching instead of taking the pane back.
        await { connection.opened.size == 3 }
        assertTrue(connection.observers.last())
        assertFalse(connection.takeovers.last())
        assertTrue(controller.controlMoved)
    }

    @Test(timeout = 10_000) fun choosingToWatchIsNotReportedAsMovedControl(): Unit = runBlocking {
        startLive(observe = true)
        assertTrue(controller.readOnly)
        assertFalse(controller.controlMoved)
    }

    @Test(timeout = 15_000) fun streamThatRendersOneFrameAndDiesRunsOutOfRetries(): Unit = runBlocking {
        connection.flapping = true
        controller.onGridSize(80, 24, 8, 16)
        await(10_000) { controller.state is PaneState.Closed }
        assertTrue((controller.state as PaneState.Closed).interrupted)
        assertEquals("The first open and three retries", 4, connection.opened.size)
        assertEquals(PaneRecovery.Actions(controller.state), recoveryUi(connection.status.value, controller.state))
        delay(600)
        assertEquals(4, connection.opened.size)
    }

    @Test(timeout = 10_000) fun watchersOpenAtThePaneSizeAndFollowItsChanges(): Unit = runBlocking {
        controller.setPaneSize(147, 50)
        startLive(observe = true)
        assertEquals(147 to 50, connection.sizes.last())
        // A wider desktop pane reopens the watcher at its new size, without the loading state.
        controller.setPaneSize(180, 50)
        assertEquals(PaneState.Live, controller.state)
        await { connection.opened.size == 2 }
        assertEquals(180 to 50, connection.sizes.last())
        assertTrue(connection.observers.last())
        assertFalse(connection.takeovers.last())
        // Bursts settle into one reopen; an unchanged size reopens nothing.
        controller.setPaneSize(150, 50)
        controller.setPaneSize(180, 50)
        delay(400)
        assertEquals(2, connection.opened.size)
    }

    @Test(timeout = 10_000) fun aPaneSizeThatArrivesWhileOpeningIsAppliedOnceLive(): Unit = runBlocking {
        controller.setObserveOnly(true)
        controller.onGridSize(80, 24, 8, 16)
        await { connection.opened.size == 1 }
        assertEquals(80 to 24, connection.sizes.last())
        assertEquals(PaneState.Opening, controller.state)
        controller.setPaneSize(147, 50)
        delay(300)
        assertEquals(1, connection.opened.size)
        connection.opened.last().frame()
        await { connection.opened.size == 2 }
        assertEquals(147 to 50, connection.sizes.last())
        connection.opened.last().frame()
        await { controller.state == PaneState.Live }
        delay(400)
        assertEquals("Exactly one reopen", 2, connection.opened.size)
    }

    @Test(timeout = 10_000) fun aPaneSizeThatArrivesDuringTheFirstOpenDebounceIsUsedDirectly(): Unit = runBlocking {
        controller.setObserveOnly(true)
        controller.onGridSize(80, 24, 8, 16)
        controller.setPaneSize(147, 50)
        await { connection.opened.size == 1 }
        assertEquals(147 to 50, connection.sizes.last())
        connection.opened.last().frame()
        await { controller.state == PaneState.Live }
        delay(400)
        assertEquals(1, connection.opened.size)
    }

    @Test(timeout = 10_000) fun theMenusTakeControlTakesOver(): Unit = runBlocking {
        startLive(observe = true)
        controller.toggleWatching()
        await { connection.opened.size == 2 }
        assertTrue(connection.takeovers.last())
        assertFalse(controller.readOnly)
        connection.opened.last().frame()
        await { controller.state == PaneState.Live }
        controller.toggleWatching()
        await { connection.opened.size == 3 }
        assertTrue(connection.observers.last())
        assertFalse(connection.takeovers.last())
    }

    @Test(timeout = 10_000) fun controllersKeepSizingThePaneToTheView(): Unit = runBlocking {
        controller.setPaneSize(147, 50)
        startLive()
        assertEquals(80 to 24, connection.sizes.last())
        controller.setPaneSize(180, 50)
        delay(400)
        assertEquals(1, connection.opened.size)
    }

    @Test fun observeSizeUsesThePaneWithinHerdrsLimits() {
        assertEquals(80 to 24, observeSize(80, 24, null))
        assertEquals(147 to 50, observeSize(80, 24, 147 to 50))
        assertEquals(80 to 30, observeSize(80, 30, 40 to 10))
        assertEquals(512 to 128, observeSize(80, 24, 900 to 300))
        assertEquals(300 to 218, observeSize(80, 24, 300 to 300))
        assertTrue(isOversizeFrame(147, 24, 80, 24))
        assertTrue("taller only", isOversizeFrame(80, 50, 80, 24))
        assertFalse(isOversizeFrame(80, 24, 80, 24))
        assertFalse(isOversizeFrame(147, 50, 0, 0))
    }

    @Test fun onlyAViewThatLostRowsKeepsTheWatchersStream() {
        assertFalse(needsObserveReopen(80 to 24, 80 to 24, paneChanged = false))
        assertFalse("keyboard opened", needsObserveReopen(80 to 24, 80 to 14, paneChanged = false))
        assertTrue("pane shrank", needsObserveReopen(80 to 50, 80 to 40, paneChanged = true))
        assertTrue("view grew", needsObserveReopen(80 to 14, 80 to 24, paneChanged = false))
        assertTrue("narrower", needsObserveReopen(80 to 24, 60 to 24, paneChanged = false))
    }

    @Test(timeout = 10_000) fun aWatcherKeepsItsStreamWhenTheKeyboardShrinksTheView(): Unit = runBlocking {
        startLive(observe = true)
        controller.onGridSize(80, 14, 8, 16)
        delay(400)
        assertEquals(1, connection.opened.size)
        controller.onGridSize(80, 30, 8, 16)
        await { connection.opened.size == 2 }
        assertEquals(80 to 30, connection.sizes.last())
    }

    private suspend fun startLive(observe: Boolean = false) {
        if (observe) controller.setObserveOnly(true)
        controller.onGridSize(80, 24, 8, 16)
        await { connection.opened.isNotEmpty() }
        connection.opened.last().frame()
        await { controller.state == PaneState.Live }
    }
    private suspend fun reconnect() {
        connection.status.value = ConnectionStatus.Reconnecting(1, "fixture", 0)
        await { controller.state == PaneState.Offline }
        connection.status.value = ConnectionStatus.Connected
    }
    @Test(timeout = 10_000) fun graphicsQueryRepliesGoBackToTheStream(): Unit = runBlocking {
        startLive()
        // ESC _ G i=31,s=1,v=1,a=q,t=d,f=24;AAAA ESC \ (the kitty graphics support query)
        val query = java.util.Base64.getEncoder().encodeToString("\u001b_Gi=31,s=1,v=1,a=q,t=d,f=24;AAAA\u001b\\".toByteArray())
        connection.opened.last().record("""{"type":"terminal.frame","width":80,"height":24,"bytes":"$query"}""")
        await { connection.replies.isNotEmpty() }
        assertEquals(listOf("\u001b_Gi=31;OK\u001b\\"), connection.replies)
    }

    private suspend fun await(timeoutMs: Long = 3000, condition: () -> Boolean) = withTimeout(timeoutMs) {
        while (!condition()) delay(5)
    }

    private class FakeConnection : TerminalConnection {
        override val status = MutableStateFlow<ConnectionStatus>(ConnectionStatus.Connected)
        override val isLive get() = status.value == ConnectionStatus.Connected
        val opened = CopyOnWriteArrayList<Channel>()
        val takeovers = CopyOnWriteArrayList<Boolean>()
        val observers = CopyOnWriteArrayList<Boolean>()
        val sizes = CopyOnWriteArrayList<Pair<Int, Int>>()
        val replies = CopyOnWriteArrayList<String>()
        /** What went as an answer ([TerminalStream.tryAnswer]) and what as typed, in order. */
        val inputs = CopyOnWriteArrayList<String>()
        @Volatile var refuse = 0
        /** Each stream renders one frame, then its channel dies without terminal.closed. */
        @Volatile var flapping = false
        @Volatile var attempts = 0
        override suspend fun openTerminal(paneId: String, cols: Int, rows: Int, takeover: Boolean,
                                          readOnly: Boolean, scope: CoroutineScope): TerminalStream {
            attempts++
            if (refuse-- > 0) throw TerminalOpenException("open refused")
            val channel = Channel()
            takeovers += takeover
            sizes += cols to rows
            observers += readOnly
            opened += channel
            val stream = TerminalStream.fromChannel(channel, scope, readOnly).also {
                if (flapping) scope.launch(Dispatchers.IO) { channel.frame(); delay(50); channel.remote.close() }
            }
            return object : TerminalStream by stream {
                override fun reply(bytes: ByteArray) { replies += bytes.decodeToString() }
                override fun input(text: String) { inputs += "typed $text"; stream.input(text) }
                override fun tryInput(text: String) = stream.tryInput(text).also { inputs += "typed $text" }
                override fun tryAnswer(text: String) = stream.tryAnswer(text).also { inputs += "answer $text" }
            }
        }
    }
    private class Channel : CommandChannel {
        override val stdout = PipedInputStream(8192)
        val remote = PipedOutputStream(stdout)
        override val stdin = ByteArrayOutputStream()
        override val stderr = byteArrayOf().inputStream()
        @Volatile override var isOpen = true
        fun record(value: String) { remote.write((value + "\n").toByteArray()); remote.flush() }
        fun frame() = record("""{"type":"terminal.frame","width":80,"height":24,"bytes":"cmVhZHk="}""")
        override fun close() { isOpen = false; runCatching { remote.close() }; runCatching { stdout.close() } }
    }

    /** Core takes a typed digit for a draft and holds the next message: only the answers go as answers. */
    @Test(timeout = 10_000) fun theComposerSendsAnswersAsAnswersAndKeysAsTyped(): Unit = runBlocking {
        startLive()
        drawPrompt()
        val lock = AnswerLock { 0L }
        assertTrue(controller.sendReply(QuickReply("2 No", "2"), claude = true, lock).isSuccess)
        assertTrue(controller.sendReply(QuickReply("Esc", "\u001b"), claude = true, lock).isSuccess)
        assertEquals(listOf("answer 2", "typed \u001b"), connection.inputs.toList())
    }

    @Test(timeout = 10_000) fun anAnswerThatAdvancesGoesAsAnAnswer(): Unit = runBlocking {
        startLive()
        connection.opened.last().record(frame("❯ 1. [ ] Apple\r\n  2. [ ] Banana\r\n     Next\r\n  3. Chat about this"))
        await { controller.promptOptions.advanceInput != null }
        val shown = controller.promptOptions
        val submit = composerAnswers(shown, claude = true).last()
        assertTrue(controller.sendReply(submit, claude = true, AnswerLock { 0L }).isSuccess)
        assertEquals(listOf("answer ${shown.advanceInput}"), connection.inputs.toList())
    }

    @Test(timeout = 10_000) fun whatComesInWhileAnsweringIsAnAnswerAndNothingElseIs(): Unit = runBlocking {
        startLive()
        controller.input("a")
        assertEquals(true, controller.asAnswer { controller.input("1"); true })
        controller.input("b")
        assertEquals(listOf("typed a", "answer 1", "typed b"), connection.inputs.toList())
    }

    private fun frame(text: String) = buildJsonObject {
        put("type", "terminal.frame"); put("width", 80); put("height", 24); put("full", true)
        put("bytes", java.util.Base64.getEncoder().encodeToString(text.toByteArray()))
    }.toString()

    @Test(timeout = 10_000) fun aComposerAnswerToAnotherPromptWithTheSameLabelsIsNotSent(): Unit = runBlocking {
        startLive()
        drawPrompt()
        val now = controller.promptOptions
        val before = now.copy(asks = PromptAsks("another command"))
        val no = QuickReply("2 No", "2")
        assertTrue(controller.sendReply(no, claude = true, AnswerLock { 0L }, before).exceptionOrNull() is PromptChangedException)
        assertTrue(controller.sendReply(no, claude = true, AnswerLock { 0L }, now).isSuccess)
    }

    @Test(timeout = 10_000) fun aComposerEnterOnlyAnswersThePromptItWasShownWith(): Unit = runBlocking {
        startLive()
        drawPrompt()
        val now = controller.promptOptions
        val before = now.copy(asks = PromptAsks("another command"))
        fun send(label: String, shown: PromptOptions) =
            controller.sendReply(AgentKeyReplies.first { it.label == label }, claude = true, AnswerLock { 0L }, shown)
        assertTrue(send("⏎ Enter", before).exceptionOrNull() is PromptChangedException)
        assertTrue(send("Esc", before).isSuccess)
        assertTrue(send("⏎ Enter", now).isSuccess)
    }

    @Test(timeout = 10_000) fun aFrameWithClaudesNoticeOverAnOptionDoesNotStopTheNextOnes(): Unit = runBlocking {
        startLive()
        val rows = " Do you want to proceed?\r\n   1. Yes\r\n   2. Yes, always\r\n ❯ 3. No   Waiting for your answer (ctrl+end) ↓"
        val bytes = java.util.Base64.getEncoder().encodeToString(rows.toByteArray())
        connection.opened.last().record("""{"type":"terminal.frame","width":80,"height":4,"full":true,"bytes":"$bytes"}""")
        await { controller.promptOptions.options.size == 3 }
        assertEquals("No", controller.promptOptions.options.last().label)
        drawPrompt()
        await { controller.promptOptions.options.size == 2 }
        assertEquals(PaneState.Live, controller.state)
    }

    @Test(timeout = 10_000) fun aComposerKeyPressedWithoutAPromptDoesNotAnswerOneThatCameUp(): Unit = runBlocking {
        startLive()
        val before = controller.promptOptions
        assertTrue(before.options.isEmpty())
        fun send(reply: QuickReply) = controller.sendReply(reply, claude = true, AnswerLock { 0L }, before)
        for (key in AgentKeyReplies) assertTrue(key.label, send(key).isSuccess)
        drawPrompt()
        for (key in AgentKeyReplies) {
            val result = send(key)
            if (key.input in CancelInputs) assertTrue(key.label, result.isSuccess)
            else assertTrue(key.label, result.exceptionOrNull() is PromptChangedException)
        }
    }

    @Test(timeout = 10_000) fun aComposerAnswerDoesNotGoToAPromptThatReadsTheSame(): Unit = runBlocking {
        startLive()
        drawPrompt()
        val before = controller.promptOptions
        fun draw(text: String) = connection.opened.last().record("""{"type":"terminal.frame","width":80,"height":24,"full":true,"bytes":"${
            java.util.Base64.getEncoder().encodeToString(text.toByteArray())}"}""")
        fun send(reply: QuickReply, shown: PromptOptions) = controller.sendReply(reply, claude = true, AnswerLock { 0L }, shown)
        val no = QuickReply("2 No", "2")
        val enter = AgentKeyReplies.first { it.label == "⏎ Enter" }
        draw("✽ Hashing…")
        draw("❯ 1. Yes\r\n  2. No")
        await {
            // Read once: the frame without a prompt can come in between.
            val now = controller.promptOptions
            now.options.isNotEmpty() && now != before
        }
        assertEquals(before.options, controller.promptOptions.options)
        assertTrue(send(no, before).exceptionOrNull() is PromptChangedException)
        assertTrue(send(enter, before).exceptionOrNull() is PromptChangedException)
        assertTrue(send(no, controller.promptOptions).isSuccess)
        assertTrue(send(enter, controller.promptOptions).isSuccess)
        // Neither does one read before the agent's status changed.
        val shown = controller.promptOptions
        controller.agentStatus(AgentStatus.BLOCKED, 1)
        assertEquals("the first status is no change", shown, controller.promptOptions)
        controller.agentStatus(AgentStatus.BLOCKED, 3)
        assertTrue(send(no, shown).exceptionOrNull() is PromptChangedException)
        assertTrue(send(no, controller.promptOptions).isSuccess)
    }

    @Test(timeout = 10_000) fun aComposerAnswerReadBeforeTheStreamReopenedIsNotSentToAPromptThatReadsTheSame(): Unit = runBlocking {
        startLive()
        drawPrompt()
        val before = controller.promptOptions
        val no = QuickReply("2 No", "2")
        connection.opened.last().remote.close()
        await { connection.opened.size == 2 }
        drawPrompt()
        assertEquals(before.options, controller.promptOptions.options)
        // What was missed in between can be the answer to that prompt, and another one.
        assertTrue(controller.sendReply(no, claude = true, AnswerLock { 0L }, before).exceptionOrNull() is PromptChangedException)
        // Its chip stays up while the stream is down.
        val enter = AgentKeyReplies.first { it.label == "⏎ Enter" }
        assertTrue(controller.sendReply(enter, claude = true, AnswerLock { 0L }, before).exceptionOrNull() is PromptChangedException)
        assertTrue(controller.sendReply(no, claude = true, AnswerLock { 0L }, controller.promptOptions).isSuccess)
    }
}
