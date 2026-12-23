package dev.herdroid.ui.terminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The first three as Claude Code 2.1.357 draws them, blank rows and rules included. */
class FoldedOptionsTest {
    private fun rows(text: String) = text.trimIndent().lines()

    @Test fun theOptionsAndTheirCount() {
        val rows = rows("""
            ❯ GOASK x

            ────────────────────────────────────────────────────────
              Ask · Split

              How should this be done?
              ❯ 1. Three
                   a
              ↓ 2. One
                   b
              +2 more options
              ↑/↓ to navigate · enter to select · esc to cancel
        """)
        assertEquals(6..10, foldedOptions(rows))
    }

    @Test fun furtherDownTheList() {
        val rows = rows("""
              How should this be done?
              ↑ 3. Flag
                   c
              ❯ 4. Type something else
              +2 more options
              ↑/↓ to navigate · enter to submit · esc to cancel
        """)
        assertEquals(1..4, foldedOptions(rows))
    }

    @Test fun notAPermissionPromptThatDroppedItsTop() {
        assertNull(foldedOptions(rows("""
             Create a marker file
            ╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌
             touch /home/tester/made && ls -la /home/tester
            ╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌
             Do you want to proceed?
             ❯ 1. Yes
             ↓ 2. Yes, and allow access to /home/tester and touch
                  /home/tester/made commands
             ↑ 2 more lines
             tab to amend · esc to cancel
        """)))
    }

    @Test fun notOrdinaryText() {
        assertNull(foldedOptions(rows("1. First\n2. Second\nand there are +2 more options in the docs")))
        assertNull("no list above it", foldedOptions(rows("1. First\n\n+2 more options")))
        assertNull("no marker", foldedOptions(rows("1. First\n2. Second\n+2 more options")))
        assertNull("history", foldedOptions(rows("❯ 1. First\n+2 more options\n" + "text\n".repeat(9))))
        assertNull(foldedOptions(emptyList()))
    }
}
