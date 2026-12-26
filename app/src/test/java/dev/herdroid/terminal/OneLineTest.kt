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

    @Test fun theTerminalsOwnWrapsAreExact() {
        // Spaces at a row's end or start that the terminal wrapped are text.
        val raw = TerminalEmulator(10, 3).apply { feed("01234567 9 next one") }
        assertEquals("01234567 9 next one", raw.oneLine(Cell(0, 0), Cell(1, 9)))
        val command = TerminalEmulator(10, 3).apply { feed("docker rm -m x") }
        assertEquals("docker rm -m x", command.oneLine(Cell(0, 0), Cell(1, 9)))
    }

    @Test fun wrapsThePanesUnwrappedTextFoundAreExactToo() {
        // Placed row by row, as a repaint does, so only the read tells they ran on.
        val emu = screen("01234567 9", " next one", cols = 10)
        val selection = TerminalSelection.of(emu, Cell(0, 0), Cell(1, 9))
        assertEquals("01234567 9next one", OneLine.text(emu, selection))
        assertEquals("01234567 9 next one", OneLine.text(emu, selection, mapOf(0 to RowEnd.WRAPPED)))
    }

    /** As found on the device: a space in the last column, and one starting the row after a full one. */
    @Test fun spacesAtBothSidesOfAWrapSurviveTheRead() {
        val line = "run: git commit -m \"Keep the spaces at a wrap a b c d e f g h i j k l m n o p q r s t u v w x y z and more words here\"  --verbose"
        val emu = screen(line.take(56), line.drop(56).take(56), line.drop(112), "")
        // Down to the prompt's row, which Core's read leaves out while it is blank.
        val selection = TerminalSelection.of(emu, Cell(0, 0), Cell(3, 40))
        assertEquals(line, OneLine.text(emu, selection, UnwrappedJoins.joins(emu, selection, line).orEmpty()))
    }

    @Test fun commandsTheTerminalWrappedComeOutAsTheyWere() {
        val words = listOf("git", "commit", "-m", "'fix", "the", "bug'", "&&", "rm", "-rf", "build", "docker", "run", "--rm", "-v", "/tmp/a:/b", "x", "-it")
        for (seed in 1..2000) {
            val random = kotlin.random.Random(seed)
            val cols = random.nextInt(20, 57)
            val command = List(random.nextInt(6, 25)) { words[random.nextInt(words.size)] }.joinToString(" ")
            val rows = (command.length + cols - 1) / cols
            if (rows < 2) continue
            val emu = TerminalEmulator(cols, rows + 1).apply { feed(command) }
            assertEquals("seed $seed", command, emu.oneLine(Cell(0, 0), Cell(rows - 1, cols - 1)))
        }
    }

    @Test fun aWideGlyphThatDidntFitJoinsDirectly() {
        // Eight columns inside the box: "abcdefg" left one, too few for 漢.
        assertEquals("abcdefg漢字", screen("│ abcdefg  │", "│ 漢字     │", cols = 12).oneLine(Cell(0, 0), Cell(1, 11)))
        // The last column left empty, as Claude's boxes do: 字 didn't fit in the one before it.
        assertEquals("漢字漢字漢字", screen("漢字漢字", "漢字", cols = 10).oneLine(Cell(0, 0), Cell(1, 9)))
        // With room for it, it was broken at a space.
        assertEquals("漢字漢字 漢字", screen("漢字漢字", "漢字", cols = 12).oneLine(Cell(0, 0), Cell(1, 11)))
    }

    @Test fun aTreesBarIsTextAndABoxsIsABorder() {
        assertEquals("│   ├── a.kt │   └── b.kt", screen("│   ├── a.kt", "│   └── b.kt", cols = 24).oneLine(Cell(0, 0), Cell(1, 23)))
        assertEquals("a b", screen("╭──────╮", "│ a    │", "│ b    │", "╰──────╯", cols = 24).oneLine(Cell(1, 0), Cell(2, 23)))
        assertEquals("a b", screen("─────", "│ a", "│ b", cols = 24).oneLine(Cell(1, 0), Cell(2, 23)))
    }

    @Test fun thePreviewShowsBothEndsOfALongLine() {
        assertEquals("short", dev.herdroid.ui.terminal.oneLinePreview("short"))
        val long = "a".repeat(100) + "MIDDLE" + "z".repeat(100)
        assertEquals("a".repeat(70) + " … " + "z".repeat(70), dev.herdroid.ui.terminal.oneLinePreview(long))
    }
}
