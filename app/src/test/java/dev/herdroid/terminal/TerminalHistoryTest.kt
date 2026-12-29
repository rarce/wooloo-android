package dev.herdroid.terminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** herdr-core's first paint, as version 0.1.23 sends it: the history, line feeds that push it off, then the screen. */
internal fun corePaint(lines: List<String>, rows: Int): ByteArray = buildString {
    append("\u0018\u001b[!p\u001b[?1049l\u001b[H\u001b[2J")
    val above = lines.dropLast(rows)
    if (above.isNotEmpty()) append(above.joinToString("\r\n")).append("\u001b[0m\r\n").append("\n".repeat(rows))
    append("\u001b[H\u001b[2J\u001b[3g\u001b[9G\u001bH\u001b[H").append(lines.takeLast(rows).joinToString("\r\n"))
    append("\u001b[$rows;1H\u001b[0m\u001b[?9001l")
}.toByteArray()

class TerminalHistoryTest {
    private fun read(lines: List<String>, cols: Int = 20, rows: Int = 5, limit: Int = 100) =
        TerminalEmulator(cols, rows, historyLimit = limit).apply { feed(corePaint(lines, rows)) }

    private fun rows(emu: TerminalEmulator) = (0 until emu.rows).map(emu::rowText)

    @Test fun theHistoryAndTheScreenAreOneTallScreen() {
        for (count in listOf(6, 9, 10, 40)) {
            val lines = List(count) { "\u001b[31mline $it\u001b[0m" }
            val emu = read(lines)
            assertTrue(emu.painted)
            val tall = emu.withHistory()
            assertEquals(List(count) { "line $it" }, rows(tall))
            assertEquals(Color.indexed(1), tall.fgAt(0, 0))
            assertFalse(tall.cursorVisible)
        }
    }

    @Test fun blankRowsBetweenTheHistoryAndTheScreenStay() {
        val lines = listOf("a", "b", "", "", "c", "d", "e", "", "g")
        assertEquals(lines, rows(read(lines).withHistory()))
    }

    @Test fun withHistoryIsIdempotent() {
        val emu = read(listOf("a", "b", "", "", "c", "d", "e", "f", "g"))
        val first = rows(emu.withHistory())
        val second = rows(emu.withHistory())
        assertEquals(first, second)
    }

    @Test fun theOldestRowsGoFirst() {
        val tall = read(List(50) { "line $it" }, limit = 11).withHistory()
        assertEquals("line 49", tall.rowText(tall.rows - 1))
        assertTrue(tall.rows <= 16)
        assertEquals("line ${50 - tall.rows}", tall.rowText(0))
    }

    @Test fun onlyWhatLeavesThePrimaryScreensTopIsKept() {
        val emu = TerminalEmulator(10, 3, historyLimit = 10)
        emu.feed("\u001b[?1049h" + "x\r\n".repeat(9) + "\u001b[?1049l")
        assertEquals("the alternate screen has none", 0, emu.historyRows)
        emu.feed("\u001b[2;3r\u001b[3;1H\n\n")
        assertEquals("nor does a region below the top", 0, emu.historyRows)
        emu.feed("\u001b[r\u001b[3;1H\n")
        assertEquals(1, emu.historyRows)
        assertEquals("a live terminal keeps none", 0, TerminalEmulator(10, 3).apply { feed("x\r\n".repeat(9)) }.historyRows)
    }
}
