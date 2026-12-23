package dev.herdroid.ui.session

import dev.herdroid.ui.terminal.capturedScreens
import dev.herdroid.ui.terminal.claudeMultiSelectScreen
import dev.herdroid.ui.components.UnseenPromptException
import dev.herdroid.ui.components.AgentKeyReplies
import dev.herdroid.ui.components.CancelInputs
import dev.herdroid.ui.components.PromptChangedException
import dev.herdroid.ui.components.QuickReply
import dev.herdroid.ui.terminal.ScreenPrompt
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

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

    private val state get() = prompt.state as? PanePrompt.State.Shown
    private val shown: ScreenPrompt? get() = state?.screen
    private suspend fun send(reply: QuickReply, seen: PanePrompt.State.Shown? = state, blocked: Boolean = true) =
        prompt.send(reply, seen, blocked) { sent += it; Result.success(Unit) }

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

    /** Claude's empty input box, one with a draft, an answer with a numbered list, and a shell. */
    @Test fun withNothingAskedEveryKeyGoes() = runTest {
        val screens = capturedScreens("no-prompt")
        assertEquals(12, screens.size)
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
            sent.clear()
            screen = Result.success(drawn.joinToString("\n"))
            val cancels = key.input in CancelInputs
            val result = send(key, seen = null, blocked = false)
            assertEquals("$name ${key.label}", if (cancels) listOf(key.input) else emptyList<String>(), sent)
            if (!cancels) assertTrue("$name ${key.label}", result.exceptionOrNull() is UnseenPromptException)
        }
    }

    @Test fun aPaneThatCannotBeReadGetsNoAnswer() = runTest {
        screen = Result.failure(IOException("offline"))
        for (height in listOf(rows, 0)) for (key in AgentKeyReplies) {
            rows = height
            sent.clear()
            val cancels = key.input in CancelInputs
            assertEquals(key.label, if (cancels) null else "offline",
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

    @Test fun aFailedDeliveryKeepsThePrompt() = runTest {
        prompt.refresh()
        val seen = state
        assertTrue(prompt.send(yes, seen, blocked = true) { Result.failure(IOException("lost")) }.isFailure)
        assertEquals(seen, state)
    }
}
