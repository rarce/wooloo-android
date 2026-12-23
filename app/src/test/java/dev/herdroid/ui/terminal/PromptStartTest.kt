package dev.herdroid.ui.terminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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

    /** A frame can miss the options; what a command draws like Claude's input box isn't the agent past its prompt. */
    @Test fun aRuleOverAMarkerInTheCommandIsNotTheInputBox() {
        val appearance = PromptAppearance()
        fun read(rows: List<String>) = readPrompt(rows).let { (prompt, place) -> appearance.read(prompt, place, rows) }.second?.asks
        val whole = around(" cat > notes <<EOF", rule.drop(20), "❯ text", " EOF")
        val turn = read(whole)!!.turn
        read(whole.take(whole.indexOf(" Do you want to proceed?")))
        assertEquals("the same prompt", turn, read(whole)!!.turn)
        read(listOf("● Done", "", rule, "❯ ", rule, "  ? for shortcuts"))
        assertEquals("the next one", turn + 1, read(whole)!!.turn)
    }

    /** Every kind that Claude Code 2.1.357 could be made to show, at three sizes. */
    @Test fun everyKindOfPermissionStartsAtItsRuleOrWhereClaudeCutIt() {
        val titles = mapOf("create" to "Create file", "edit" to "Edit file", "overwrite" to "Overwrite file", "readout" to "Read file",
            "fetch" to "Fetch", "search" to "Tool use", "mcp" to "Tool use", "notebook" to "Edit notebook", "rulecmd" to "Bash command")
        val screens = capturedScreens("claude-permissions")
        assertEquals(titles.size * 3, screens.size)
        val cut = setOf("edit-56x16", "overwrite-56x16", "mcp-56x16", "rulecmd-56x16")
        for ((name, rows) in screens) {
            val top = start(rows)
            if (name in cut) assertEquals(name, 0, top) else {
                assertTrue(name, top != null && rows[top].startsWith("───"))
                assertEquals(name, titles.getValue(name.substringBefore('-')), rows[top!! + 1].trim())
            }
            // From a space, all but those that aren't whole.
            assertEquals(name, name !in cut, parseScreenPrompt(rows.joinToString("\n"), rows.size) != null)
            assertTrue(name, mayShowPrompt(rows.joinToString("\n"), claude = true))
        }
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

    @Test fun aPromptWhoseTopClaudeDroppedStartsAtTheFirstRow() {
        // Claude Code 2.1.357 in 13 rows, from herdr-core.
        val cut = listOf(" Create a marker file", "", dashes, " touch /home/tester/made-by-agent && ls -la /home/tester", dashes, "",
            " Do you want to proceed?", " ❯ 1. Yes", "   2. Yes, and allow access to /home/tester", "   3. No",
            " ↑ 2 more lines", " tab to amend · esc to cancel")
        assertEquals(0, start(cut))
        assertEquals("its last command rows", 0, start(cut.drop(3)))
        assertNull("it doesn't say so", start(cut.filterNot { "more line" in it }))
        assertNull("only the command says so", start(listOf(cut[0], dashes, " ↑ 2 more lines") + cut.drop(4).filterNot { "more line" in it }))
        assertNull("a solid rule in between", start(cut.take(4) + rule + cut.drop(4)))
        assertNull("not a permission prompt", start(cut.drop(5)))
    }

    /** A permission prompt under two rows of output, around [command] exactly as drawn. */
    private fun around(vararg command: String) = listOf("❯ go", "", rule, " Bash command", dashes) + command +
        listOf(dashes, " Do you want to proceed?", " ❯ 1. Yes", "   2. No", "", " esc to cancel")

    @Test fun aRuleInsideTheCommandIsNeverTheStart() {
        assertNull("one", start(around(" rm -rf y", rule, " ls")))
        assertNull("several", start(around(" rm -rf y", rule, " ls", rule, rule, " pwd")))
        assertNull("shorter", start(around(" rm -rf y", rule.drop(9), " ls")))
        assertNull("not indented", start(around("rm -rf y", rule, "ls")))
        assertNull("over a dashed one", start(around(" rm -rf y", rule, " ls", dashes, " pwd")))
        assertNull("under a dashed one", start(around(" rm -rf y", dashes, " ls", rule, " pwd")))
        assertNull("another prompt", start(around(" rm -rf y", dashes, rule, " Bash command", dashes, " ls")))
        // Without a solid one there is nothing to confuse it with.
        assertEquals(2, start(around(" rm -rf y", dashes, " ls")))
        assertEquals(2, start(around("rm -rf y", "ls")))
    }

    @Test fun anEarlierPromptStillOnScreenIsNeverTheStart() {
        fun prompt(command: String, title: String = " Bash command") = listOf(rule, title, dashes, command, dashes,
            " Do you want to proceed?", " ❯ 1. Yes", "   2. No", "", " esc to cancel")
        val old = prompt(" echo OLD")
        val new = prompt(" rm -rf NEW")
        assertEquals("alone", 0, start(new))
        assertNull("with output between them", start(old + listOf("● Ran it", "") + new))
        assertNull("right above", start(old + new))
        assertNull("only its head", start(old.take(5) + new))
        assertNull("above one with a title we don't know", start(old + prompt(" rm -rf NEW", " Something new")))
        // The answers are the new one's either way.
        assertEquals(2, readPrompt(old + new).first.options.size)
    }

    @Test fun aCommandWhoseTopScrolledOffHasNoKnownStart() {
        val prompt = around(" rm -rf y", rule, " ls", dashes, " pwd")
        for (gone in 3..6) assertNull("$gone rows gone", start(prompt.drop(gone)))
    }

    @Test fun anotherDashedRuleFurtherUpLeavesItUnknown() {
        assertNull(start(listOf(dashes) + around(" rm -rf y")))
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

    @Test fun aPromptWithItsTopDroppedIsStillToldFromTheNext() {
        fun cut(command: String) = listOf(" Create a file", "", dashes, command, dashes, "", " Do you want to proceed?", " ❯ 1. Yes", "   2. No",
            " ↑ 2 more lines", " esc to cancel")
        val touch = asks(cut(" touch a"))!!
        assertFalse(touch.isSame(asks(cut(" rm a"))!!))
        // More or less of it dropped, or none.
        assertTrue(touch.isSame(asks(cut(" touch a").drop(2))!!))
        val whole = asks(listOf(rule, " Bash command") + cut(" touch a").filterNot { "more line" in it })!!
        assertTrue(touch.isSame(whole) && whole.isSame(touch))
        assertFalse(whole.isSame(asks(cut(" rm a"))!!))
        // Past its first option there is nothing to tell it by.
        assertNull(asks(listOf("   2. No, thanks", " ❯ 3. Later", "", " esc to cancel")))
    }
}
