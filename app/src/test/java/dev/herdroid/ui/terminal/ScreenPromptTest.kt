package dev.herdroid.ui.terminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** An agent's prompt read from its pane's recent text (`pane.read`), instead of from a live terminal. */
class ScreenPromptTest {
    private val rule = "─".repeat(40)

    private fun permission(command: String) = listOf(
        rule, " Bash command", "", "   $command", "", " Do you want to proceed?",
        " ❯ 1. Yes", "   2. No, and tell Claude what to do differently (esc)", "", " Esc to cancel · Tab to amend",
    )

    private fun read(vararg blocks: List<String>) = parseScreenPrompt(blocks.toList().flatten().joinToString("\n"))

    @Test fun showsWhatThePromptIsAbout() {
        val prompt = read(listOf("● Running the migration", ""), permission("npm run migrate"))!!
        assertEquals(listOf("Bash command", "  npm run migrate", "Do you want to proceed?"), prompt.question.lines())
        assertEquals(listOf("Yes", "No, and tell Claude what to do differently (esc)"), prompt.prompt.options.map { it.label })
    }

    @Test fun anAnsweredPromptInTheHistoryIsNotAPrompt() {
        // Right above the screen's end, where the rows below it alone wouldn't rule it out.
        assertNull(read(permission("npm run migrate"), listOf("● Done")))
        assertNull(read(permission("npm run migrate"), listOf("  ⎿  Migrated 3 tables")))
        assertNull(read(permission("npm run migrate"), listOf(rule, "> ", rule)))
        assertNull(read(permission("npm run migrate"), List(20) { "row $it" }))
    }

    @Test fun theCurrentPromptWinsOverAnOldOne() {
        val prompt = read(permission("npm run migrate"), listOf("● Migrated", ""), permission("rm -rf dist"))!!
        assertTrue(prompt.question.contains("rm -rf dist"))
        assertTrue(!prompt.question.contains("migrate"))
    }

    @Test fun theSameOptionsForAnotherCommandAreAnotherPrompt() {
        val first = read(permission("npm run migrate"))!!
        val second = read(permission("rm -rf dist"))!!
        assertEquals(first.prompt, second.prompt)
        assertTrue(first != second)
    }

    @Test fun aLongOptionWhoseWrapsWereJoinedStaysOneLabel() {
        // Wider than the 40-column screen: `recent_unwrapped` joined what the terminal wrapped.
        val long = "Yes, and don't ask again for npm run commands in /home/me/src/api"
        val prompt = read(listOf(rule, "Do you want to proceed?", "❯ 1. Yes", "  2. $long", "  3. No", "Esc to cancel"))!!
        assertEquals(listOf("Yes", long, "No"), prompt.prompt.options.map { it.label })
    }

    @Test fun aFooterUnderAJoinedOptionIsNotPartOfIt() {
        // 48 columns: its last row on the 40-column screen had 8, with room for "Esc".
        val long = "Yes, and don't ask again for these commands"
        assertEquals(48, "  2. $long".length)
        val prompt = read(listOf(rule, "Do you want to proceed?", "❯ 1. Yes", "  2. $long", "Esc to cancel"))!!
        assertEquals(listOf("Yes", long), prompt.prompt.options.map { it.label })
    }

    @Test fun withoutAQuestionOrItsFirstOptionNothingIsRecognized() {
        assertNull(read(listOf("❯ 1. Yes", "  2. No")))
        assertNull(read(listOf("Pick one", "  2. Blue", "❯ 3. Red")))
        assertNull(read(listOf("Continue? (y/n)")))
        assertNull(parseScreenPrompt(""))
    }

    @Test fun claudesQuestionFormsReadAsOnTheTerminal() {
        listOf("01-initial" to "Which fruits do you like?", "09-q2-after-next" to "Pick a color",
            "12-review" to "Review your answers", "40-focus-chat" to "Which fruits do you like?",
            "22-single-focus-submit" to "Which tools?").forEach { (name, question) ->
            val screen = parseScreenPrompt(claudeMultiSelectScreen(name).joinToString("\n"))
            assertEquals(name, claudeMultiSelectFrame(name), screen?.prompt)
            assertTrue(name, screen!!.question.contains(question))
        }
    }
}
