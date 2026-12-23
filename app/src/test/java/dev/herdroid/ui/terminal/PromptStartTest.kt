package dev.herdroid.ui.terminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Where the prompt on screen begins, which the terminal shows when the quick answers cover part of it. */
class PromptStartTest {
    private val rule = "─".repeat(56)
    private val dashes = "╌".repeat(56)

    /** Claude Code 2.1.357's permission prompt at phone width, from herdr-core. */
    private fun bash(command: String = " touch /home/tester/made-by-agent && ls -la") = listOf(
        "❯ GOBASH 1", "", rule, " Bash command", " Create a marker file", dashes, command, "  /home/tester", dashes,
        " Do you want to proceed?", " ❯ 1. Yes", "   2. Yes, and allow access to /home/tester and touch",
        "      /home/tester/made-by-agent commands", "   3. No", "", " tab to amend · esc to cancel",
    )

    private fun start(rows: List<String>) = readPrompt(rows).second?.start
    private fun asks(rows: List<String>) = readPrompt(rows).second?.asks

    @Test fun aPermissionPromptStartsAboveItsDashedRules() {
        assertEquals(2, start(bash()))
        // The excerpt still stops at the nearest one, as before.
        assertEquals(listOf("Do you want to proceed?"), parsePrompt(bash().asSequence()).excerpt)
    }

    @Test fun aQuestionStartsAtItsRule() {
        val question = listOf("❯ go", rule, "  Ask · Split", "", " │ How do you want me to", " │ split the work?",
            " ❯ 1. Three pull requests", "      Smaller reviews", "   2. One", "", " enter to select")
        assertEquals(1, start(question))
        for (name in listOf("01-initial", "09-q2-after-next", "20-single-initial")) {
            val rows = claudeMultiSelectScreen(name)
            val top = start(rows)
            assertEquals(name, true, top != null && rows[top].startsWith("───"))
        }
    }

    @Test fun aBoxedPromptStartsAtItsTop() {
        assertEquals(1, start(listOf("output", "╭──────────────────╮", "│ Allow this?      │", "│ › 1) Yes         │",
            "│   2) No          │", "╰──────────────────╯")))
    }

    @Test fun aStartThatCannotBeToldIsNotGuessed() {
        // No edge, an edge of something else, its top scrolled off, and rules of two widths.
        assertNull(start(listOf("Allow this?", " ❯ 1. Yes", "   2. No")))
        assertNull(start(listOf(rule, "• I looked at the files", "", "  Run this?", " ❯ 1. Yes", "   2. No")))
        assertNull(start(bash().drop(3)))
        assertNull(start(listOf("│ Allow this?      │", "│ › 1) Yes         │", "│   2) No          │", "╰──────────────────╯")))
        assertNull(start(listOf(rule + "────") + bash()))
        assertNull(readPrompt(listOf(rule, " nothing asked")).second)
    }

    @Test fun whatItAsksTellsItFromTheNextOneButNotHowItIsDrawn() {
        assertNotEquals(asks(bash()), asks(bash(" rm -rf build && ls -la")))
        val focusMoved = bash().map { it.replace(" ❯ 1.", "   1.").replace("   3.", " ❯ 3.") }
        assertEquals(asks(bash()), asks(focusMoved))
        assertEquals("rewrapped", asks(bash()), asks(bash().flatMap {
            if (it.startsWith(" touch")) listOf(" touch /home/tester/made-by", " -agent && ls -la") else listOf(it)
        }))
        assertEquals("ticked", asks(claudeMultiSelectScreen("01-initial")), asks(claudeMultiSelectScreen("02-after-digit2")))
    }
}
