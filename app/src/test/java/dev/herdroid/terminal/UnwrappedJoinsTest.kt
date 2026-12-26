package dev.herdroid.terminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UnwrappedJoinsTest {
    /** A screen [cols] wide drawn as herdr repaints it: each row placed on its own, so no wrap is known. */
    private fun repainted(cols: Int, rows: Int, vararg lines: String) = TerminalEmulator(cols, rows).apply {
        feed("\u001b[H\u001b[2J")
        lines.forEachIndexed { i, line -> feed("\u001b[${i + 1};1H$line") }
    }

    private fun copy(emu: TerminalEmulator, from: Cell, to: Cell) = SelectionCopy(emu, TerminalSelection.of(emu, from, to))

    /** A command the agent broke itself inside a box [width] wide, on a screen 50 wide: as drawn and as read. */
    private fun boxed(width: Int): Pair<TerminalEmulator, String> {
        val inner = width - 4
        val command = "docker run --rm -v /tmp/a:/b -it image sh -c 'make test && make lint && make build'"
        val rows = command.chunked(inner).map { "│ " + it.padEnd(inner) + " │" }
        return repainted(50, rows.size + 1, *rows.toTypedArray()) to (rows.joinToString("\n") + "\n")
    }

    @Test fun aCommandTheAgentBrokeInABoxIsAGuessThoughTheReadFindsIt() {
        for (width in listOf(50, 40)) {
            val (emu, read) = boxed(width)
            val copy = copy(emu, Cell(0, 0), Cell(emu.rows - 2, width - 1))
            assertEquals("$width: found, with no row run on", emptyMap<Int, Byte>(), UnwrappedJoins.joins(emu, copy.selection, read))
            assertFalse("$width of 50 columns", copy.exact(read))
            assertFalse(copy.exact())
        }
    }

    @Test fun rowsThatRanOnAreExact() {
        val wrapped = TerminalEmulator(10, 3).apply { feed("0123456789abcdef") }
        assertTrue("marked by the terminal", copy(wrapped, Cell(0, 0), Cell(1, 5)).exact())
        val emu = repainted(10, 4, "$ curl htt", "ps://a.dev", "/x", "$ ")
        val copy = copy(emu, Cell(0, 7), Cell(2, 1))
        assertFalse("without the read", copy.exact())
        assertTrue("found by the read", copy.exact("older\n$ curl https://a.dev/x\n$ "))
    }

    @Test fun wrapsAsTheEmulatorDoes() {
        assertEquals(listOf(UnwrappedJoins.Row("abcde", RowEnd.WRAPPED), UnwrappedJoins.Row("fg", RowEnd.LINE), UnwrappedJoins.Row("", RowEnd.LINE)),
            UnwrappedJoins.wrap("abcdefg\n", 5))
        assertEquals(listOf(UnwrappedJoins.Row("abcd", RowEnd.PADDED), UnwrappedJoins.Row("漢x", RowEnd.LINE)), UnwrappedJoins.wrap("abcd漢x", 5))
        assertEquals("exactly full: no row after it", listOf(UnwrappedJoins.Row("abcde", RowEnd.LINE)), UnwrappedJoins.wrap("abcde", 5))
    }

    @Test fun aRepaintedUrlIsJoinedWhenTheReadHoldsItAsOneLine() {
        val emu = repainted(10, 4, "$ curl htt", "ps://a.dev", "/x", "$ ")
        val read = "older\n$ curl https://a.dev/x\n$ "
        val copy = copy(emu, Cell(0, 7), Cell(2, 1))
        assertTrue(copy.couldJoin)
        assertEquals("htt\nps://a.dev\n/x", copy.text())
        assertEquals("https://a.dev/x", copy.text(read))
    }

    @Test fun rowsThatAreSeparateLinesInTheReadStaySeparate() {
        val emu = repainted(5, 3, "abcde", "fgh")
        assertEquals("abcde\nfgh", copy(emu, Cell(0, 0), Cell(1, 4)).text("abcde\nfgh"))
    }

    @Test fun notFoundOrAFailedReadLeavesOneLinePerRow() {
        val emu = repainted(5, 3, "abcde", "fgh")
        val copy = copy(emu, Cell(0, 0), Cell(1, 4))
        assertEquals("abcde\nfgh", copy.text("something else entirely"))
        assertEquals("abcde\nfgh", copy.text(null))
    }

    @Test fun placesThatDisagreeLeaveOneLinePerRow() {
        // The same two rows twice in the history, once one line and once two, and nothing around them on the screen.
        val emu = repainted(5, 2, "abcde", "fgh")
        assertNull(UnwrappedJoins.joins(emu, TerminalSelection.of(emu, Cell(0, 0), Cell(1, 4)), "abcdefgh\nabcde\nfgh"))
        assertEquals("abcde\nfgh", copy(emu, Cell(0, 0), Cell(1, 4)).text("abcdefgh\nabcde\nfgh"))
    }

    @Test fun theScreenAroundTellsRepeatedRowsApart() {
        val emu = repainted(5, 3, "two", "abcde", "fgh")
        val read = "one\nabcde\nfgh\ntwo\nabcdefgh"
        assertEquals("abcdefgh", copy(emu, Cell(1, 0), Cell(2, 4)).text(read))
    }

    @Test fun placesThatAgreeAreNoDoubt() {
        val emu = repainted(5, 2, "abcde", "fgh")
        assertEquals("abcdefgh", copy(emu, Cell(0, 0), Cell(1, 4)).text("abcdefgh\nabcdefgh"))
    }

    @Test fun outputThatCameAfterwardsDoesNotMatter() {
        val emu = repainted(10, 3, "$ echo htt", "ps://a.dev", "")
        val read = "$ echo https://a.dev\nhttps://a.dev\n$ ls\nfile1 file2"
        assertEquals("https://a.dev", copy(emu, Cell(0, 7), Cell(1, 9)).text(read))
    }

    @Test fun onlyTheHighlightedTextIsCopied() {
        val emu = repainted(10, 3, "$ echo htt", "ps://a.dev", "")
        // From the middle of the first row to the middle of the second: the read changes only the break.
        assertEquals("ttps:/", copy(emu, Cell(0, 8), Cell(1, 3)).text("$ echo https://a.dev"))
    }

    @Test fun aRowThatDoesNotReachTheEndNeedsNoRead() {
        val emu = repainted(10, 3, "short", "rows here")
        assertFalse(copy(emu, Cell(0, 0), Cell(1, 8)).couldJoin)
    }

    @Test fun aWideGlyphPushedToTheNextRowJoinsWithoutItsBlank() {
        val emu = repainted(5, 2, "abcd", "漢x")
        assertEquals("abcd漢x", copy(emu, Cell(0, 0), Cell(1, 4)).text("abcd漢x"))
    }
}
