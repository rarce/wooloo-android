package dev.herdroid.terminal

/**
 * A selection over several rows as one line: for a command or a link a program broke over rows itself, which no
 * terminal knows of (Claude Code's own wraps are real line breaks).
 *
 * Rows known to have run on by themselves, the terminal's own wraps ([RowEnd.WRAPPED] or [RowEnd.PADDED], marked as
 * drawn or found by the pane's unwrapped text as Copy does), are exact: joined as they are, spaces kept. For the
 * others, the rule, row by row, and nothing else is changed:
 * - A box's border, "│" first or last on the row, is left out with the space beside it, but only when every
 *   selected row has it in the same column, and, on the left, only in what looks like a box: a right border too, or
 *   a box line ("─", "╌", a corner) in that column just above or below the rows. A tree's "│" has neither.
 * - The rows after the first lose their indent.
 * - A row that stops short of the width its box allows was broken by the program at a space, which it left out:
 *   one space joins it to the next. A full row was broken where it ran out of room: it joins directly. The width is
 *   up to a right border's padding, or else the screen's, less one column: programs may leave the last one empty
 *   (Claude's boxes do, its tool output doesn't). A row one column short of it, before a row that starts with a
 *   wide glyph, is full too: that glyph didn't fit in one column.
 *
 * The ambiguous case: a row whose last word ends exactly at the edge (or one column before the screen's), broken at
 * the space after it, looks full, so the next word is joined without the space. Nothing on the screen tells them apart.
 * So does a box line in the column above a tree. That is why the sheet shows the line before it is copied.
 */
object OneLine {
    private const val BORDER = "│"
    private const val BOX_LINES = "─━┄┅┈┉╌╍═┌┐└┘╭╮╰╯├┤┬┴┼"

    /**
     * [selection] of [emu] as one line; null unless it is over more than one row. [joins] says how rows end where the
     * pane's unwrapped text told ([UnwrappedJoins]).
     */
    fun text(emu: TerminalEmulator, selection: TerminalSelection, joins: Map<Int, Byte> = emptyMap()): String? {
        val rows = (selection.start.row..selection.end.row).filter { it in 0 until emu.rows }
        if (rows.size < 2) return null
        val right = sharedBorder(emu, rows) { lastFilled(emu, it) }
        val left = sharedBorder(emu, rows) { firstFilled(emu, it) }?.takeIf { right != null || boxLineBeside(emu, rows, it) }
        // The columns a row's text can use; a border's padding space included, which trimming takes care of.
        val first = left?.plus(1) ?: 0
        val last = right?.minus(1) ?: (emu.cols - 1)
        // A row reaching this column is full: before a right border's padding, or the screen's last but one.
        val edge = if (right != null) last - 1 else emu.cols - 2
        val out = StringBuilder()
        var ranOnBefore = false
        var fullBefore = false
        // The row before stopped one column short of the edge: a wide glyph wouldn't have fit.
        var oneShort = false
        for ((i, row) in rows.withIndex()) {
            val range = selection.columns(row, emu.cols) ?: continue
            val ending = emu.wrapAt(row).takeIf { it != RowEnd.LINE } ?: joins[row] ?: RowEnd.LINE
            val ranOn = row != rows.last() && ending != RowEnd.LINE && range.last == emu.cols - 1
            val from = if (ranOnBefore) range.first else maxOf(range.first, first)
            val to = if (ranOn) range.last else minOf(range.last, last)
            var piece = buildString {
                for (x in from..to) {
                    if (ranOn && ending == RowEnd.PADDED && x == emu.cols - 1) continue
                    val cell = emu.textAt(x, row)
                    if (KittyGraphics.isPlaceholder(cell)) append(' ') else append(cell)
                }
            }
            if (!ranOn) piece = piece.trimEnd()
            if (!ranOnBefore) {
                // The border's padding space, then on the next rows the indent, and the space the program left out.
                if (i == 0 && left != null && range.first <= left + 1) piece = piece.removePrefix(" ")
                if (i > 0) piece = piece.trimStart()
                if (i > 0 && piece.isNotEmpty() && out.isNotEmpty() && !fullBefore && !(startsWide(emu, row, from) && oneShort)) out.append(' ')
            }
            out.append(piece)
            ranOnBefore = ranOn
            val end = lastFilledBefore(emu, row, last + 1)
            fullBefore = emu.wrapAt(row) != RowEnd.LINE || (end != null && end >= edge)
            oneShort = end == edge - 1
        }
        return out.toString()
    }

    /** Whether the first glyph of [row] from [from] on is a wide one. */
    private fun startsWide(emu: TerminalEmulator, row: Int, from: Int): Boolean {
        val x = (from until emu.cols).firstOrNull { emu.textAt(it, row).isNotBlank() } ?: return false
        return x + 1 < emu.cols && emu.textAt(x + 1, row).isEmpty()
    }

    /** A box line in [column] just above or below [rows]. */
    private fun boxLineBeside(emu: TerminalEmulator, rows: List<Int>, column: Int): Boolean =
        listOf(rows.first() - 1, rows.last() + 1).any { row ->
            row in 0 until emu.rows && emu.textAt(column, row).let { it.length == 1 && it[0] in BOX_LINES }
        }

    /** The column every row in [rows] has a border at, as [at] finds it; null unless they all do. */
    private fun sharedBorder(emu: TerminalEmulator, rows: List<Int>, at: (Int) -> Int?): Int? {
        val column = at(rows.first()) ?: return null
        return column.takeIf { rows.all { row -> at(row) == column && emu.textAt(column, row) == BORDER } }
    }

    private fun firstFilled(emu: TerminalEmulator, row: Int): Int? = (0 until emu.cols).firstOrNull { emu.textAt(it, row).isNotBlank() }

    private fun lastFilled(emu: TerminalEmulator, row: Int): Int? = (emu.cols - 1 downTo 0).firstOrNull { emu.textAt(it, row).isNotBlank() }

    /** The last column before [limit] that [row] has text on, a wide glyph's second half included. */
    private fun lastFilledBefore(emu: TerminalEmulator, row: Int, limit: Int): Int? {
        val x = (minOf(limit, emu.cols) - 1 downTo 0).firstOrNull { emu.textAt(it, row).isNotBlank() } ?: return null
        return if (x + 1 < minOf(limit, emu.cols) && emu.textAt(x + 1, row).isEmpty()) x + 1 else x
    }
}
