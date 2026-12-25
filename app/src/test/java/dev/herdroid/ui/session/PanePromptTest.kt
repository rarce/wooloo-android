package dev.herdroid.ui.session

import dev.herdroid.connection.PaneKeys
import dev.herdroid.connection.PaneLook
import dev.herdroid.herdr.AgentStatus
import dev.herdroid.ui.components.AgentKeyReplies
import dev.herdroid.ui.components.CancelInputs
import dev.herdroid.ui.components.PromptChangedException
import dev.herdroid.ui.components.QuickReply
import dev.herdroid.ui.components.UncheckedReplyException
import dev.herdroid.ui.components.UnseenPromptException
import dev.herdroid.ui.terminal.ScreenPrompt
import dev.herdroid.ui.terminal.capturedScreens
import dev.herdroid.ui.terminal.claudeMultiSelectScreen
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PanePromptTest {
    /** Synthetic. */
    private fun asking(command: String) =
        "${"─".repeat(40)}\n Bash command\n   $command\n Do you want to proceed?\n ❯ 1. Yes\n   2. No\n\n Esc to cancel"
    private fun question(command: String) = "Bash command\n  $command\nDo you want to proceed?"

    private var screen: Result<String> = Result.success(asking("npm test"))
    private var reads = 0
    private val sent = mutableListOf<String>()
    private var rows = 50
    private val prompt = PanePrompt({ rows }) { lines -> assertTrue("$lines", if (rows > 0) lines == rows else lines > 0); reads++; screen }
    private val yes = QuickReply("1 Yes", "1")
    private val enter = AgentKeyReplies.first { it.input == "\r" }

    private val state get() = prompt.state as? PanePrompt.State.Shown
    private val shown: ScreenPrompt? get() = state?.screen
    private suspend fun send(reply: QuickReply, seen: PanePrompt.State.Shown? = state, blocked: Boolean = true, claude: Boolean = true) =
        prompt.send(reply, seen, { blocked }, claude, open = pressing { sent += it; Result.success(Unit) })

    @Test fun anAnswerGoesOutWhileItsPromptIsStillThere() = runTest {
        prompt.refresh()
        assertEquals(question("npm test"), shown?.question)
        assertTrue(send(yes).isSuccess)
        assertEquals(listOf("1"), sent)
        assertEquals("read once to show it and once to confirm it", 2, reads)
    }

    @Test fun aChangedPromptSendsNothingAndShowsTheNewOne() = runTest {
        prompt.refresh()
        // The same options, for something else.
        screen = Result.success(asking("rm -rf dist"))
        assertTrue(send(yes).exceptionOrNull() is PromptChangedException)
        assertEquals(emptyList<String>(), sent)
        assertEquals(question("rm -rf dist"), shown?.question)
    }

    @Test fun aPromptThatIsGoneOrUnreadableSendsNothing() = runTest {
        prompt.refresh()
        val seen = state
        screen = Result.failure(IOException("offline"))
        assertEquals("offline", send(yes).exceptionOrNull()?.message)
        screen = Result.success("● Done")
        assertTrue(send(yes).exceptionOrNull() is PromptChangedException)
        assertEquals(PanePrompt.State.Unrecognized, prompt.state)
        assertTrue(send(yes, seen).isFailure)
        assertEquals(emptyList<String>(), sent)
    }

    @Test fun anAnswerDoesNotGoToALaterPromptThatReadsTheSame() = runTest {
        prompt.refresh()
        val seen = state
        prompt.refresh() // the agent's status changed
        assertTrue(send(yes, seen).exceptionOrNull() is PromptChangedException)
        assertTrue(send(QuickReply("⏎ Enter", "\r"), seen).isFailure)
        assertEquals(emptyList<String>(), sent)
        assertTrue(send(yes).isSuccess)
    }

    @Test fun aSecondTapDoesNotAnswerAgain() = runTest {
        prompt.refresh()
        val seen = state
        launch { send(yes, seen) }
        launch { send(yes, seen) }
        advanceUntilIdle()
        assertEquals(listOf("1"), sent)
    }

    @Test fun enterIsCheckedLikeAnAnswerButCancelAlwaysGoes() = runTest {
        prompt.refresh()
        val seen = state
        screen = Result.success(asking("rm -rf dist"))
        assertTrue(send(QuickReply("⏎ Enter", "\r"), seen).isFailure)
        assertTrue(send(QuickReply("Esc", "\u001b"), seen).isSuccess)
        assertEquals(listOf("\u001b"), sent)
    }

    @Test fun keysThatCouldAnswerAnUnseenPromptAreRefused() = runTest {
        for (key in AgentKeyReplies) {
            sent.clear()
            val cancels = key.input in CancelInputs
            assertEquals(key.label, cancels, send(key, seen = null).isSuccess)
            assertEquals(key.label, if (cancels) listOf(key.input) else emptyList<String>(), sent)
        }
        assertEquals("nothing was read for it", 0, reads)
    }

    /** Claude's empty input box, drafts and messages that are a numbered list too, answers with one, and a shell. */
    @Test fun withNothingAskedEveryKeyGoes() = runTest {
        val screens = capturedScreens("no-prompt")
        assertEquals(24, screens.size)
        for (height in listOf(rows, 0)) for ((name, drawn) in screens) {
            rows = height
            sent.clear()
            screen = Result.success(drawn.joinToString("\n"))
            for (key in AgentKeyReplies) assertTrue("$name ${key.label}", send(key, seen = null, blocked = false).isSuccess)
            assertEquals(name, AgentKeyReplies.map { it.input }, sent)
        }
    }

    /** Claude's prompts at every width, folded and scrolled ones too, most of which can't be shown. */
    @Test fun aPromptTheStatusDoesNotTellOfYetGetsNoAnswer() = runTest {
        val screens = capturedScreens("claude-labels") + capturedScreens("claude-scrolled") +
            listOf("01-initial", "08-focus-next", "12-review", "20-single-initial", "40-focus-chat", "50-focus-type").associateWith(::claudeMultiSelectScreen)
        assertEquals(65 + 14 + 6, screens.size)
        for (height in listOf(rows, 0)) for ((name, drawn) in screens) for (key in AgentKeyReplies) {
            rows = height
            prompt.forget()
            sent.clear()
            screen = Result.success(drawn.joinToString("\n"))
            val cancels = key.input in CancelInputs
            val result = send(key, seen = null, blocked = false)
            assertEquals("$name ${key.label}", if (cancels) listOf(key.input) else emptyList<String>(), sent)
            if (!cancels) assertTrue("$name ${key.label}", result.exceptionOrNull() is UnseenPromptException)
        }
    }

    @Test fun aPromptFoundByAKeyIsShownAndCanBeAnswered() = runTest {
        assertTrue(send(enter, seen = null, blocked = false).exceptionOrNull() is UnseenPromptException)
        assertTrue(prompt.found)
        assertEquals(question("npm test"), shown?.question)
        assertTrue(send(yes, blocked = false).isSuccess)
        assertEquals(listOf("1"), sent)
        assertFalse("answered", prompt.found)
    }

    @Test fun aSlowPaneIsSaidToBeCheckedAndGivenUpInFiveSeconds() = runTest {
        val pane = CompletableDeferred<Result<String>>()
        val prompt = PanePrompt({ 50 }) { pane.await() }
        suspend fun press(key: QuickReply) = prompt.send(key, null, { false }, open = pressing { sent += it; Result.success(Unit) })
        val first = async { press(enter) }
        testScheduler.advanceTimeBy(400)
        assertFalse(prompt.checking)
        // A second tap neither waits its turn nor goes ahead.
        assertTrue(press(enter).exceptionOrNull() is UncheckedReplyException)
        testScheduler.advanceTimeBy(200)
        assertTrue(prompt.checking)
        testScheduler.advanceTimeBy(4_500)
        assertEquals("Not sent: the pane couldn't be read in time.", first.await().exceptionOrNull()?.message)
        assertFalse(prompt.checking)
        assertEquals(emptyList<String>(), sent)
        pane.complete(Result.success("$ "))
        assertTrue("the next one is checked anew", press(enter).isSuccess)
        assertEquals(listOf("\r"), sent)
    }

    @Test fun aKeyBeingCheckedDoesNotOutliveACancelOrTheSheet() = runTest {
        for (abandon in listOf<suspend (PanePrompt) -> Unit>(
            { it.abandonCheck() }, { it.send(QuickReply("Esc", "\u001b"), null, { false }) { Result.success(Unit) } })) {
            val pane = CompletableDeferred<Result<String>>()
            val prompt = PanePrompt({ 50 }) { pane.await() }
            val first = async { prompt.send(enter, null, { false }, open = pressing { sent += it; Result.success(Unit) }) }
            testScheduler.advanceTimeBy(1_000)
            abandon(prompt)
            assertFalse(prompt.checking)
            pane.complete(Result.success("$ "))
            assertTrue(first.await().exceptionOrNull() is UncheckedReplyException)
            assertEquals(emptyList<String>(), sent)
        }
    }

    /** The pane read for a key is from before the question; the agent's status, or the sheet, knows better by its end. */
    @Test fun aQuestionThatComesWhileTheKeyIsCheckedGetsNoAnswer() = runTest {
        for (refreshed in listOf(true, false)) {
            val reads = mutableListOf<CompletableDeferred<Result<String>>>()
            val prompt = PanePrompt({ 50 }) { CompletableDeferred<Result<String>>().also(reads::add).await() }
            var blocked = false
            val tap = async { prompt.send(enter, null, { blocked }, open = pressing { sent += it; Result.success(Unit) }) }
            testScheduler.runCurrent()
            if (refreshed) {
                val refresh = launch { prompt.refresh() }
                testScheduler.runCurrent()
                reads[1].complete(Result.success(asking("npm test")))
                refresh.join()
                assertTrue(prompt.state is PanePrompt.State.Shown)
            } else blocked = true
            reads[0].complete(Result.success("$ "))
            assertTrue("refreshed $refreshed", tap.await().isFailure)
            assertEquals(emptyList<String>(), sent)
        }
    }

    @Test fun anAnswerBeingConfirmedDoesNotGoToAPromptAskedMeanwhileInTheSameWords() = runTest {
        val reads = mutableListOf<CompletableDeferred<Result<String>>>()
        val prompt = PanePrompt({ 50 }) { CompletableDeferred<Result<String>>().also(reads::add).await() }
        val first = launch { prompt.refresh() }
        testScheduler.runCurrent()
        reads[0].complete(Result.success(asking("npm test")))
        first.join()
        val shown = prompt.state as PanePrompt.State.Shown
        val tap = async { prompt.send(yes, shown, { true }, open = pressing { sent += it; Result.success(Unit) }) }
        testScheduler.runCurrent()
        // The status tells of the next one, which waits for its turn to read.
        val second = launch { prompt.refresh() }
        testScheduler.runCurrent()
        reads[1].complete(Result.success(asking("npm test")))
        assertTrue(tap.await().exceptionOrNull() is PromptChangedException)
        assertEquals(emptyList<String>(), sent)
        testScheduler.runCurrent()
        reads[2].complete(Result.success(asking("npm test")))
        second.join()
        assertTrue(prompt.state is PanePrompt.State.Shown)
    }

    /** The status changes about a frame before the sheet reads again. */
    @Test fun aStatusThatChangedIsEnoughToHoldAnAnswer() = runTest {
        for (during in listOf(true, false)) {
            val reads = mutableListOf<CompletableDeferred<Result<String>>>()
            var turn = 1L
            val prompt = PanePrompt({ 50 }, { PanePrompt.Turn(AgentStatus.BLOCKED, turn) }) { CompletableDeferred<Result<String>>().also(reads::add).await() }
            val first = launch { prompt.refresh() }
            testScheduler.runCurrent()
            reads[0].complete(Result.success(asking("npm test")))
            first.join()
            val shown = prompt.state as PanePrompt.State.Shown
            if (!during) turn++
            val tap = async { prompt.send(yes, shown, { true }, open = pressing { sent += it; Result.success(Unit) }) }
            testScheduler.runCurrent()
            if (during) turn++
            reads[1].complete(Result.success(asking("npm test")))
            assertTrue("during $during", tap.await().exceptionOrNull() is PromptChangedException)
            assertEquals(emptyList<String>(), sent)
            assertTrue("shown as read now", prompt.state is PanePrompt.State.Shown && prompt.state !== shown)
        }
    }

    /** Only what a prompt takes for sure leaves no draft behind. */
    @Test fun onlyAnAnswerToABlockedAgentCountsAsOne() = runTest {
        val answers = mutableListOf<Boolean>()
        suspend fun tap(key: QuickReply, seen: PanePrompt.State.Shown?, blocked: Boolean) = assertTrue(prompt.send(key, seen, { blocked }) { use ->
            use(PaneKeys { _, answer -> answers += answer; Result.success(Unit) })
        }.isSuccess)
        for (blocked in listOf(true, false)) {
            screen = Result.success(asking("npm test"))
            prompt.refresh()
            tap(yes, prompt.state as PanePrompt.State.Shown, blocked)
        }
        tap(QuickReply("Esc", "\u001b"), null, true)
        screen = Result.success("$ ")
        tap(enter, null, false)
        assertEquals(listOf(true, false, false, false), answers)
    }

    /** Read while the agent wasn't in the snapshot, which then has it again. */
    @Test fun anAnswerReadWithoutAStatusGoesOnTheSecondTap() = runTest {
        var turn: PanePrompt.Turn? = null
        val prompt = PanePrompt({ 50 }, { turn }) { Result.success(asking("npm test")) }
        prompt.refresh()
        turn = PanePrompt.Turn(AgentStatus.BLOCKED, 4)
        suspend fun tap() = prompt.send(yes, prompt.state as? PanePrompt.State.Shown, { true }, open = pressing { sent += it; Result.success(Unit) })
        assertTrue(tap().exceptionOrNull() is PromptChangedException)
        assertEquals(emptyList<String>(), sent)
        assertTrue(tap().isSuccess)
        assertEquals(listOf("1"), sent)
    }

    /** Getting to the pane takes a while, and the server knows of a change before the app does. */
    @Test fun whatIsReadWhereTheKeyGoesDecides() = runTest {
        val seen = PanePrompt.Turn(AgentStatus.BLOCKED, 4)
        suspend fun tap(there: String, seq: Long?): Result<Unit> {
            val prompt = PanePrompt({ 50 }, { seen }) { Result.success(asking("npm test")) }
            prompt.refresh()
            return prompt.send(yes, prompt.state as PanePrompt.State.Shown, { true }) { use ->
                use(PaneKeys({ Result.success(PaneLook(asking(there), seq)) }) { input, _ -> sent += input; Result.success(Unit) })
            }
        }
        assertTrue(tap("rm a", 4).exceptionOrNull() is PromptChangedException)
        assertTrue(tap("npm test", 5).exceptionOrNull() is PromptChangedException)
        assertEquals(emptyList<String>(), sent)
        assertTrue(tap("npm test", 4).isSuccess)
        assertTrue(tap("npm test", null).isSuccess)
        assertEquals(listOf("1", "1"), sent)
    }

    @Test fun aPossibleQuestionIsLookedForAgainByTheNextKey() = runTest {
        screen = Result.success("Pick one\n❯ 1. Fix a\n  2. Fix b")
        assertTrue(send(enter, seen = null, blocked = false).exceptionOrNull() is UnseenPromptException.Possible)
        assertTrue(prompt.found)
        screen = Result.success("$ ")
        assertTrue(send(enter, seen = null, blocked = false).isSuccess)
        assertFalse(prompt.found)
        assertEquals(listOf("\r"), sent)
    }

    /** Only Claude's is known: another program can draw a menu like that. */
    @Test fun anotherAgentsMenuIsNotTakenForAnInputBox() = runTest {
        screen = Result.success(capturedScreens("no-prompt").getValue("claude-draftlist-56x30").joinToString("\n"))
        assertTrue(send(enter, seen = null, blocked = false, claude = false).exceptionOrNull() is UnseenPromptException.Possible)
        assertTrue(send(enter, seen = null, blocked = false, claude = true).isSuccess)
    }

    @Test fun aPaneThatCannotBeReadGetsNoAnswer() = runTest {
        screen = Result.failure(IOException("offline"))
        for (height in listOf(rows, 0)) for (key in AgentKeyReplies) {
            rows = height
            sent.clear()
            val cancels = key.input in CancelInputs
            assertEquals(key.label, if (cancels) null else "Not sent: the pane couldn't be read (offline).",
                send(key, seen = null, blocked = false).exceptionOrNull()?.message)
            assertEquals(key.label, if (cancels) listOf(key.input) else emptyList<String>(), sent)
        }
    }

    @Test fun anUnrecognizedPromptIsReadAgainBeforeGivingUp() = runTest {
        screen = Result.success("Continue? (y/n)")
        prompt.refresh()
        assertEquals(PanePrompt.State.Unrecognized, prompt.state)
        assertEquals(4, reads)
    }

    @Test fun withoutThePanesHeightNothingIsRecognized() = runTest {
        rows = 0
        prompt.refresh()
        assertEquals(PanePrompt.State.Unrecognized, prompt.state)
    }

    @Test fun afterAnAnswerTheOldPromptIsNotOfferedWhileItIsStillDrawn() = runTest {
        prompt.refresh()
        send(yes)
        val refresh = launch { prompt.refresh() }
        testScheduler.advanceTimeBy(500)
        assertEquals(PanePrompt.State.Reading, prompt.state)
        screen = Result.success(asking("npm run lint"))
        refresh.join()
        assertEquals(question("npm run lint"), shown?.question)
    }

    /** Answers it, then reads it anew: [last] is what the last of the reads gives, after [meanwhile]. */
    private suspend fun TestScope.answeredAndReadAgain(last: Result<String>, find: Boolean = false, meanwhile: suspend () -> Unit = {}) {
        prompt.refresh()
        send(yes)
        val before = reads
        val refresh = launch { prompt.refresh(find) }
        testScheduler.advanceTimeBy(1_000)
        assertEquals("all but the last", before + 3, reads)
        meanwhile()
        screen = last
        refresh.join()
        assertEquals(before + 4, reads)
    }

    @Test fun aLastReadThatFailsKeepsTheQuestionReadBefore() = runTest {
        answeredAndReadAgain(Result.failure(IOException("lost")))
        assertEquals(question("npm test"), shown?.question)
        screen = Result.success(asking("npm test"))
        assertTrue(send(yes).isSuccess)
    }

    @Test fun butNotOnceItIsGone() = runTest {
        answeredAndReadAgain(Result.success("$ "))
        assertEquals(PanePrompt.State.Unrecognized, prompt.state)
    }

    @Test fun norAfterAKeyWentOut() = runTest {
        answeredAndReadAgain(Result.failure(IOException("lost"))) { send(esc) }
        assertEquals(listOf("1", "\u001b"), sent)
        assertEquals(PanePrompt.State.Unrecognized, prompt.state)
    }

    private val esc = AgentKeyReplies.first { it.input == "\u001b" }

    @Test fun norAfterAnotherKeyWentOut() = runTest {
        answeredAndReadAgain(Result.failure(IOException("lost"))) {
            val pressed = prompt.send(enter, null, { false }, claude = true) { use ->
                use(PaneKeys(press = { input, _ -> sent += input; Result.success(Unit) }, look = { Result.success(PaneLook("$ ")) }))
            }
            assertTrue("$pressed", pressed.isSuccess)
        }
        assertEquals(listOf("1", "\r"), sent)
        assertEquals(PanePrompt.State.Unrecognized, prompt.state)
    }

    /** Reads 400 ms apart: three show the question, the fourth fails. [key] is sent meanwhile. */
    private fun TestScope.keyDuringTheReads(readTakes: Long, key: suspend (PanePrompt) -> Unit): PanePrompt.State {
        val asked = asking("npm test")
        var number = 0
        val prompt = PanePrompt({ 50 }) {
            number++
            delay(readTakes)
            if (number <= 5) Result.success(asked) else Result.failure(IOException("lost"))
        }
        launch {
            prompt.refresh()
            prompt.send(yes, prompt.state as PanePrompt.State.Shown, { true }, open = pressing { Result.success(Unit) })
            launch { key(prompt) }
            prompt.refresh()
        }
        testScheduler.advanceUntilIdle()
        assertEquals("all were read", 6, number)
        return prompt.state
    }

    @Test fun norAfterAKeyThatWentOutDuringThatRead() = runTest {
        // Reads begin at 0, 500, 1000 and 1500 ms, and take 100.
        assertEquals(PanePrompt.State.Unrecognized, keyDuringTheReads(readTakes = 100) {
            delay(1_050)
            it.send(esc, null, { true }, open = pressing { Result.success(Unit) })
        })
    }

    @Test fun norWhileAKeyWasStillOnItsWay() = runTest {
        // Sent before the read at 800 ms begins, it arrives after.
        for (arrives in listOf(Result.success(Unit), Result.failure(IOException("lost")))) assertEquals("$arrives", PanePrompt.State.Unrecognized,
            keyDuringTheReads(readTakes = 0) {
                delay(700)
                it.send(esc, null, { true }, open = pressing { delay(300); arrives })
            })
    }

    @Test fun norWhileItStillIsAtTheEnd() = runTest {
        assertEquals(PanePrompt.State.Unrecognized, keyDuringTheReads(readTakes = 0) {
            delay(900)
            it.send(esc, null, { true }, open = pressing { delay(20_000); Result.success(Unit) })
        })
    }

    @Test fun aKeyFromBeforeThatReadDoesNotMatter() = runTest {
        assertTrue(keyDuringTheReads(readTakes = 0) {
            delay(500)
            it.send(esc, null, { true }, open = pressing { delay(100); Result.success(Unit) })
        } is PanePrompt.State.Shown)
    }

    @Test fun norAfterTheAgentWentOn() = runTest {
        answeredAndReadAgain(Result.failure(IOException("lost"))) { prompt.forget() }
        assertEquals(PanePrompt.State.Unrecognized, prompt.state)
    }

    /** What is still drawn then can be the one that is over. */
    @Test fun aQuestionLookedForIsNotFoundOnceTheAgentWentOn() = runTest {
        answeredAndReadAgain(Result.success(asking("npm test")), find = true)
        assertTrue(prompt.found)
        answeredAndReadAgain(Result.success(asking("npm test")), find = true) { prompt.forget() }
        assertFalse(prompt.found)
    }

    /** For its answers to stay in place, until the read tells. */
    @Test fun theLastPromptIsKeptWhileItIsReadAgainAndNoLonger() = runTest {
        val reads = mutableListOf<CompletableDeferred<Result<String>>>()
        val prompt = PanePrompt({ 50 }) { CompletableDeferred<Result<String>>().also(reads::add).await() }
        suspend fun next(read: Result<String>) { testScheduler.runCurrent(); reads.last().complete(read); testScheduler.runCurrent() }
        var refresh = launch { prompt.refresh() }
        testScheduler.runCurrent()
        assertEquals("nothing was shown", null, prompt.old)
        next(Result.success(asking("npm test")))
        val first = prompt.state as PanePrompt.State.Shown
        // Read again, and given up for another read, as when the connection changes.
        for (again in 1..2) {
            refresh.cancel()
            refresh = launch { prompt.refresh() }
            testScheduler.runCurrent()
            assertEquals(PanePrompt.State.Reading, prompt.state)
            assertTrue(prompt.old === first)
        }
        next(Result.success(asking("rm a")))
        assertEquals(question("rm a"), (prompt.state as PanePrompt.State.Shown).screen.question)
        assertEquals(null, prompt.old)
        // A pane that can't be read tells nothing of it, at the first try.
        refresh = launch { prompt.refresh() }
        testScheduler.runCurrent()
        assertTrue(prompt.old != null)
        next(Result.failure(IOException("offline")))
        assertEquals(null, prompt.old)
        assertEquals(PanePrompt.State.Reading, prompt.state)
        testScheduler.advanceTimeBy(500)
        next(Result.success(asking("npm test")))
        assertTrue(prompt.state is PanePrompt.State.Shown)
        // Nor is it the last one's once the agent went on, before or during the read.
        for (during in listOf(false, true)) {
            if (!during) prompt.forget()
            refresh = launch { prompt.refresh() }
            testScheduler.runCurrent()
            assertEquals(during, prompt.old != null)
            if (during) prompt.forget()
            assertEquals(null, prompt.old)
            next(Result.success(asking("npm test")))
        }
        // What that read ended with is over too, for the next one.
        refresh = launch { prompt.refresh() }
        testScheduler.runCurrent()
        assertEquals(PanePrompt.State.Reading, prompt.state)
        assertEquals(null, prompt.old)
        next(Result.success(asking("npm test")))
        val tap = async { prompt.send(yes, prompt.state as PanePrompt.State.Shown, { true }, open = pressing { Result.success(Unit) }) }
        next(Result.success(asking("npm test")))
        assertTrue(tap.await().isSuccess)
        assertTrue("just answered", prompt.state == PanePrompt.State.Reading && prompt.old != null)
    }

    @Test fun aFailedDeliveryKeepsThePrompt() = runTest {
        prompt.refresh()
        val seen = state
        assertTrue(prompt.send(yes, seen, { true }, open = pressing { Result.failure(IOException("lost")) }).isFailure)
        assertEquals(seen, state)
    }

    private fun pressing(press: suspend (String) -> Result<Unit>): suspend (suspend (PaneKeys) -> Result<Unit>) -> Result<Unit> =
        { use -> use(PaneKeys { input, _ -> press(input) }) }
}
