package dev.herdroid.ui.terminal

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dev.herdroid.connection.PaneText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Select from history: what the read gives, and only what is known to be missing. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class TerminalHistoryDialogTest {
    @get:Rule val compose = createComposeRule()

    private fun lines(n: Int, width: Int = 1) = List(n) { "x".repeat(width) }.joinToString("\n")

    @Test fun onCoreTheNoteSaysWhatCoreSays() {
        assertEquals("All the pane keeps, up to 2000 lines above its screen.",
            historyView(PaneText(lines(30), 2000, complete = true, how = "history", core = true), false).note)
        assertEquals("Part of it may be missing.",
            historyView(PaneText(lines(30), 2000, complete = false, how = "history", core = true), false).note)
        fun why(why: String) = historyView(PaneText(lines(30), 2000, complete = false, how = "screen", why = why, core = true), false).note
        assertEquals("Only the screen: a full-screen program isn't read further while it works.", why("working"))
        assertEquals("Only the screen: a full-screen program isn't read further while it asks something.", why("blocked"))
        assertEquals("Only the screen: the program couldn't be read whole just now.", why("error"))
        assertEquals("Only the screen.", why("something new"))
    }

    @Test fun aFullScreenProgramOnCoreGetsItsScreenAloneAndSaysSo() {
        val view = historyView(PaneText("row 1\nrow 2", 0, complete = true, how = "screen", core = true), fullScreen = true)
        assertEquals("row 1\nrow 2", view.text)
        assertEquals("A full-screen program is up: only its screen is read, so as not to scroll it.", view.note)
    }

    @Test fun onClassicOnlyWhatIsCertain() {
        // Long lines are lines, not rows; fewer than asked for may still not be all there is.
        assertEquals("", historyView(PaneText(lines(40, width = 200), 2000), false).note)
        assertEquals("The last 2000 lines.", historyView(PaneText(lines(2000), 2000), false).note)
        // Blank lines trimmed off the ends don't make a full read look short.
        assertEquals("The last 2000 lines.", historyView(PaneText(lines(1995) + "\n\n\n\n\n", 2000), false).note)
        assertEquals("A full-screen program is up: this may not be what it shows.", historyView(PaneText("a", 2000), true).note)
    }

    @Test fun theViewKeepsToAFewHundredThousandCharactersAndSaysWhatItLeftOut() {
        val view = historyView(PaneText(lines(2000, width = 2000), 2000, complete = true, how = "history", core = true), false)
        assertTrue(view.text.length <= HistoryChars)
        assertEquals(99, view.text.lines().size)
        assertTrue(view.note, view.note.endsWith("Showing the last 99 of the 2000 lines read, to keep this view quick."))
    }

    @Test fun aLastLineOverTheLimitShowsItsEnd() {
        val line = "a".repeat(HistoryChars) + "the end"
        val view = historyView(PaneText("before\n$line", 2000, complete = true, how = "history", core = true), false)
        assertEquals(line.takeLast(HistoryChars), view.text)
        assertTrue(view.text.endsWith("the end"))
        assertTrue(view.note, view.note.endsWith("Showing the end of its last line, ${line.length} characters long, to keep this view quick."))
    }

    @Test fun itShowsTheReadAndAtMost2000Lines() {
        var asked = 0
        compose.setContent {
            TerminalHistoryDialog({ false }, load = { asked++; Result.success(PaneText(List(2500) { "line $it" }.joinToString("\n"), 2000)) }, onDismiss = {})
        }
        compose.waitForIdle()
        assertEquals(1, asked)
        compose.onNodeWithText("The last 2000 lines.", substring = true).assertExists()
        compose.onNodeWithText("line 2499", substring = true).assertExists()
        compose.onNodeWithText("line 499\n", substring = true).assertDoesNotExist()
    }

    @Test fun aFailedReadCanBeTriedAgain() {
        var attempts = 0
        compose.setContent {
            TerminalHistoryDialog({ false }, load = {
                if (attempts++ == 0) Result.failure(java.io.IOException("timed out")) else Result.success(PaneText("\n  \n\nolder\nlines\n\n", 2000))
            }, onDismiss = {})
        }
        compose.waitForIdle()
        compose.onNodeWithText("Couldn't read the history: timed out").assertExists()
        compose.onNodeWithText("Retry").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("older\nlines").assertExists()
    }
}
