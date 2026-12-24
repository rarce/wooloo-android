package dev.herdroid.ui.terminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * What reads every frame must read any screen: one that throws takes the terminal down. Every captured one,
 * cut at every row as a frame can catch it or a pane can show it.
 */
class FrameParsersTest {
    private val multiSelect = File(javaClass.getResource("/prompts/claude-multiselect")!!.toURI()).list()!!.map { it.removeSuffix(".ndjson") }
    private val screens = listOf("claude-labels", "claude-scrolled", "claude-permissions", "no-prompt").flatMap { capturedScreens(it).toList() } +
        multiSelect.map { it to claudeMultiSelectScreen(it) }

    private fun read(rows: List<String>) {
        val (prompt, place) = readPrompt(rows, rows.maxOfOrNull { it.length })
        PromptAppearance().read(prompt, place, rows)
        foldedOptions(rows)
        val text = rows.joinToString("\n")
        mayShowPrompt(text, claude = true)
        parseScreenPrompt(text, rows.size)
    }

    private fun readAll(rows: List<String>, name: String) {
        for (count in 0..rows.size) for (part in listOf(rows.take(count), rows.takeLast(count))) {
            runCatching { read(part) }.onFailure { throw AssertionError("$name, $count rows:\n${part.joinToString("\n")}", it) }
        }
    }

    /** Of a real prompt no part, nor the notice over it, may pass for the input box: a key would answer it. */
    @Test fun noPromptPassesForTheInputBox() {
        val prompts = screens.filter { (name, _) -> !name.startsWith("claude-") && !name.startsWith("shell-") && name != "23-single-after-submit" }
        assertEquals(65 + 14 + 27 + 18, prompts.size)
        for ((name, rows) in prompts) for (from in 0..rows.size) for (to in from..rows.size) {
            val part = rows.subList(from, to)
            assertFalse("$name, rows $from until $to:\n${part.joinToString("\n")}", endsInInputBox(part))
        }
        val boxes = screens.filter { (name, _) -> name.startsWith("claude-") && name != "claude-longdraft-40x13" }
        assertTrue(boxes.size > 15)
        for ((name, rows) in boxes) assertTrue(name, endsInInputBox(rows))
        // What tells a prompt drawn like it, which none of the captures is.
        val rule = "─".repeat(40)
        val box = listOf(rule, "❯ 1. Yes", "  2. No", rule)
        assertTrue(endsInInputBox(listOf("Allow it?", "") + box + "  ? for shortcuts"))
        assertFalse("nothing under it", endsInInputBox(box))
        assertFalse("key hints", endsInInputBox(box + "  Enter to select · Esc to cancel"))
        assertFalse("a question on it", endsInInputBox(listOf("Allow it?") + box + "  ? for shortcuts"))
        assertFalse("options under it", endsInInputBox(box + "  1. Yes" + "  2. No"))
        assertFalse("rules of two widths", endsInInputBox(listOf(rule + "──") + box.drop(1) + "  ? for shortcuts"))
    }

    @Test fun noScreenThrowsWhereverItIsCut() {
        assertEquals(65 + 14 + 27 + 24 + 19, screens.size)
        for ((name, rows) in screens) readAll(rows, name)
    }

    /** Claude draws it over whatever its last row is. */
    @Test fun norWithTheScrollNoticeOverAnyRow() {
        for ((name, rows) in screens) for (last in rows.indices) {
            val row = rows[last]
            for (column in setOf(0, 10, row.length)) {
                val covered = rows.take(last) + (row.take(column).padEnd(column) + "Waiting for your answer (ctrl+end) ↓")
                runCatching { read(covered) }.onFailure { throw AssertionError("$name, row $last, column $column", it) }
            }
        }
    }
}
