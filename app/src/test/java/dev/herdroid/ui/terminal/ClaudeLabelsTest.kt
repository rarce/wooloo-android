package dev.herdroid.ui.terminal

import dev.herdroid.terminal.TerminalEmulator
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Labels read from Claude Code 2.1.357's own prompts, captured with their colors at many widths
 * ("chain-56" is 56 columns wide): whole at every one, and never with a description in them.
 */
class ClaudeLabelsTest {
    private val screens: Map<String, List<String>> = Json.decodeFromString(
        javaClass.getResource("/prompts/claude-labels.json")!!.readText())

    private val auto = "Yes, and switch to auto mode · auto mode handles these prompts for you"
    private val expected = mapOf(
        "chain" to listOf("Yes", "Yes, and allow /home/tester access and mkdir -p /home/tester/second-dir, cp /etc/hostname " +
            "/home/tester/second-dir/copy-232, and touch /home/tester/nothing-here commands", auto, "No"),
        "touch" to listOf("Yes", "Yes, and allow access to /home/tester and touch /home/tester/made-by-agent commands", auto, "No"),
        "npm" to listOf("Yes", "Yes, and don't ask again for npm run * and git push * commands in /home/tester/proj", auto, "No"),
        "ask" to listOf("Three pull requests, one for each layer", "One pull request with three commits in order", "Behind a flag",
            "Type something else"),
        "multi" to listOf("Unit tests for every module of the app", "Screenshot tests on two screen sizes", "Lint", "Type something else"),
    )

    private fun read(name: String, colors: Boolean = true, rows: List<String> = screens.getValue(name)): PromptOptions {
        val emulator = TerminalEmulator(name.substringAfterLast('-').toInt(), rows.size)
        emulator.feed(rows.joinToString("\r\n"))
        val text = (0 until emulator.rows).map(emulator::rowText)
        return if (colors) readPrompt(text, emulator.cols) { row, column -> emulator.fgAt(column, row) }.first
        else parsePrompt(text.asSequence())
    }

    private fun check(kinds: Set<String>, colors: Boolean) {
        val names = screens.keys.filter { it.substringBefore('-') in kinds }
        assertTrue("${names.size}", names.size >= 12 * kinds.size)
        val wrong = names.mapNotNull { name ->
            val prompt = read(name, colors)
            val want = expected.getValue(name.substringBefore('-'))
            // On a narrow screen Claude cuts paths inside a word, which reads as a space.
            val narrow = name.substringAfterLast('-').toInt() < 44
            fun text(label: String) = if (narrow) label.replace(" ", "") else label
            if (prompt.options.map { text(it.label) } == want.map(::text) && prompt.options.none { it.partial }) null
            else "$name: " + prompt.options.filterIndexed { i, o -> o.label != want.getOrNull(i) || o.partial }
        }
        assertEquals(wrong.joinToString("\n"), 0, wrong.size)
    }

    @Test fun aPermissionsLabelsAreWholeAtEveryWidth() = check(setOf("chain", "touch", "npm"), colors = true)
    @Test fun andWithoutColors() = check(setOf("chain", "touch", "npm"), colors = false)
    @Test fun aQuestionsLabelsAreWholeAndWithoutTheirDescriptions() = check(setOf("ask", "multi"), colors = true)

    @Test fun aRowThatLooksLikeAnItemIsPartOfThePermissionAboveIt() {
        val rows = listOf(" Do you want to proceed?", " ❯ 1. Yes", "   2. Yes, and don't ask again for make -j",
            "      2. or", "      && commands", "   3. No", "", " esc to cancel")
        assertEquals(listOf("Yes", "Yes, and don't ask again for make -j 2. or && commands", "No"),
            readPrompt(rows, 60).first.options.map { it.label })
    }

    @Test fun aRowThatMayBeMoreOfALabelIsMarked() {
        // Another agent's: in the label's color, with room for its first word on the row above.
        val rows = listOf("Run this?", "› 1. Yes, run it", "  2. Yes, and always run", "     commands like it", "  3. No", "", "esc to cancel")
        val same = readPrompt(rows, 60) { _, _ -> 0 }.first.options
        assertEquals(listOf(false, true, false), same.map { it.partial })
        assertEquals("Yes, and always run …", same[1].shownLabel)
        assertEquals("Yes, run it", same[0].shownLabel)
        // In its own color it is a description.
        assertFalse(readPrompt(rows, 60) { row, column -> if (row == 3) 1 else 0 * column }.first.options.any { it.partial })
        // The screen's width is enough to join what wrapped, with no rule across it.
        assertEquals("Yes, and always run commands like it", readPrompt(rows, 29) { _, _ -> 0 }.first.options[1].label)
    }

    @Test fun aHalfDrawnLabelIsTheSameQuestion() {
        val whole = read("chain-56")
        val half = whole.copy(options = whole.options.map { if (it.number == 2) it.copy(label = it.label.take(40)) else it })
        assertTrue(whole.sameQuestion(half) && half.sameQuestion(whole) && whole.sameAnswers(half))
        assertFalse(whole.sameQuestion(read("npm-56")))
        assertFalse(whole.sameAnswers(whole.copy(options = whole.options.map { it.copy(focused = it.number == 2) })))
    }

    @Test fun aLabelCutByTheBottomOfTheScreenIsMarked() {
        for (name in listOf("chain-56", "chain-80", "chain-125")) {
            val rows = screens.getValue(name)
            val second = rows.indexOfFirst { "2. " in it.replace(Regex("\u001b\\[[0-9;]*m"), "") }
            val third = rows.indexOfFirst { "3. " in it.replace(Regex("\u001b\\[[0-9;]*m"), "") }
            for (end in second + 1 until third) {
                val option = read(name, rows = rows.take(end)).options.last()
                assertEquals(2, option.number)
                assertTrue("$name, $end rows: ${option.shownLabel}", option.shownLabel.endsWith(" …"))
            }
            assertFalse(name, read(name).options.any { it.partial })
        }
        // Whole there: Claude's review menu has nothing under it.
        assertFalse(readPrompt(listOf("❯ 1. Submit answers", "  2. Cancel"), 40).first.options.any { it.partial })
    }

    @Test fun textPastABlankRowOrARuleUnderAPermissionMarksItsLabel() {
        fun marked(vararg under: String) = readPrompt(listOf(" Do you want to proceed?", " ❯ 1. Yes", "   2. Yes, and allow touch a") + under +
            listOf("   3. No", "", " esc to cancel"), 60).first.options.map { it.partial }
        val second = listOf(false, true, false)
        assertEquals(second, marked("", "      and cp b"))
        assertEquals(second, marked("      ────", "      and cp b"))
        assertEquals(second, marked("", "      2. and cp b"))
        assertEquals(listOf(false, false, false), marked(""))
        assertEquals(listOf(false, false, false), marked("      and cp b"))
    }
}
