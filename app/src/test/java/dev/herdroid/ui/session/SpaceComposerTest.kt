package dev.herdroid.ui.session

import androidx.compose.ui.test.performTouchInput
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isOn
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.click
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import dev.herdroid.connection.ConnectionDeps
import dev.herdroid.connection.HerdrConnection
import kotlinx.coroutines.flow.MutableStateFlow
import dev.herdroid.herdr.SessionSnapshot
import dev.herdroid.herdr.KeysUnconfirmedException
import dev.herdroid.connection.PaneKeys
import dev.herdroid.connection.PaneLook
import dev.herdroid.connection.Notifier
import dev.herdroid.data.HostProfile
import dev.herdroid.data.HostRepository
import dev.herdroid.data.KnownHostsStore
import dev.herdroid.data.SecretStore
import dev.herdroid.data.SshKeyManager
import dev.herdroid.herdr.AgentInfo
import dev.herdroid.herdr.AgentStatus
import dev.herdroid.ui.components.ComposerDrafts
import dev.herdroid.ui.terminal.TouchesArriveAtOnce
import dev.herdroid.ui.terminal.capturedScreens
import dev.herdroid.ui.terminal.readQuestion
import dev.herdroid.ui.theme.WoolooMobileTheme
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

/** Answering a blocked agent from its space, where no terminal shows what it asks. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w393dp-h851dp", application = android.app.Application::class)
class SpaceComposerTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val touches = TouchesArriveAtOnce()
    @get:Rule val temporary = TemporaryFolder()

    private val agent = AgentInfo("p1", workspaceId = "w1", tabId = "t1", agent = "claude",
        name = "reviewer", agentStatus = AgentStatus.BLOCKED)
    private val sent = mutableListOf<String>()
    private val opened = mutableListOf<String>()
    private var reads = 0
    /** What a key waits for once it is sent. */
    private var delivering: CompletableDeferred<Unit>? = null
    private lateinit var ui: SessionUi

    /** Synthetic. */
    private fun asking(command: String) = "${"─".repeat(60)}\n Bash command\n   $command\n Do you want to proceed?\n" +
        " ❯ 1. Yes\n   2. No, and tell Claude what to do\n\n Esc to cancel"

    /** Never started: the overlays only need it for their defaults. */
    private fun connection(): HerdrConnection {
        val context = RuntimeEnvironment.getApplication()
        val directory = temporary.newFolder()
        val secrets = SecretStore(context)
        val hosts = HostRepository(File(directory, "hosts.json"))
        val profile = HostProfile(label = "Demo machine", hostname = "demo", demo = true).also(hosts::upsert)
        return HerdrConnection(profile, ConnectionDeps(
            hosts, SshKeyManager(File(directory, "keys.json"), secrets), secrets,
            KnownHostsStore(File(directory, "known-hosts.json")), Notifier(context),
        ))
    }

    private lateinit var shownConnection: HerdrConnection
    /** Another one replaces the whole screen. */
    private var shownScreen by mutableStateOf(0)

    private fun show(agent: AgentInfo = this.agent, reply: Result<Unit> = Result.success(Unit), opening: (HerdrConnection) -> Unit = {}, read: suspend () -> Result<String>) {
        val connection = connection().also { shownConnection = it }
        val drafts = ComposerDrafts()
        compose.setContent {
            key(shownScreen) { WoolooMobileTheme {
                val screen = remember { SnackbarHostState() }
                ui = remember { SessionUi(screen) { _, _ -> } }
                SnackbarHost(screen)
                SessionOverlays(ui, connection, onOpenPane = { opened += it }, drafts = drafts,
                    readPane = { _, _ -> reads++; read() }, screenRows = { _, _ -> 50 }) { _, use ->
                    use(PaneKeys(press = { input, _ -> sent += input; delivering?.await(); reply }, look = { opening(connection); read().map { PaneLook(it) } }))
                }
            } }
        }
        compose.runOnIdle { ui.composeFor = agent }
    }

    private fun waitForText(text: String) = compose.waitUntil(5_000) {
        compose.onAllNodes(hasText(text, substring = true), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    }

    /** Also until its answers take taps. */
    private fun waitForQuestion(text: String) {
        waitForText(text)
        compose.readQuestion()
    }

    private fun assertAnsweringKeys(enabled: Boolean) {
        listOf("⏎ Enter", "y", "n", "⇧Tab").forEach { label ->
            compose.onNodeWithText(label).run { if (enabled) assertIsEnabled() else assertIsNotEnabled() }
        }
        // Cancelling never answers.
        listOf("Esc", "Ctrl‑C").forEach { compose.onNodeWithText(it).assertIsEnabled() }
        val why = compose.onAllNodes(hasText("Enter, y, n and ⇧Tab are off", substring = true)).fetchSemanticsNodes().size
        assertEquals(if (enabled) 0 else 1, why)
    }

    private fun assertNoNumberedAnswers() {
        assertEquals(0, compose.onAllNodes(SemanticsMatcher("a numbered answer") { node ->
            node.config.getOrElse(SemanticsProperties.Text) { emptyList() }.any { it.text.matches(Regex("[1-9]( .*)?")) }
        }, useUnmergedTree = true).fetchSemanticsNodes().size)
    }

    @Test fun theQuestionAndItsOptionsShowAndAnAnswerIsConfirmed() {
        show { Result.success(asking("npm run migrate")) }
        waitForQuestion("npm run migrate")
        compose.onNodeWithText("Bash command", substring = true).assertExists()
        compose.onNodeWithText("2 No, and tell Claude what to do").assertExists()
        compose.onNodeWithText("1 Yes").performClick()
        waitForText("Sent 1 Yes to reviewer")
        compose.runOnIdle { assertEquals(listOf("1"), sent) }
        // Screen readers announce it.
        compose.onNode(hasText("Sent 1 Yes to reviewer") and
            hasAnyAncestor(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)),
            useUnmergedTree = true).assertExists()
    }

    @Test fun aChangedPromptIsShownInsteadOfAnswered() {
        var command = "npm run migrate"
        show { Result.success(asking(command)) }
        waitForQuestion("npm run migrate")
        command = "rm -rf dist"
        compose.onNodeWithText("1 Yes").performClick()
        waitForText("The prompt changed, so nothing was sent.")
        waitForQuestion("rm -rf dist")
        compose.runOnIdle { assertEquals(emptyList<String>(), sent) }
    }

    @Test fun anUnrecognizedPromptOffersTheTerminal() {
        show { Result.success("Continue? (y/n)") }
        waitForText("Open terminal to answer")
        assertNoNumberedAnswers()
        assertAnsweringKeys(enabled = false)
        compose.onNodeWithText("Open terminal to answer").performClick()
        compose.runOnIdle {
            assertEquals(listOf("p1"), opened)
            assertNull(ui.composeFor)
        }
    }

    @Test fun readingNeverBlocksAMessage() {
        val answer = CompletableDeferred<Result<String>>()
        show { answer.await() }
        waitForText("Reading the agent's question…")
        assertNoNumberedAnswers()
        assertAnsweringKeys(enabled = false)
        compose.onNode(hasSetTextAction()).performTextInput("wait")
        compose.onNodeWithContentDescription("Send").assertIsEnabled()
        compose.runOnIdle { answer.complete(Result.success(asking("npm test"))) }
        waitForQuestion("npm test")
        compose.onNodeWithText("wait").assertExists()
        listOf("⏎ Enter", "⇧Tab", "Esc", "Ctrl‑C").forEach { compose.onNodeWithText(it).assertIsEnabled() }
        // They answer nothing in the numbered menu now shown.
        listOf("y", "n").forEach { compose.onNodeWithText(it).assertDoesNotExist() }
    }

    @Test fun aPaneThatCantBeReadTurnsTheAnsweringKeysOff() {
        show { Result.failure(IllegalStateException("offline")) }
        waitForText("Open terminal to answer")
        assertAnsweringKeys(enabled = false)
        compose.onNodeWithText("Esc").performClick()
        compose.runOnIdle { assertEquals(listOf("\u001b"), sent) }
    }

    @Test fun anAgentThatIsNotBlockedHasNoAnswers() {
        show(agent.copy(agentStatus = AgentStatus.IDLE)) { Result.success(asking("npm test")) }
        waitForText("Keys")
        assertNoNumberedAnswers()
        assertAnsweringKeys(enabled = true)
        compose.onNodeWithText("Open terminal to answer").assertDoesNotExist()
        compose.runOnIdle { assertEquals(0, reads) }
    }

    @Test fun aKeyThatWouldAnswerAnUnreportedQuestionShowsItAndKeepsTheDraft() {
        show(agent.copy(agentStatus = AgentStatus.IDLE)) { Result.success(asking("npm run migrate")) }
        waitForText("Keys")
        compose.onNode(hasSetTextAction()).performTextInput("a draft")
        compose.onNodeWithText("⏎ Enter").performClick()
        waitForText("Not sent: the agent is asking something. Answer it here or in its terminal.")
        waitForQuestion("npm run migrate")
        compose.onNodeWithText("a draft").assertExists()
        compose.runOnIdle { assertEquals(emptyList<String>(), sent) }
        compose.onNodeWithText("1 Yes").performClick()
        // Not its notice, which waits for the one before.
        compose.waitUntil(5_000) { compose.runOnIdle { sent == listOf("1") } }
        compose.onNodeWithText("Reading the agent's question…").assertDoesNotExist()
        compose.onNodeWithText("a draft").assertExists()
    }

    /** The status that comes with the connection's snapshot, before the sheet is drawn with it. */
    @Test fun aStatusThatChangesWhileThePaneIsLookedAtHoldsTheAnswer() {
        fun known(connection: HerdrConnection, seq: Long) {
            @Suppress("UNCHECKED_CAST")
            val snapshot = HerdrConnection::class.java.getDeclaredField("_snapshot").apply { isAccessible = true }.get(connection) as MutableStateFlow<SessionSnapshot?>
            snapshot.value = SessionSnapshot(version = "1", agents = listOf(agent.copy(stateChangeSeq = seq)))
        }
        var seq = 7L
        show(agent.copy(stateChangeSeq = seq), opening = { known(it, ++seq) }) { Result.success(asking("npm run migrate")) }
        compose.runOnIdle { known(shownConnection, seq) }
        waitForQuestion("npm run migrate")
        compose.onNodeWithText("1 Yes").performClick()
        waitForText("The prompt changed, so nothing was sent.")
        compose.runOnIdle { assertEquals(emptyList<String>(), sent) }
    }

    @Test fun anUnconfirmedAnswerIsNotCalledFailed() {
        show(reply = Result.failure(KeysUnconfirmedException())) { Result.success(asking("npm run migrate")) }
        waitForQuestion("npm run migrate")
        compose.onNodeWithText("1 Yes").performClick()
        waitForText("Delivery of 1 Yes to reviewer unconfirmed. Check its terminal before sending again.")
        compose.onAllNodes(hasText("failed", substring = true), useUnmergedTree = true).fetchSemanticsNodes().let { assertEquals(0, it.size) }
    }

    /** The key arrived, and the pane goes on to what [next] shows. */
    @Test fun aSecondTapAfterAnUnconfirmedAnswerDoesNotAnswerWhatComesNext() {
        var screen = asking("npm run migrate")
        show(reply = Result.failure(KeysUnconfirmedException())) { Result.success(screen) }
        waitForQuestion("npm run migrate")
        compose.mainClock.autoAdvance = false
        compose.onNodeWithText("1 Yes").performClick()
        compose.waitUntil(5_000) { compose.mainClock.advanceTimeByFrame(); compose.runOnIdle { sent.size == 1 } }
        // Still drawn as it was: off, not gone.
        compose.mainClock.advanceTimeByFrame()
        compose.onNodeWithText("1 Yes").assertIsNotEnabled().performClick()
        compose.runOnIdle { assertEquals(listOf("1"), sent) }
        screen = asking("rm -rf dist")
        compose.mainClock.autoAdvance = true
        waitForQuestion("rm -rf dist")
        compose.onNodeWithText("1 Yes").assertIsEnabled()
        compose.runOnIdle { assertEquals(listOf("1"), sent) }
    }

    @Test fun aQuestionStillWaitingAfterAnUnconfirmedAnswerGetsItsAnswersBack() {
        show(reply = Result.failure(KeysUnconfirmedException())) { Result.success(asking("npm run migrate")) }
        answerTwice()
    }

    @Test fun soDoesOneThatTheStatusDoesNotTellOf() {
        show(agent.copy(agentStatus = AgentStatus.IDLE), Result.failure(KeysUnconfirmedException())) { Result.success(asking("npm run migrate")) }
        waitForText("Keys")
        compose.onNodeWithText("⏎ Enter").performClick()
        answerTwice()
    }

    /** Quick [taps], the later ones while the first is on its way; every notice shown until long after. */
    private fun noticesAfter(taps: Int): Set<String> {
        waitForQuestion("npm run migrate")
        compose.mainClock.autoAdvance = false
        repeat(taps) { compose.onNodeWithText("1 Yes").performClick() }
        compose.runOnIdle { delivering?.complete(Unit) }
        val notices = mutableSetOf<String>()
        repeat(150) {
            compose.mainClock.advanceTimeBy(100)
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(100))
            compose.runOnIdle { ui.visibleSnackbar.currentSnackbarData?.let { notices += it.visuals.message } }
        }
        return notices
    }

    @Test fun tapsAfterAnUnconfirmedAnswerDoNotSayThatNothingWasSent() {
        delivering = CompletableDeferred()
        show(reply = Result.failure(KeysUnconfirmedException())) { Result.success(asking("npm run migrate")) }
        assertEquals(setOf("Delivery of 1 Yes to reviewer unconfirmed. Check its terminal before sending again."), noticesAfter(taps = 3))
        compose.runOnIdle { assertEquals(listOf("1"), sent) }
    }

    @Test fun aTapOnAQuestionThatReallyChangedStillSaysSo() {
        var screen = asking("npm run migrate")
        show { Result.success(screen) }
        waitForQuestion("npm run migrate")
        screen = asking("rm -rf dist")
        assertEquals(setOf("The prompt changed, so nothing was sent."), noticesAfter(taps = 1))
        compose.runOnIdle { assertEquals(emptyList<String>(), sent) }
    }

    private fun answerTwice() {
        waitForQuestion("npm run migrate")
        for (taps in 1..2) {
            compose.waitUntil(5_000) {
                compose.onAllNodes(hasText("1 Yes") and androidx.compose.ui.test.isEnabled()).fetchSemanticsNodes().isNotEmpty()
            }
            compose.readQuestion()
            compose.onNodeWithText("1 Yes").performClick()
            compose.waitUntil(5_000) { compose.runOnIdle { sent == List(taps) { "1" } } }
        }
    }

    @Test fun oneItCannotShowLeadsToTheTerminalUntilItIsGone() {
        var screen = capturedScreens("claude-scrolled").getValue("bash-56x11").joinToString("\n")
        show(agent.copy(agentStatus = AgentStatus.IDLE)) { Result.success(screen) }
        waitForText("Keys")
        compose.onNodeWithText("⏎ Enter").performClick()
        waitForText("Not sent: the pane may be showing a question. Open its terminal to check.")
        waitForText("Open terminal to answer")
        assertNoNumberedAnswers()
        compose.runOnIdle { assertEquals(emptyList<String>(), sent) }
        // The keys stay on: the next one looks again.
        assertAnsweringKeys(enabled = true)
        screen = "$ "
        compose.onNodeWithText("⏎ Enter").performClick()
        compose.waitUntil(5_000) { compose.runOnIdle { sent == listOf("\r") } }
        compose.onNodeWithText("Open terminal to answer").assertDoesNotExist()
    }

    @Test fun aSlowCheckTurnsTheKeysOffAndEndsWithTheSheet() {
        val pane = CompletableDeferred<Result<String>>()
        show(agent.copy(agentStatus = AgentStatus.IDLE)) { pane.await() }
        waitForText("Keys")
        compose.onNodeWithText("⏎ Enter").performClick()
        waitForText("Checking the pane…")
        listOf("⏎ Enter", "y", "n", "⇧Tab").forEach { compose.onNodeWithText(it).assertIsNotEnabled() }
        listOf("Esc", "Ctrl‑C").forEach { compose.onNodeWithText(it).assertIsEnabled() }
        compose.runOnIdle { ui.composeFor = null }
        compose.waitForIdle()
        compose.runOnIdle { pane.complete(Result.success("$ ")) }
        waitForText("Not sent:")
        compose.runOnIdle { assertEquals(emptyList<String>(), sent) }
    }

    @Test fun anAgentThatStartsAskingWithTheSheetOpenTurnsTheKeysOff() {
        val answer = CompletableDeferred<Result<String>>()
        show(agent.copy(agentStatus = AgentStatus.IDLE)) { answer.await() }
        waitForText("Keys")
        assertAnsweringKeys(enabled = true)
        compose.onNode(hasSetTextAction()).performTextInput("draft")
        compose.runOnIdle { ui.composeFor = agent }
        waitForText("Reading the agent's question…")
        assertAnsweringKeys(enabled = false)
        compose.runOnIdle { answer.complete(Result.success(asking("npm test"))) }
        waitForQuestion("npm test")
        compose.onNodeWithText("1 Yes").assertIsEnabled()
        compose.onNodeWithText("draft").assertExists()
    }

    @Test fun aFailedReplyIsNotReportedAsSent() {
        show(reply = Result.failure(IllegalStateException("connection lost"))) { Result.success(asking("npm test")) }
        waitForQuestion("npm test")
        compose.onNodeWithText("1 Yes").performClick()
        waitForText("Send to reviewer failed: connection lost")
        assertTrue(compose.onAllNodes(hasText("Sent", substring = true), useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
    }

    @Test fun checkedOptionsAreMarked() {
        val prompt = dev.herdroid.ui.terminal.PromptOptions(listOf(
            dev.herdroid.ui.terminal.PromptOption(1, "Apple", focused = true, checked = true),
            dev.herdroid.ui.terminal.PromptOption(2, "Banana", checked = false)))
        assertEquals(listOf("1 Apple" to true, "2 Banana" to false), paneAnswers(prompt, claude = true).map { it.label to it.checked })
    }

    @Test fun aPressThatEndsOnAnotherPromptSendsNothing() {
        var screen = asking("npm run migrate")
        show { Result.success(screen) }
        waitForQuestion("npm run migrate")
        compose.onNodeWithText("1 Yes").performTouchInput { down(center) }
        screen = asking("npm run deploy")
        compose.runOnIdle { ui.composeFor = agent.copy(stateChangeSeq = agent.stateChangeSeq + 1) }
        waitForQuestion("npm run deploy")
        compose.onNodeWithText("1 Yes").performTouchInput { up() }
        compose.waitForIdle()
        compose.runOnIdle { assertEquals(emptyList<String>(), sent) }
    }

    @Test fun anAnswerThatMayGoOnOffersTheTerminal() {
        show { Result.success(asking("npm run migrate").replace("   2. No", "   2. Yes, and allow a\n\n      and b commands\n   3. No")) }
        waitForText("Open terminal")
        assertNoNumberedAnswers()
    }

    @Test fun aPressDoesNotAnswerTheNextPromptThatReadsTheSame() {
        show { Result.success(asking("npm test")) }
        waitForQuestion("npm test")
        compose.onNodeWithText("1 Yes").performTouchInput { down(center) }
        val before = reads
        compose.runOnIdle { ui.composeFor = agent.copy(stateChangeSeq = agent.stateChangeSeq + 1) }
        compose.waitUntil(5_000) { reads > before }
        waitForText("1 Yes")
        compose.readQuestion()
        compose.onNodeWithText("1 Yes").performTouchInput { up() }
        compose.waitForIdle()
        compose.runOnIdle { assertEquals(emptyList<String>(), sent) }
        compose.onNodeWithText("1 Yes").performClick()
        // Not its notice, which waits for the one before.
        compose.waitUntil(5_000) { compose.runOnIdle { sent == listOf("1") } }
    }

    private val chips = listOf("1 Yes", "2 No, and tell Claude what to do", "⏎ Enter", "Esc", "⇧Tab", "Ctrl‑C")
    private val answering = chips - listOf("Esc", "Ctrl‑C")
    private fun places() = chips.map { compose.onNodeWithText(it).getBoundsInRoot() }
    private fun asksAgain(seq: Long) = compose.runOnIdle { ui.composeFor = agent.copy(stateChangeSeq = agent.stateChangeSeq + seq) }

    private fun nothingMovesWhileReadingAgain(fontScale: Float) {
        RuntimeEnvironment.setFontScale(fontScale)
        var pane = CompletableDeferred(Result.success(asking("npm test")))
        show { pane.await() }
        waitForQuestion("npm test")
        val before = places()
        pane = CompletableDeferred()
        asksAgain(1)
        waitForText("Reading the agent's question…")
        assertEquals(before, places())
        // Off for a screen reader too, which is told why.
        answering.forEach { compose.onNodeWithText(it).assertIsNotEnabled() }
        listOf("Esc", "Ctrl‑C").forEach { compose.onNodeWithText(it).assertIsEnabled() }
        compose.onNode(hasText("Reading the agent's question…") and SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)).assertExists()
        // A press that ends after it was read is none either: it began on the last question.
        for (chip in answering) compose.onNodeWithText(chip).performTouchInput { down(center); up() }
        compose.onNodeWithText("1 Yes").performTouchInput { down(center) }
        compose.runOnIdle { pane.complete(Result.success(asking("npm test"))) }
        compose.waitUntil(5_000) { compose.onAllNodes(hasText("Reading the agent's question…")).fetchSemanticsNodes().isEmpty() }
        assertEquals(before, places())
        compose.onNodeWithText("1 Yes").performTouchInput { up() }
        compose.waitForIdle()
        compose.runOnIdle { assertEquals(emptyList<String>(), sent) }
        chips.forEach { compose.onNodeWithText(it).assertIsEnabled() }
        compose.readQuestion()
        compose.onNodeWithText("1 Yes").performClick()
        compose.waitUntil(5_000) { compose.runOnIdle { sent == listOf("1") } }
    }

    @Test @Config(qualifiers = "w320dp-h900dp") fun nothingMovesWhileTheQuestionIsReadAgain() = nothingMovesWhileReadingAgain(1f)

    @Test @Config(qualifiers = "w320dp-h1600dp") fun nothingMovesWhileTheQuestionIsReadAgainAtLargeText() = nothingMovesWhileReadingAgain(2f)

    @Test fun aPressFromBeforeItIsReadAgainSendsNothing() {
        var pane = CompletableDeferred(Result.success(asking("npm test")))
        show { pane.await() }
        waitForQuestion("npm test")
        for ((seq, chip) in answering.withIndex()) {
            compose.onNodeWithText(chip).performTouchInput { down(center) }
            pane = CompletableDeferred()
            asksAgain(seq + 1L)
            waitForText("Reading the agent's question…")
            compose.onNodeWithText(chip).performTouchInput { up() }
            compose.waitForIdle()
            compose.runOnIdle { assertEquals(chip, emptyList<String>(), sent); pane.complete(Result.success(asking("npm test"))) }
            compose.waitUntil(5_000) { compose.onAllNodes(hasText("Reading the agent's question…")).fetchSemanticsNodes().isEmpty() }
            compose.readQuestion()
        }
    }

    @Test fun answersThatCannotBeReadAgainDoNotStay() {
        var pane = CompletableDeferred(Result.success(asking("npm test")))
        show { pane.await() }
        waitForQuestion("npm test")
        pane = CompletableDeferred()
        asksAgain(1)
        waitForText("Reading the agent's question…")
        compose.runOnIdle { pane.complete(Result.failure(IllegalStateException("offline"))) }
        waitForText("Open terminal to answer")
        assertNoNumberedAnswers()
        // Another read brings them back.
        pane = CompletableDeferred(Result.success(asking("npm run lint")))
        asksAgain(2)
        waitForQuestion("npm run lint")
        compose.onNodeWithText("1 Yes").assertIsEnabled()
        // The agent goes on.
        compose.runOnIdle { ui.composeFor = agent.copy(agentStatus = AgentStatus.WORKING, stateChangeSeq = agent.stateChangeSeq + 3) }
        compose.waitForIdle()
        assertNoNumberedAnswers()
    }

    /** Quick taps go on after the first one answered. */
    private fun tapsOnTheNextQuestion(next: String) {
        var screen = asking("npm test")
        show { Result.success(screen) }
        waitForText("npm test")
        compose.onNodeWithText("1 Yes").performClick()
        compose.waitForIdle()
        compose.runOnIdle { assertEquals("it has just appeared", emptyList<String>(), sent) }
        compose.readQuestion()
        val before = reads
        compose.onNodeWithText("1 Yes").performClick()
        compose.waitUntil(5_000) { compose.runOnIdle { sent.size == 1 } }
        screen = asking(next)
        // The pane still shows the same text for a while when it is asked again.
        compose.waitUntil(10_000) {
            reads > before + 1 && compose.onAllNodes(hasText("1 Yes") and androidx.compose.ui.test.isEnabled()).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("1 Yes").performClick()
        compose.waitForIdle()
        compose.runOnIdle { assertEquals(listOf("1"), sent) }
        compose.readQuestion()
        compose.onNodeWithText("1 Yes").performClick()
        compose.waitUntil(5_000) { compose.runOnIdle { sent.size == 2 } }
    }

    @Test fun boxesCanBeTickedWhileTheLastOneGoesOut() {
        fun form(vararg ticked: Int) = "${"─".repeat(60)}\n  Ask · Pick\n\n  Which ones?\n" + listOf("Red", "Blue", "Type something").mapIndexed { i, label ->
            "  ${if (i == 0) "❯" else " "} ${i + 1}. [${if (i + 1 in ticked) "✔" else " "}] $label"
        }.joinToString("\n") + "\n       Submit\n\n  ↑/↓ to navigate · space to toggle · esc to cancel"
        show { Result.success(form(*sent.map { it.toInt() }.toIntArray())) }
        waitForQuestion("Which ones?")
        delivering = CompletableDeferred()
        compose.onNodeWithText("1 Red").performClick()
        compose.waitUntil(5_000) { compose.runOnIdle { sent.size == 1 } }
        listOf("Submit", "3 Type something", "⏎ Enter").forEach { compose.onNodeWithText(it).assertIsNotEnabled() }
        compose.onNodeWithText("2 Blue").assertIsEnabled().performClick()
        compose.runOnIdle { delivering!!.complete(Unit) }
        compose.waitUntil(5_000) { compose.runOnIdle { sent == listOf("1", "2") } }
        waitForTick(1)
        waitForTick(2)
        compose.waitUntil(5_000) { compose.onAllNodes(hasText("Submit") and androidx.compose.ui.test.isEnabled()).fetchSemanticsNodes().isNotEmpty() }
    }

    /** A multi-select with what [sent] ticked, each box a moment after its key. */
    private var drawnAt = mutableListOf<Long>()
    private fun multiSelect(labels: List<String>, described: Boolean = true): String {
        val now = compose.mainClock.currentTime
        while (drawnAt.size < sent.size) drawnAt += now + 200
        val ticked = sent.filterIndexed { i, _ -> drawnAt[i] <= now }.groupBy { it }.filter { it.value.size % 2 == 1 }.keys
        return "${"─".repeat(60)}\n  Ask · Pick\n\n  Which ones?\n" + labels.mapIndexed { i, label ->
            "  ${if (i == 0) "❯" else " "} ${i + 1}. [${if ("${i + 1}" in ticked) "✔" else " "}] $label" + if (described) "\n         as in ${label.lowercase()}" else ""
        }.joinToString("\n") + "\n    ${labels.size + 1}. [ ] Type something\n       Submit\n\n  ↑/↓ to navigate · space to toggle · esc to cancel"
    }

    private val colors = listOf("Red", "Blue", "Lime", "Gold")
    private fun box(number: Int) = compose.onNode(hasText("$number ${colors[number - 1]}", substring = true) and androidx.compose.ui.test.hasClickAction())

    /** The first one is written, but the pane doesn't show it yet. */
    @Test fun aBoxCanBeTickedWhileTheLastOneIsReadBack() {
        var drawn = false
        show { Result.success(if (drawn) multiSelect(colors) else multiSelect(colors).replace("✔", " ")) }
        waitForQuestion("Which ones?")
        box(1).performClick()
        compose.waitUntil(5_000) { compose.runOnIdle { sent.size == 1 } }
        compose.onNodeWithText("Reading the agent's question…").assertExists()
        compose.onNodeWithText("Submit").assertIsNotEnabled()
        box(2).assertIsEnabled().performClick()
        compose.runOnIdle { drawn = true }
        compose.waitUntil(5_000) { compose.runOnIdle { sent == listOf("1", "2") } }
        waitForTick(2)
    }

    private fun waitForTick(number: Int) = compose.waitUntil(5_000) {
        compose.onAllNodes(isOn() and hasText("$number ${colors[number - 1]}")).fetchSemanticsNodes().isNotEmpty()
    }

    /** A screen reader tells it as the state of a box, without the mark, which would say it twice. */
    @Test fun aBoxTellsWhetherItIsTicked() {
        show { Result.success(multiSelect(colors)) }
        waitForQuestion("Which ones?")
        val checkbox = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Checkbox)
        box(1).assert(checkbox).assertIsOff().performClick()
        waitForTick(1)
        val said = box(1).assert(checkbox).fetchSemanticsNode().config[SemanticsProperties.Text].map { it.text }
        assertEquals(listOf("1 Red"), said)
        box(2).assertIsOff()
        compose.onNodeWithText("Submit").assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.ToggleableState))
    }

    /** Four boxes tapped 250 ms apart, where a notice would come over the question or over them. */
    private fun allCountWhereThereIsLittleRoom() {
        show { delay(100); Result.success(multiSelect(colors)) }
        waitForQuestion("Which ones?")
        box(1).performScrollTo()
        compose.mainClock.autoAdvance = false
        for (number in 1..4) {
            // Where it is, whatever is over it.
            val at = box(number).fetchSemanticsNode().boundsInRoot.center
            compose.onAllNodes(androidx.compose.ui.test.isRoot()).let { it[it.fetchSemanticsNodes().lastIndex] }.performTouchInput { click(at) }
            compose.mainClock.advanceTimeBy(250)
        }
        compose.mainClock.autoAdvance = true
        compose.waitUntil(5_000) { compose.onAllNodes(isOn()).fetchSemanticsNodes().size == 4 }
        compose.runOnIdle { assertEquals(listOf("1", "2", "3", "4"), sent) }
        assertEquals(0, compose.onAllNodes(hasText("Sent", substring = true), useUnmergedTree = true).fetchSemanticsNodes().size)
    }

    @Test @Config(qualifiers = "w891dp-h411dp-land") fun quickTicksAllCountInLandscape() = allCountWhereThereIsLittleRoom()

    @Test @Config(qualifiers = "w360dp-h640dp") fun quickTicksAllCountAtLargeText() {
        RuntimeEnvironment.setFontScale(2f)
        allCountWhereThereIsLittleRoom()
    }

    /** A failure is still told. */
    @Test fun aTickThatFailsSaysSo() {
        show(reply = Result.failure(dev.herdroid.herdr.KeysNotSentException("not connected."))) { Result.success(multiSelect(colors)) }
        waitForQuestion("Which ones?")
        box(1).performClick()
        waitForText("not connected.")
    }

    /** Closed by [leave] with the first box on its way and three to go. */
    private fun closedWhileTicking(leave: () -> Unit) {
        show { Result.success(multiSelect(colors)) }
        waitForQuestion("Which ones?")
        delivering = CompletableDeferred()
        (1..4).forEach { box(it).performClick() }
        compose.waitUntil(5_000) { compose.runOnIdle { sent.size == 1 } }
        compose.runOnIdle(leave)
        waitForText("Not all boxes were ticked: the sheet closed first.")
        assertEquals(1, compose.onAllNodes(hasText("Not all boxes", substring = true) or hasText("Not sent", substring = true), useUnmergedTree = true).fetchSemanticsNodes().size)
        compose.runOnIdle { ui.composeFor = agent }
        waitForText("Reading the agent's question…")
        // Over the sheet that now covers the screen, not left under it.
        compose.waitUntil(5_000) {
            compose.onAllNodes(hasText("Not all boxes were ticked", substring = true) and hasAnyAncestor(isDialog())).fetchSemanticsNodes().size == 1
        }
        compose.mainClock.advanceTimeBy(3_000)
        assertEquals("the older one is still being written", 0, compose.onAllNodes(hasText("Which ones?", substring = true)).fetchSemanticsNodes().size)
        compose.runOnIdle { delivering!!.complete(Unit) }
        waitForQuestion("Which ones?")
        box(1).assertIsOn()
        compose.onNodeWithText("Submit").assertIsEnabled()
        box(2).performClick()
        compose.waitUntil(5_000) { compose.runOnIdle { sent.size > 1 } }
        compose.runOnIdle { assertEquals(listOf("1", "2"), sent) }
    }

    @Test fun closingWhileTickingDropsTheRestAndSaysSo() = closedWhileTicking { ui.composeFor = null }

    /** As when the activity is recreated, or the space is left. */
    @Test fun soDoesAScreenThatGoesAway() = closedWhileTicking { shownScreen++ }

    /** With a row that is just full while nothing is ticked, and descriptions, which put the boxes in the question too. */
    private fun nothingMovesWhileTicking(fontScale: Float) {
        RuntimeEnvironment.setFontScale(fontScale)
        val labels = listOf("Red", "Blue", "Lime", "Gold", "Type something else")
        var ticked = emptySet<Int>()
        fun form() = "${"─".repeat(60)}\n  Ask · Pick\n\n  Which ones?\n" + labels.mapIndexed { i, label ->
            "  ${if (i == 0) "❯" else " "} ${i + 1}. [${if (i + 1 in ticked) "✔" else " "}] $label" + if (i < 4) "\n         ${label.lowercase()}" else ""
        }.joinToString("\n") + "\n       Submit\n\n  ↑/↓ to navigate · space to toggle · esc to cancel"
        show { ticked = sent.fold(emptySet()) { all, key -> key.toInt().let { if (it in all) all - it else all + it } }; Result.success(form()) }
        waitForQuestion("Which ones?")
        fun chip(number: Int) = compose.onNode(hasText("$number ${labels[number - 1]}", substring = true) and androidx.compose.ui.test.hasClickAction())
        fun places() = (1..5).map { chip(it).getBoundsInRoot() } + (listOf("Submit", "Esc").map { compose.onNodeWithText(it).getBoundsInRoot() })
        val before = places()
        var marked = emptySet<Int>()
        for (number in listOf(1, 2, 3, 4, 1, 4)) {
            chip(number).performClick()
            marked = if (number in marked) marked - number else marked + number
            compose.waitUntil(5_000) {
                compose.onAllNodes(isOn()).fetchSemanticsNodes().size == marked.size
            }
            assertEquals("with $marked", before, places())
        }
    }

    @Test @Config(qualifiers = "w411dp-h1600dp") fun nothingMovesWhileTicking() = nothingMovesWhileTicking(1f)

    @Test @Config(qualifiers = "w411dp-h2400dp") fun nothingMovesWhileTickingAtLargeText() = nothingMovesWhileTicking(2f)

    @Test fun quickTapsDoNotAnswerTheNextQuestion() = tapsOnTheNextQuestion("rm -rf dist")

    @Test fun norOneThatReadsTheSame() = tapsOnTheNextQuestion("npm test")
}
