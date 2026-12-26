package dev.herdroid.terminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TerminalSelectionTest {
    private fun screen(vararg rows: String, cols: Int = 20) = TerminalEmulator(cols, rows.size.coerceAtLeast(1)).apply {
        feed(rows.joinToString("\r\n"))
    }

    private fun TerminalEmulator.text(a: Cell, b: Cell) = TerminalSelection.of(this, a, b).text(this)
    private fun TerminalEmulator.word(row: Int, col: Int) = TerminalSelection.wordAt(this, Cell(row, col)).text(this)

    @Test fun cellsAreReadRowByRowAndEachRowLosesItsTrailingBlanks() {
        val emu = screen("first line", "second", "third one")
        assertEquals("line\nsecond\nthird", emu.text(Cell(0, 6), Cell(2, 4)))
        assertEquals("either way round", "line\nsecond\nthird", emu.text(Cell(2, 4), Cell(0, 6)))
        assertEquals("a blank row stays a line", "a\n\nb", screen("a", "", "b").text(Cell(0, 0), Cell(2, 0)))
    }

    @Test fun aWideGlyphIsNeverCut() {
        val emu = screen("ab漢字cd")
        // 漢 is on columns 2 and 3: either half selects all of it.
        assertEquals("漢", emu.text(Cell(0, 3), Cell(0, 3)))
        assertEquals("漢", emu.text(Cell(0, 2), Cell(0, 2)))
        assertEquals("b漢字", emu.text(Cell(0, 1), Cell(0, 4)))
        val selection = TerminalSelection.of(emu, Cell(0, 3), Cell(0, 4))
        assertEquals(Cell(0, 2), selection.start)
        assertEquals(Cell(0, 5), selection.end)
    }

    @Test fun anEmojiIsOneGlyph() {
        val emu = screen("ok 👍🏽 done")
        assertEquals("👍🏽", emu.word(0, 3))
        assertEquals("ok 👍🏽 done", emu.text(Cell(0, 0), Cell(0, 19)))
    }

    @Test fun aWordKeepsPathsUrlsAndFlagsWhole() {
        val emu = screen("run ~/src/app.kt --fast", "see https://x.dev/a?b=1 ok", cols = 40)
        assertEquals("~/src/app.kt", emu.word(0, 8))
        assertEquals("--fast", emu.word(0, 18))
        assertEquals("https://x.dev/a?b=1", emu.word(1, 10))
    }

    @Test fun aWordStopsAtQuotesBracketsAndBoxes() {
        val emu = screen("│ say \"hello\" (now) │", cols = 30)
        assertEquals("hello", emu.word(0, 8))
        assertEquals("now", emu.word(0, 15))
        assertEquals("a box's edge alone", "│", emu.word(0, 0))
    }

    @Test fun onABlankTheNearestWordIsTaken() {
        val emu = screen("left       right", "", "")
        assertEquals("left", emu.word(0, 5))
        assertEquals("right", emu.word(0, 10))
        assertEquals("from an empty row, the last word above", "right", emu.word(2, 3))
        assertEquals("nothing anywhere: the cell", "", screen("", "").word(1, 4))
    }

    @Test fun aRowsRangeAndContains() {
        val selection = TerminalSelection(Cell(1, 5), Cell(3, 2))
        assertEquals(5..9, selection.columns(1, 10))
        assertEquals(0..9, selection.columns(2, 10))
        assertEquals(0..2, selection.columns(3, 10))
        assertEquals(null, selection.columns(0, 10))
        assertTrue(selection.contains(Cell(2, 0)))
        assertFalse(selection.contains(Cell(3, 3)))
        assertFalse(selection.contains(Cell(1, 4)))
    }

    @Test fun aLineThatRanOnByItselfIsCopiedAsOne() {
        val emu = TerminalEmulator(10, 4)
        emu.feed("see https://a.dev/long/path ok\r\nnext")
        assertEquals("see https://a.dev/long/path ok\nnext", emu.text(Cell(0, 0), Cell(3, 9)))
        assertEquals("https://a.dev/long/path", emu.text(Cell(0, 4), Cell(2, 6)))
        assertEquals("a space where it wrapped is kept", "abcdefghi jkl", TerminalEmulator(10, 2).apply { feed("abcdefghi jkl") }
            .text(Cell(0, 0), Cell(1, 9)))
    }

    @Test fun aWideGlyphThatDidNotFitLeavesNoBlankInTheLine() {
        val emu = TerminalEmulator(5, 2).apply { feed("abcd漢x") }
        assertEquals("abcd漢x", emu.text(Cell(0, 0), Cell(1, 4)))
    }

    @Test fun rowsARepaintPlacedAreOneLineEach() {
        // As herdr repaints a line it wrapped: each row placed, or ended, on its own.
        val emu = TerminalEmulator(10, 3).apply { feed("\u001b[H\u001b[2Jabcdefghij\r\nklm\u001b[3;1Hnop") }
        assertEquals("abcdefghij\nklm\nnop", emu.text(Cell(0, 0), Cell(2, 9)))
    }

    @Test fun aRowThatRanOnStopsDoingSoOnceErasedOrRewritten() {
        val emu = TerminalEmulator(5, 3).apply { feed("abcdefg") }
        assertEquals(RowEnd.WRAPPED, emu.wrapAt(0))
        emu.feed("\u001b[1;1H\u001b[K")
        assertEquals(RowEnd.LINE, emu.wrapAt(0))
        val cleared = TerminalEmulator(5, 3).apply { feed("abcdefg\u001b[2J") }
        assertEquals(RowEnd.LINE, cleared.wrapAt(0))
        val narrower = TerminalEmulator(5, 3).apply { feed("abcdefg"); resize(4, 3) }
        assertEquals("a resize that reflows nothing here", RowEnd.LINE, narrower.wrapAt(0))
        val scrolled = TerminalEmulator(5, 3).apply { feed("1\r\nabcdefg\r\n") }
        assertEquals("it scrolls with its row", listOf(RowEnd.WRAPPED, RowEnd.LINE), listOf(scrolled.wrapAt(0), scrolled.wrapAt(1)))
        assertEquals("abcdefg", scrolled.text(Cell(0, 0), Cell(1, 4)))
    }

    @Test fun aRowPrintedOnAgainByCursorEndsAsALineUnlessItRunsOnAnew() {
        fun emu(s: String) = TerminalEmulator(10, 5).apply { feed(s) }
        fun all(e: TerminalEmulator) = e.text(Cell(0, 0), Cell(1, 9))
        assertEquals("0123456789abc", all(emu("0123456789abc")))
        assertEquals("new one\nnew two", all(emu("0123456789abc\u001b[1;1Hnew one   \u001b[2;1Hnew two")))
        assertEquals("a progress line", "first done\nnext line", all(emu("0123456789abc\u001b[A\rfirst done\u001b[2;1Hnext line")))
        // Once padded for a wide glyph, then rewritten whole: no letter lost.
        assertEquals("ABCDEFGHIJ\nzz", all(emu("012345678\u754c\u001b[1;1HABCDEFGHIJ\u001b[2;1Hzz")))
        assertEquals("a full row, then the cursor moved", "0123456789\nrow two", all(emu("0123456789\u001b[2;1Hrow two")))
        assertEquals("rewritten and running on again", "ABCDEFGHIJKLc", all(emu("0123456789abc\u001b[1;1HABCDEFGHIJKL")))
    }

    @Test fun aLineFeedEndsTheRowAsALine() {
        val emu = TerminalEmulator(5, 3).apply { feed("abcdefg") }
        assertEquals(RowEnd.WRAPPED, emu.wrapAt(0))
        // The cursor back on the row that ran on, and a line feed from there.
        emu.feed("\u001b[1;5H\n")
        assertEquals(RowEnd.LINE, emu.wrapAt(0))
    }

    @Test fun theSelectionEndingMidRowOfAWrappedLineIsCutThere() {
        val emu = TerminalEmulator(5, 3).apply { feed("abcdefgh") }
        assertEquals("abcdefg", emu.text(Cell(0, 0), Cell(1, 1)))
        assertEquals("cdefgh", emu.text(Cell(0, 2), Cell(1, 2)))
    }

    @Test fun anImagesPlaceholderIsASpace() {
        val emu = screen("a" + String(Character.toChars(KittyGraphics.PLACEHOLDER)) + "b")
        assertEquals("a b", emu.text(Cell(0, 0), Cell(0, 5)))
    }

    @Test fun theCopyIsTheScreenAsItWasAndTakesNoFrames() {
        val live = screen("before", cols = 10)
        val held = live.copy()
        live.feed("\u001b[H\u001b[2Jafter")
        assertEquals("before", held.rowText(0))
        assertEquals("after", live.rowText(0))
        assertEquals("before", TerminalSelection.wordAt(held, Cell(0, 2)).text(held))
    }

    @Test fun theCopyKeepsLinksAndTheCursor() {
        val live = screen("", cols = 20)
        live.feed("\u001b]8;;https://a.dev/\u001b\\link\u001b]8;;\u001b\\ x")
        val held = live.copy()
        live.feed("\u001b[H\u001b[2J")
        assertEquals("https://a.dev/", held.linkAt(1, 0))
        assertEquals(null, live.linkAt(1, 0))
        assertEquals(6, held.cursorX)
    }
}
