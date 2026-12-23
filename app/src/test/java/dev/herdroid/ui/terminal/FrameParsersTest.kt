package dev.herdroid.ui.terminal

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/**
 * What reads every frame must read any screen: one that throws takes the terminal down. Every captured one,
 * cut at every row as a frame can catch it or a pane can show it.
 */
class FrameParsersTest {
    private val multiSelect = File(javaClass.getResource("/prompts/claude-multiselect")!!.toURI()).list()!!.map { it.removeSuffix(".ndjson") }
    private val screens = listOf("claude-labels", "claude-scrolled", "no-prompt").flatMap { capturedScreens(it).toList() } +
        multiSelect.map { it to claudeMultiSelectScreen(it) }

    private fun read(rows: List<String>) {
        val (prompt, place) = readPrompt(rows, rows.maxOfOrNull { it.length })
        PromptAppearance().read(prompt, place, rows)
        foldedOptions(rows)
        val text = rows.joinToString("\n")
        mayShowPrompt(text)
        parseScreenPrompt(text, rows.size)
    }

    private fun readAll(rows: List<String>, name: String) {
        for (count in 0..rows.size) for (part in listOf(rows.take(count), rows.takeLast(count))) {
            runCatching { read(part) }.onFailure { throw AssertionError("$name, $count rows:\n${part.joinToString("\n")}", it) }
        }
    }

    @Test fun noScreenThrowsWhereverItIsCut() {
        assertEquals(65 + 14 + 12 + 19, screens.size)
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
