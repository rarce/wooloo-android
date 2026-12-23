package dev.herdroid.terminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TerminalEmulatorTest {
    @Test fun deletingAnOrphanedContinuationPreservesAdjacentAscii() {
        val emu = TerminalEmulator(6, 1)
        emu.feed("界b\u001b[1G\u001b[XA\u001b[P")
        assertEquals("Ab", emu.rowText(0).trimEnd())
    }

    @Test fun characterShiftsClearOnlySplitWideGlyphs() {
        fun shift(initial: String, column: Int, operation: Char): List<String> {
            val emu = TerminalEmulator(6, 1)
            emu.feed(initial + "\u001b[${column}G\u001b[$operation")
            return (0 until 6).map { emu.textAt(it, 0) }
        }
        assertEquals(listOf("a", " ", "b", "界", "", " "), shift("a界b界", 2, 'P'))
        assertEquals(listOf("a", " ", "b", "界", "", " "), shift("a界b界", 3, 'P'))
        assertEquals(listOf("a", " ", " ", " ", "b", " "), shift("a界b界", 3, '@'))
        assertEquals(listOf("a", " ", "界", "", "b", " "), shift("a界b界", 2, '@'))
    }

    @Test fun alternateScreenRestoresPrimaryRendition() {
        val emu = TerminalEmulator(10, 3)
        emu.feed("\u001b[1;31;44mA\u001b[?1049h\u001b[0;32;43mZ\u001b[?1049lB")
        assertEquals("AB", emu.rowText(0).trimEnd())
        assertEquals(emu.fgAt(0, 0), emu.fgAt(1, 0))
        assertEquals(emu.bgAt(0, 0), emu.bgAt(1, 0))
        assertEquals(emu.attrsAt(0, 0), emu.attrsAt(1, 0))
    }


    @Test
    fun `herdr style full frame paints cells cursor and hyperlinks`() {
        val emu = TerminalEmulator(10, 3)
        // Shape taken from herdr's render_ansi tests.
        emu.feed(
            "\u001b[?2026h\u001b[?25l\u001b]8;;\u001b\\\u001b[2J" +
                "\u001b[1;1H\u001b[0;39;49ma\u001b]8;;https://example.com\u001b\\b\u001b]8;;\u001b\\c" +
                "\u001b[0;31;49md\u001b[0;39;49me\u001b[0m" +
                "\u001b[2;3H\u001b[6 q\u001b[?25h\u001b[?2026l"
        )
        assertEquals("abcde", emu.rowText(0))
        assertEquals("https://example.com", emu.linkAt(1, 0))
        assertNull(emu.linkAt(2, 0))
        assertEquals(Color.indexed(1), emu.fgAt(3, 0))
        assertEquals(Color.DEFAULT, emu.fgAt(4, 0))
        assertEquals(2, emu.cursorX)
        assertEquals(1, emu.cursorY)
        assertTrue(emu.cursorVisible)
        assertEquals(CursorShape.BAR, emu.cursorShape)
    }

    @Test
    fun `incremental patch only touches addressed cells`() {
        val emu = TerminalEmulator(6, 2)
        emu.feed("\u001b[1;1Hhello\u001b[2;1Hworld")
        emu.feed("\u001b[?2026h\u001b[?25l\u001b[1;2H\u001b[0;1;39;49mE\u001b[0m\u001b[?2026l")
        assertEquals("hEllo", emu.rowText(0))
        assertEquals("world", emu.rowText(1))
        assertEquals(Attr.BOLD, emu.attrsAt(1, 0))
        assertFalse(emu.cursorVisible)
    }

    @Test
    fun `truecolor indexed and colon underline styles parse`() {
        val emu = TerminalEmulator(4, 1)
        emu.feed("\u001b[0;4:3;38;2;10;20;30;48;5;200mX")
        assertEquals(Color.rgb(10, 20, 30), emu.fgAt(0, 0))
        assertEquals(Color.indexed(200), emu.bgAt(0, 0))
        assertTrue(emu.attrsAt(0, 0) and Attr.UNDERLINE != 0)
        emu.feed("\u001b[1;2H\u001b[38:2::1:2:3mY")
        assertEquals(Color.rgb(1, 2, 3), emu.fgAt(1, 0))
    }

    @Test
    fun `wide glyphs occupy two cells and utf8 can split across frames`() {
        val emu = TerminalEmulator(6, 1)
        val bytes = "\u001b[1;1H漢x".toByteArray(Charsets.UTF_8)
        emu.feed(bytes, 0, 7) // split inside the 3-byte CJK sequence
        emu.feed(bytes, 7, bytes.size - 7)
        assertEquals("漢", emu.textAt(0, 0))
        assertEquals("", emu.textAt(1, 0))
        assertEquals("x", emu.textAt(2, 0))
        assertEquals("漢x", emu.rowText(0))
    }

    @Test
    fun `overwriting half of a wide glyph clears the other half`() {
        val emu = TerminalEmulator(4, 1)
        emu.feed("\u001b[1;1H漢\u001b[1;2Hz")
        assertEquals(" ", emu.textAt(0, 0))
        assertEquals("z", emu.textAt(1, 0))
    }

    @Test
    fun `combining marks and zwj emoji stay in one cell`() {
        val emu = TerminalEmulator(6, 1)
        emu.feed("é!")
        assertEquals("é", emu.textAt(0, 0))
        assertEquals("!", emu.textAt(1, 0))
    }

    @Test
    fun `line feed at bottom scrolls and erase line clears`() {
        val emu = TerminalEmulator(5, 2)
        emu.feed("one\r\ntwo\r\nthree")
        assertEquals("two", emu.rowText(0))
        assertEquals("three", emu.rowText(1))
        emu.feed("\u001b[1;1H\u001b[K")
        assertEquals("", emu.rowText(0))
    }

    @Test
    fun `autowrap defers until the next printable`() {
        val emu = TerminalEmulator(3, 2)
        emu.feed("abc")
        assertEquals(2, emu.cursorX)
        assertEquals(0, emu.cursorY)
        emu.feed("d")
        assertEquals("abc", emu.rowText(0))
        assertEquals("d", emu.rowText(1))
    }

    @Test
    fun `resize preserves overlapping content`() {
        val emu = TerminalEmulator(4, 2)
        emu.feed("abcd\u001b[2;1Hefgh")
        emu.resize(2, 3)
        assertEquals("ab", emu.rowText(0))
        assertEquals("ef", emu.rowText(1))
        assertEquals("", emu.rowText(2))
    }

    @Test
    fun `inverse attribute and reset`() {
        val emu = TerminalEmulator(3, 1)
        emu.feed("\u001b[0;7;39;49mA\u001b[0mB")
        assertEquals(Attr.INVERSE, emu.attrsAt(0, 0))
        assertEquals(0, emu.attrsAt(1, 0))
    }

    @Test
    fun `unknown sequences and dcs strings are ignored`() {
        val emu = TerminalEmulator(5, 1)
        emu.feed("\u001bP1;2|junk\u001b\\\u001b[?1049h\u001b[>4;2mok")
        assertEquals("ok", emu.rowText(0))
    }
    @Test
    fun alternateScreenRestoresPrimaryAfterResize() {
        val emu = TerminalEmulator(12, 3)
        emu.feed("shell> \u001b[?1049hfile contents")
        emu.resize(20, 4)
        emu.feed("\u001b[?1049lOK")
        assertEquals("shell> OK", emu.screenText())
        assertEquals(20, emu.cols)
    }

    @Test
    fun insertAndDeleteCellsAndLines() {
        val emu = TerminalEmulator(8, 4)
        emu.feed("abcd\u001b[1;2H\u001b[@X")
        assertEquals("aXbcd", emu.rowText(0))
        emu.feed("\u001b[1;2H\u001b[P\u001b[2;1Hsecond\u001b[1;1H\u001b[L")
        assertEquals("abcd", emu.rowText(1))
        emu.feed("\u001b[M")
        assertEquals("second", emu.rowText(1))
    }

    @Test
    fun `invalid four byte utf8 and surrogate sequences emit replacement char without crashing`() {
        val emu = TerminalEmulator(12, 2)
        // Normal output: > U+10FFFF (F4 90 80 80, F5 80 80 80) and UTF-8 surrogate (ED A0 80).
        emu.feed(
            byteArrayOf(
                'a'.code.toByte(),
                0xF4.toByte(), 0x90.toByte(), 0x80.toByte(), 0x80.toByte(),
                0xF5.toByte(), 0x80.toByte(), 0x80.toByte(), 0x80.toByte(),
                0xED.toByte(), 0xA0.toByte(), 0x80.toByte(),
                'b'.code.toByte(),
            ),
        )
        assertEquals("a\uFFFD\uFFFD\uFFFDb", emu.rowText(0))

        // Inside OSC 8 sequence: must not throw IllegalArgumentException in appendCodePoint.
        emu.feed(
            "\r\n\u001b]8;;https://example.com/".toByteArray(Charsets.UTF_8) +
                byteArrayOf(0xF4.toByte(), 0x90.toByte(), 0x80.toByte(), 0x80.toByte(), 0x07) +
                "L\u001b]8;;\u0007".toByteArray(Charsets.UTF_8),
        )
        assertEquals("https://example.com/\uFFFD", emu.linkAt(0, 1))
    }

    // What Claude Code had drawn when herdr-core got 10 and 21 rows in the same instant and it never redrew.
    private val promptRows = listOf(
        "❯ GOBASH 9", "", "─".repeat(56), " Bash command", " Create a marker file", "╌".repeat(56),
        " touch made-by-agent && ls -la", "  /home/tester", "╌".repeat(56), " Do you want to proceed?", " ❯ 1. Yes",
        "   2. Yes, and allow access to /home/tester and touch", "      /home/tester/made-by-agent commands",
        "   3. Yes, and switch to auto mode", "   4. No", "", " tab to amend · esc to cancel",
    )

    @Test fun shrinkingAndGrowingBackKeepsTheLastRowsWithoutARedraw() {
        val emu = TerminalEmulator(56, 17)
        emu.feed("\u001b[?1049h\u001b[?25l" + promptRows.joinToString("\r\n"))
        emu.resize(56, 10)
        assertEquals(promptRows.takeLast(10), (0 until 10).map(emu::rowText))
        emu.resize(56, 17)
        assertEquals(promptRows.takeLast(10) + List(7) { "" }, (0 until 17).map(emu::rowText))
        assertEquals(9, emu.cursorY)
    }

    @Test fun shrinkingDropsBlankRowsBelowTheCursorFirst() {
        val emu = TerminalEmulator(10, 6)
        emu.feed("one\r\ntwo\r\n$ ")
        emu.resize(10, 4)
        assertEquals(listOf("one", "two", "$", ""), (0 until 4).map(emu::rowText))
        assertEquals(2, emu.cursorY)
        emu.resize(10, 2)
        assertEquals(listOf("two", "$"), (0 until 2).map(emu::rowText))
        assertEquals(1, emu.cursorY)
    }

    @Test fun leavingTheAlternateScreenAfterAShrinkKeepsThePromptAndItsCursor() {
        val emu = TerminalEmulator(10, 5)
        emu.feed("1\r\n2\r\n3\r\n4\r\n$ \u001b[?1049hvim")
        emu.resize(10, 3)
        emu.feed("\u001b[?1049l")
        assertEquals(listOf("3", "4", "$"), (0 until 3).map(emu::rowText))
        assertEquals(2 to 2, emu.cursorX to emu.cursorY)
    }

    @Test fun aSavedCursorMovesWithItsRow() {
        for ((save, restore) in listOf("\u001b7" to "\u001b8", "\u001b[s" to "\u001b[u")) {
            val emu = TerminalEmulator(10, 8)
            emu.feed("\u001b[?1049h" + (1..8).joinToString("\r\n") { "r$it" } + "\u001b[6;1H$save\u001b[8;3H")
            emu.resize(10, 4)
            emu.feed("${restore}X")
            assertEquals(listOf("r5", "X6", "r7", "r8"), (0 until 4).map(emu::rowText))
        }
    }

    /** As in Ghostty (libghostty-vt): 47 and 1047 leave the primary screen's slot alone, 1049 saves its cursor there. */
    @Test fun eachScreenKeepsItsOwnSavedCursor() {
        for ((mode, expected) in listOf("1047" to listOf("3", "4X", "$"), "1049" to listOf("3", "4", "$ X"))) {
            val emu = TerminalEmulator(10, 5)
            // Saved on row 4 of the primary screen; the alternate one is resized and saves its own.
            emu.feed("1\r\n2\r\n3\r\n4\u001b7\r\n$ \u001b[?${mode}h" + "a\r\n".repeat(4) + "b\u001b[1;1H\u001b7")
            emu.resize(10, 3)
            emu.feed("\u001b[?${mode}l\u001b8X")
            assertEquals(mode, expected, (0 until 3).map(emu::rowText))
        }
    }

    @Test fun enteringWith1049ReplacesTheSavedCursor() {
        val emu = TerminalEmulator(10, 5)
        emu.feed((1..5).joinToString("\r\n") { "r$it" })
        // Saved on row 2, entered from row 4: back on the primary screen, ESC 8 goes to row 4.
        emu.feed("\u001b[2;1H\u001b7\u001b[4;1H\u001b[?1049h\u001b[?1049l\u001b8X")
        assertEquals(listOf("r1", "r2", "r3", "X4", "r5"), (0 until 5).map(emu::rowText))
        assertEquals(1 to 3, emu.cursorX to emu.cursorY)
    }

    @Test fun theAlternateScreenKeepsItsSavedCursorWhileAway() {
        val emu = TerminalEmulator(10, 5)
        emu.feed("\u001b[2;1H\u001b7\u001b[?1049h\u001b[4;3H\u001b7\u001b[?1049l")
        emu.feed("\u001b8P")
        assertEquals("P", emu.rowText(1))
        emu.feed("\u001b[?1049h\u001b8A")
        assertEquals("  A", emu.rowText(3))
        // A full redraw starts over.
        emu.reset()
        emu.feed("\u001b[?1049h\u001b8B")
        assertEquals("B", emu.rowText(0))
    }
}
