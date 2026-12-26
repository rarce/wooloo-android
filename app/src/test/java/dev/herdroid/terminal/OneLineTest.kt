package dev.herdroid.terminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Copy as one line, on what Claude Code drew on a 56-column phone. */
class OneLineTest {
    private fun screen(vararg rows: String, cols: Int = 56) = TerminalEmulator(cols, rows.size).apply {
        // Placed row by row, as a repaint does: no row is known to run on.
        feed(rows.mapIndexed { i, row -> "\u001b[${i + 1};1H$row" }.joinToString(""))
    }

    private fun TerminalEmulator.oneLine(a: Cell, b: Cell) = OneLine.text(this, TerminalSelection.of(this, a, b))

    // Claude's "Bash command" box, as copied on the device.
    private val bashBox = screen(
        "╌".repeat(56),
        " │ curl -fsSL 'https://example.com/a/really/long/path/t",
        " │ hat/goes/on/and/on/to/wrap/over/rows?query=value&x=1",
        " │ ' -o /tmp/out.json",
        "╌".repeat(56),
    )

    // The command echoed above it.
    private val echo = screen(
        "● Fetching the long URL",
        "  ⎿  \$ curl -fsSL",
        "     'https://example.com/a/really/long/path/that/goes/o",
        "     n/and/on/to/wrap/over/rows?query=value&x=1' -o",
        "     /tmp/out.json",
    )

    private val command = "curl -fsSL 'https://example.com/a/really/long/path/that/goes/on/and/on/to/wrap/over/rows?query=value&x=1' -o /tmp/out.json"

    @Test fun theBashBoxsCommandComesOutWhole() {
        assertEquals("the box leaves the last column empty", 55, bashBox.rowText(1).length)
        assertEquals("from its first word", command, bashBox.oneLine(Cell(1, 3), Cell(3, 55)))
        assertEquals("the border selected too", command, bashBox.oneLine(Cell(1, 0), Cell(3, 55)))
    }

    @Test fun theEchoedCommandComesOutWhole() {
        assertEquals(56, echo.rowText(2).length)
        assertEquals("\$ $command", echo.oneLine(Cell(1, 5), Cell(4, 55)))
    }

    @Test fun aBorderOnlySomeRowsHaveIsText() {
        val emu = screen("│ a table cell", "  next line")
        assertEquals("│ a table cell next line", emu.oneLine(Cell(0, 0), Cell(1, 55)))
    }

    @Test fun aRightBorderGoesTooAndTheBoxsWidthTellsAFullRow() {
        val emu = screen("│ abcdefgh │", "│ ijk      │", "│ lmn      │", cols = 20)
        // "abcdefgh" fills the box: joined directly; "ijk" stops short: a space.
        assertEquals("abcdefghijk lmn", emu.oneLine(Cell(0, 0), Cell(2, 19)))
    }

    @Test fun aWideGlyphAtTheEdgeMakesARowFull() {
        val emu = screen("abcdefgh漢", "字 next", cols = 10)
        assertEquals("abcdefgh漢字 next", emu.oneLine(Cell(0, 0), Cell(1, 9)))
    }

    @Test fun theAmbiguousCaseJoinsWithoutTheSpace() {
        // "the word" ended at the edge and the program broke at the space after it: it reads as full.
        val emu = screen("0123456789", "next", cols = 10)
        assertEquals("0123456789next", emu.oneLine(Cell(0, 0), Cell(1, 9)))
    }

    @Test fun rowsStoppingShortOfTheWidthWereBrokenAtASpace() {
        // A list of rows as long as each other is no sign of fullness.
        val list = screen("- one item", "- two item", "- six item", cols = 40)
        assertEquals("- one item - two item - six item", list.oneLine(Cell(0, 0), Cell(2, 39)))
        // The last column left empty, as Claude's boxes do: full.
        val box = screen("0123456789abcdefghi", "jk", cols = 20)
        assertEquals("0123456789abcdefghijk", box.oneLine(Cell(0, 0), Cell(1, 19)))
    }

    @Test fun oneRowIsNotOffered() {
        assertNull(echo.oneLine(Cell(1, 0), Cell(1, 20)))
    }

    @Test fun aRowThatRanOnByItselfJoinsDirectly() {
        val emu = TerminalEmulator(10, 3).apply { feed("0123456789abc def\r\n") }
        assertEquals("0123456789abc def", emu.oneLine(Cell(0, 0), Cell(1, 9)))
    }
}
