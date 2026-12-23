package dev.herdroid.ui.session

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
    private val prompt = PanePrompt({ rows }) { lines -> assertEquals(rows, lines); reads++; screen }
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

    @Test fun withNothingAskedEveryKeyGoes() = runTest {
        screen = Result.success("● Done.\n\n${"─".repeat(40)}\n❯ \n${"─".repeat(40)}")
        for (key in AgentKeyReplies) assertTrue(key.label, send(key, seen = null, blocked = false).isSuccess)
        assertEquals(AgentKeyReplies.map { it.input }, sent)
    }

    @Test fun aPromptTheStatusDoesNotTellOfYetGetsNoAnswer() = runTest {
        for (key in AgentKeyReplies) {
            sent.clear()
            val cancels = key.input in CancelInputs
            val result = send(key, seen = null, blocked = false)
            assertEquals(key.label, cancels, result.isSuccess)
            if (!cancels) assertTrue(key.label, result.exceptionOrNull() is UnseenPromptException)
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
