package dev.herdroid.terminal

/**
 * A selection over several rows as one line: for a command or a link a program broke over rows itself, which no
 * terminal knows of (Claude Code's own wraps are real line breaks).
 *
 * The rule, row by row, and nothing else is changed:
 * - A box's border, "│" first or last on the row, is left out with the space beside it, but only when every
 *   selected row has it in the same column: one row's "│" alone is text.
 * - The rows after the first lose their indent.
 * - A row that stops short of the width its box allows was broken by the program at a space, which it left out:
 *   one space joins it to the next. A full row was broken where it ran out of room: it joins directly. The width is
 *   up to a right border's padding, or else the screen's, less one column: programs may leave the last one empty
 *   (Claude's boxes do, its tool output doesn't).
 *
 * The ambiguous case: a row whose last word ends exactly at the edge (or one column before the screen's), broken at
 * the space after it, looks full, so the next word is joined without the space. Nothing on the screen tells them apart.
 */
object OneLine {
    private const val BORDER = "│"

    /** [selection] of [emu] as one line; null unless it is over more than one row. */
    fun text(emu: TerminalEmulator, selection: TerminalSelection): String? {
        val rows = (selection.start.row..selection.end.row).filter { it in 0 until emu.rows }
        if (rows.size < 2) return null
        val left = sharedBorder(emu, rows) { firstFilled(emu, it) }
        val right = sharedBorder(emu, rows) { lastFilled(emu, it) }
        // The columns a row's text can use; a border's padding space included, which trimming takes care of.
        val first = left?.plus(1) ?: 0
        val last = right?.minus(1) ?: (emu.cols - 1)
        // A row reaching this column is full: before a right border's padding, or the screen's last but one.
        val edge = if (right != null) last - 1 else emu.cols - 2
        val out = StringBuilder()
        var fullBefore = false
        for ((i, row) in rows.withIndex()) {
            val range = selection.columns(row, emu.cols) ?: continue
            val from = maxOf(range.first, first)
            val to = minOf(range.last, last)
            var piece = buildString {
                for (x in from..to) {
                    val cell = emu.textAt(x, row)
                    if (KittyGraphics.isPlaceholder(cell)) append(' ') else append(cell)
                }
            }.trimEnd()
            // The border's padding space, then on the next rows the indent.
            if (i == 0 && left != null && range.first <= left + 1) piece = piece.removePrefix(" ")
            if (i > 0) piece = piece.trimStart()
            if (i > 0 && piece.isNotEmpty() && out.isNotEmpty() && !fullBefore) out.append(' ')
            out.append(piece)
            fullBefore = isFull(emu, row, edge)
        }
        return out.toString()
    }

    /** Whether [row] has text up to [edge], the last column it can use, or ran on by itself. */
    private fun isFull(emu: TerminalEmulator, row: Int, edge: Int): Boolean {
        if (emu.wrapAt(row) != RowEnd.LINE) return true
        val end = lastFilledBefore(emu, row, edge + 1) ?: return false
        return end >= edge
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
