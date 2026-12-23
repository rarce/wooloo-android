package dev.herdroid.ui.terminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The prompts are as Claude Code 2.1.357 draws them; "ordinary text" isn't. */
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
        assertEquals(6..9, foldedOptions(rows))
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
        assertEquals(1..3, foldedOptions(rows))
    }

    @Test fun aPermissionPromptOnlyWhenItsOptionsDoNotFit() {
        assertNull("only its top is missing", foldedOptions(rows("""
             Create a marker file
            ╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌
             touch /home/tester/made && ls -la /home/tester
            ╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌
             Do you want to proceed?
             ❯ 1. Yes
               2. Yes, and allow access to /home/tester and touch
                  /home/tester/made commands
               3. Yes, and switch to auto mode · auto mode handles
                  these prompts for you
               4. No
             ↑ 2 more lines
             tab to amend · esc to cancel
        """)))
        assertEquals(5..9, foldedOptions(rows("""
            ❯ GOBASH x
            ╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌
             touch /home/tester/made && ls -la /home/tester
            ╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌
             Do you want to proceed?
             ❯ 1. Yes
               2. Yes, and allow access to /home/tester and touch
                  /home/tester/made commands
             ↓ 3. Yes, and switch to auto mode · auto mode handles
                  these prompts for you
             ↑ 3 more Waiting for your answer (ctrl+end) ↓
        """)))
    }

    @Test fun withClaudesNoticeOverTheCount() {
        assertEquals(1..4, foldedOptions(rows("""
              How should this be done?
              ❯ 1. Three
                   a
              ↓ 2. One
                   b
              +2 more Waiting for your answer (ctrl+end) ↓
        """)))
        assertEquals(1..6, foldedOptions(rows("""
              How should this be done?
              ❯ 1. Three
                   a
                2. One
                   b
              ↓ 3. Flag
                   c
              Waiting for your answer (ctrl+end) ↓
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
