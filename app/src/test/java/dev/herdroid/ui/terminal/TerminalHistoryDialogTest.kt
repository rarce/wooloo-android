package dev.herdroid.ui.terminal

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Select from history: what the read gives, and what it says is missing. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class TerminalHistoryDialogTest {
    @get:Rule val compose = createComposeRule()

    @Test fun theNoteSaysWhatIsMissing() {
        assertEquals("Nothing is kept above this screen.", historyNote("a\nb", 40, fullScreen = false))
        assertEquals("All the pane keeps: older lines aren't kept.", historyNote(List(300) { "x" }.joinToString("\n"), 40, false))
        assertEquals("The last 2000 lines.", historyNote(List(2000) { "x" }.joinToString("\n"), 40, false))
        assertEquals("A full-screen program is up: this is the text before it, not the program's. Nothing is kept above this screen.",
            historyNote("a", 40, fullScreen = true))
    }

    @Test fun itShowsTheReadAndAtMost2000Lines() {
        var asked = 0
        compose.setContent {
            TerminalHistoryDialog(40, fullScreen = false, load = { asked++; Result.success(List(2500) { "line $it" }.joinToString("\n")) }, onDismiss = {})
        }
        compose.waitForIdle()
        assertEquals(1, asked)
        compose.onNodeWithText("The last 2000 lines.").assertExists()
        compose.onNodeWithText("line 2499", substring = true).assertExists()
        compose.onNodeWithText("line 499\n", substring = true).assertDoesNotExist()
    }

    @Test fun aFailedReadCanBeTriedAgain() {
        var attempts = 0
        compose.setContent {
            TerminalHistoryDialog(40, fullScreen = false, load = {
                if (attempts++ == 0) Result.failure(java.io.IOException("timed out")) else Result.success("\n  \n\nolder\nlines\n\n")
            }, onDismiss = {})
        }
        compose.waitForIdle()
        compose.onNodeWithText("Couldn't read the history: timed out").assertExists()
        compose.onNodeWithText("Retry").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Nothing is kept above this screen.").assertExists()
        compose.onNodeWithText("older\nlines").assertExists()
    }
}
