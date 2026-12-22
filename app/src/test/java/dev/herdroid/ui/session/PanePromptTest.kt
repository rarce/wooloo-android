package dev.herdroid.ui.session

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
    private fun asking(command: String) = "────────────\n$command\nDo you want to proceed?\n❯ 1. Yes\n  2. No"

    private var screen: Result<String> = Result.success(asking("npm test"))
    private var reads = 0
    private val sent = mutableListOf<String>()
    private val prompt = PanePrompt { reads++; screen }
    private val yes = QuickReply("1 Yes", "1")

    private val shown: ScreenPrompt? get() = (prompt.state as? PanePrompt.State.Shown)?.screen
    private suspend fun send(reply: QuickReply, seen: ScreenPrompt? = shown) =
        prompt.send(reply, seen) { sent += it; Result.success(Unit) }

    @Test fun anAnswerGoesOutWhileItsPromptIsStillThere() = runTest {
        prompt.refresh()
        assertEquals("npm test\nDo you want to proceed?", shown?.question)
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
        assertEquals("rm -rf dist\nDo you want to proceed?", shown?.question)
    }

    @Test fun aPromptThatIsGoneOrUnreadableSendsNothing() = runTest {
        prompt.refresh()
        val seen = shown
        screen = Result.failure(IOException("offline"))
        assertEquals("offline", send(yes).exceptionOrNull()?.message)
        screen = Result.success("● Done")
        assertTrue(send(yes).exceptionOrNull() is PromptChangedException)
        assertEquals(PanePrompt.State.Unrecognized, prompt.state)
        assertTrue(send(yes, seen).isFailure)
        assertEquals(emptyList<String>(), sent)
    }

    @Test fun aSecondTapDoesNotAnswerAgain() = runTest {
        prompt.refresh()
        val seen = shown
        launch { send(yes, seen) }
        launch { send(yes, seen) }
        advanceUntilIdle()
        assertEquals(listOf("1"), sent)
    }

    @Test fun enterIsCheckedLikeAnAnswerButCancelAlwaysGoes() = runTest {
        prompt.refresh()
        val seen = shown
        screen = Result.success(asking("rm -rf dist"))
        assertTrue(send(QuickReply("⏎ Enter", "\r"), seen).isFailure)
        assertTrue(send(QuickReply("Esc", "\u001b"), seen).isSuccess)
        assertEquals(listOf("\u001b"), sent)
    }

    @Test fun anUnrecognizedPromptIsReadAgainBeforeGivingUp() = runTest {
        screen = Result.success("Continue? (y/n)")
        prompt.refresh()
        assertEquals(PanePrompt.State.Unrecognized, prompt.state)
        assertEquals(4, reads)
    }

    @Test fun afterAnAnswerTheOldPromptIsNotOfferedWhileItIsStillDrawn() = runTest {
        prompt.refresh()
        send(yes)
        val refresh = launch { prompt.refresh() }
        testScheduler.advanceTimeBy(500)
        assertEquals(PanePrompt.State.Reading, prompt.state)
        screen = Result.success(asking("npm run lint"))
        refresh.join()
        assertEquals("npm run lint\nDo you want to proceed?", shown?.question)
    }

    @Test fun aFailedDeliveryKeepsThePrompt() = runTest {
        prompt.refresh()
        val seen = shown
        assertTrue(prompt.send(yes, seen) { Result.failure(IOException("lost")) }.isFailure)
        assertEquals(seen, shown)
    }
}
