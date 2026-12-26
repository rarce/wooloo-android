package dev.herdroid.terminal

/** A cell of the screen, ordered as it is read: by row, then by column. */
data class Cell(val row: Int, val col: Int) : Comparable<Cell> {
    override fun compareTo(other: Cell): Int = if (row != other.row) row.compareTo(other.row) else col.compareTo(other.col)
}

/**
 * The cells from [start] to [end], both included, in reading order: the rest of [start]'s row, the rows between,
 * and [end]'s row up to it. A wide glyph is never cut: [of] widens the ends over both of its cells.
 */
data class TerminalSelection(val start: Cell, val end: Cell) {
    init { require(start <= end) }

    fun contains(cell: Cell): Boolean = cell in start..end

    /** The columns selected on [row], as a range, or null if it has none. */
    fun columns(row: Int, cols: Int): IntRange? = when {
        row < start.row || row > end.row -> null
        else -> (if (row == start.row) start.col else 0)..(if (row == end.row) end.col else cols - 1)
    }

    /**
     * The text of the cells. A row whose line ran on to the next by itself ([TerminalEmulator.wrapAt]), or that
     * [joins] says does (how it ends, as [RowEnd]), joins it as one line; any other row is a line of its own, with the
     * blanks at its end left out. Rows a repaint drew can't be
     * told apart (herdr places each of them), so a line it wrapped comes out as one line per row. A wide glyph counts
     * once, and an image's placeholder as a space.
     */
    fun text(emu: TerminalEmulator, joins: Map<Int, Byte> = emptyMap()): String = buildString {
        for (row in start.row..end.row) {
            if (row !in 0 until emu.rows) continue
            val range = columns(row, emu.cols) ?: continue
            val ending = emu.wrapAt(row).takeIf { it != RowEnd.LINE } ?: joins[row] ?: RowEnd.LINE
            val runsOn = row < end.row && ending != RowEnd.LINE && range.last == emu.cols - 1
            val line = buildString {
                for (x in range) {
                    if (ending == RowEnd.PADDED && x == emu.cols - 1) continue
                    val cell = emu.textAt(x, row)
                    if (KittyGraphics.isPlaceholder(cell)) append(' ') else append(cell)
                }
            }
            append(if (runsOn) line else line.trimEnd())
            if (!runsOn && row < end.row) append('\n')
        }
    }

    companion object {
        /** From [a] to [b] in whichever order, each end widened over the wide glyph it is on, within [emu]. */
        fun of(emu: TerminalEmulator, a: Cell, b: Cell): TerminalSelection {
            val first = clamp(emu, minOf(a, b))
            val last = clamp(emu, maxOf(a, b))
            return TerminalSelection(glyphStart(emu, first), glyphEnd(emu, last))
        }

        /**
         * The word at [cell]: the run of cells around it that aren't [isSeparator]. Paths, URLs and flags stay
         * whole. On a blank, the nearest word on that row, else the last one on the nearest row above, then below,
         * that has one; on a screen with nothing, the cell itself.
         */
        fun wordAt(emu: TerminalEmulator, cell: Cell): TerminalSelection {
            val at = clamp(emu, cell)
            val found = nonBlankNear(emu, at) ?: return of(emu, at, at)
            var from = found.col
            var to = found.col
            val separator = isSeparator(emu.textAt(found.col, found.row))
            fun same(x: Int) = isSeparator(emu.textAt(x, found.row)) == separator && !isBlank(emu, x, found.row)
            while (from > 0 && (emu.textAt(from - 1, found.row).isEmpty() || same(from - 1))) from--
            while (to + 1 < emu.cols && (emu.textAt(to + 1, found.row).isEmpty() || same(to + 1))) to++
            // A separator alone (a box's edge) is a word of one glyph.
            if (separator) { from = found.col; to = found.col }
            return of(emu, Cell(found.row, from), Cell(found.row, to))
        }

        private fun nonBlankNear(emu: TerminalEmulator, at: Cell): Cell? {
            if (!isBlank(emu, at.col, at.row)) return at
            nearestOnRow(emu, at.row, at.col)?.let { return Cell(at.row, it) }
            for (distance in 1 until emu.rows) {
                val above = at.row - distance
                if (above >= 0) lastOnRow(emu, above)?.let { return Cell(above, it) }
                val below = at.row + distance
                if (below < emu.rows) nearestOnRow(emu, below, 0)?.let { return Cell(below, it) }
            }
            return null
        }

        private fun nearestOnRow(emu: TerminalEmulator, row: Int, col: Int): Int? {
            for (distance in 1 until emu.cols) {
                if (col - distance >= 0 && !isBlank(emu, col - distance, row)) return col - distance
                if (col + distance < emu.cols && !isBlank(emu, col + distance, row)) return col + distance
            }
            return if (!isBlank(emu, col, row)) col else null
        }

        private fun lastOnRow(emu: TerminalEmulator, row: Int): Int? =
            (emu.cols - 1 downTo 0).firstOrNull { !isBlank(emu, it, row) }

        private fun isBlank(emu: TerminalEmulator, x: Int, y: Int): Boolean {
            val text = emu.textAt(x, y)
            // The right half of a wide glyph belongs to its left half.
            if (text.isEmpty()) return x == 0 || isBlank(emu, x - 1, y)
            return text.isBlank() || KittyGraphics.isPlaceholder(text)
        }

        /** What a word stops at: blanks, quotes and brackets, and the lines and blocks boxes are drawn with. */
        internal fun isSeparator(cell: String): Boolean {
            if (cell.isEmpty()) return false
            if (cell.isBlank() || KittyGraphics.isPlaceholder(cell)) return true
            val c = cell[0]
            return c.code in 0x2500..0x259F || c in "\"'`()[]{}<>,;|"
        }

        private fun clamp(emu: TerminalEmulator, cell: Cell) =
            Cell(cell.row.coerceIn(0, emu.rows - 1), cell.col.coerceIn(0, emu.cols - 1))

        private fun glyphStart(emu: TerminalEmulator, cell: Cell): Cell {
            var col = cell.col
            while (col > 0 && emu.textAt(col, cell.row).isEmpty()) col--
            return Cell(cell.row, col)
        }

        private fun glyphEnd(emu: TerminalEmulator, cell: Cell): Cell {
            var col = glyphStart(emu, cell).col
            while (col + 1 < emu.cols && emu.textAt(col + 1, cell.row).isEmpty()) col++
            return Cell(cell.row, col)
        }
    }
}

/**
 * Where a selection is in the view, in pixels: from the [top] of its first row to the [bottom] of its handles, either
 * of which can be out of the [visibleTop]..[visibleBottom] the view shows it in, and the [endX] of its end.
 */
data class SelectionPlace(val top: Float, val bottom: Float, val endX: Float, val visibleTop: Float, val visibleBottom: Float)

/**
 * A selection taken away from the terminal to be copied: the [selection] on the [screen] that held it, which nothing
 * changes any more. Its text can wait for the pane's unwrapped text to tell where lines ran on ([UnwrappedJoins]).
 */
class SelectionCopy(val screen: TerminalEmulator, val selection: TerminalSelection) {
    /** Whether a row of it could have run on to the next one: only then can a read change the text. */
    val couldJoin: Boolean get() = (selection.start.row until selection.end.row).any {
        screen.wrapAt(it) == RowEnd.LINE && UnwrappedJoins.couldRunOn(screen, it)
    }

    /** The highlighted text, its rows joined where they ran on by themselves or, without doubt, [read] says so. */
    fun text(read: String? = null): String =
        selection.text(screen, read?.let { UnwrappedJoins.joins(screen, selection, it) }.orEmpty())

    /**
     * Whether [oneLine] is exact, not a guess: every row but the last ran on, as the terminal marked it or [read]
     * found it. Rows that ended a line of their own, like a command an agent broke itself in a box, are joined by
     * [OneLine]'s rule, which can be wrong.
     */
    fun exact(read: String? = null): Boolean {
        val joins = read?.let { UnwrappedJoins.joins(screen, selection, it) }
        return (selection.start.row until selection.end.row).all { screen.wrapAt(it) != RowEnd.LINE || joins?.containsKey(it) == true }
    }

    /** The selection as [OneLine], where it is over several rows, the terminal's wraps found with [read] kept exact. */
    fun oneLine(read: String? = null): String? =
        OneLine.text(screen, selection, read?.let { UnwrappedJoins.joins(screen, selection, it) }.orEmpty())
}

/**
 * What the More sheet offers, from the held screen: the [line] and [link] long-pressed, the whole [screen], and the
 * selection to copy as one line ([SelectionCopy.oneLine]) when it is over several rows.
 */
data class PressedSelection(val line: String, val link: String?, val screen: String, val copy: SelectionCopy? = null)
