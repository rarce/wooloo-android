package dev.herdroid.terminal

/**
 * Where a selection's rows are one line, told by the pane's text as the server keeps it, unwrapped (Core's
 * `terminal.read`, classic's `pane.read` of `recent_unwrapped`): a row a repaint drew carries no sign that its line
 * runs on, but that text does. Only where it says so without doubt: see [joins].
 */
object UnwrappedJoins {
    /** A row of [text] as a terminal [cols] wide shows it, and how it [ends] ([RowEnd]). */
    data class Row(val text: String, val ends: Byte)

    /**
     * [text]'s lines as rows of [cols] cells, the way [TerminalEmulator] wraps them: a wide glyph that doesn't fit in
     * the last column goes to the next row, leaving it blank. Marks of zero width and the rest of an emoji joined by
     * ZWJ stay with their glyph.
     */
    fun wrap(text: String, cols: Int): List<Row> {
        val rows = ArrayList<Row>()
        for (line in text.split('\n')) {
            val row = StringBuilder()
            var x = 0
            var lastCp = 0
            var offset = 0
            while (offset < line.length) {
                val cp = line.codePointAt(offset)
                offset += Character.charCount(cp)
                if (cp == '\r'.code) continue
                val width = CharWidth.of(cp)
                if (width == 0 || lastCp == 0x200D) { row.appendCodePoint(cp); lastCp = cp; continue }
                if (x + width > cols) {
                    rows += Row(row.toString(), if (x < cols) RowEnd.PADDED else RowEnd.WRAPPED)
                    row.setLength(0)
                    x = 0
                }
                row.appendCodePoint(cp)
                x += width
                lastCp = cp
            }
            rows += Row(row.toString(), RowEnd.LINE)
        }
        return rows
    }

    /** Whether row [y] of [emu] could have run on to the next: its text reaches the last column, or the one before. */
    fun couldRunOn(emu: TerminalEmulator, y: Int): Boolean {
        if (y !in 0 until emu.rows) return false
        fun filled(x: Int) = x >= 0 && emu.textAt(x, y).let { it.isEmpty() || it.isNotBlank() }
        return filled(emu.cols - 1) || filled(emu.cols - 2)
    }

    /**
     * The rows of [selection] on [emu] that [read] shows running on to the next one, and how ([RowEnd]), or null if it can't tell
     * without doubt. The selected rows must be found in [read], wrapped at [emu]'s width, as they are on the screen;
     * where they are found more than once, the screen's rows around them must tell the places apart, or all of them
     * agree. Found nowhere, or in places that disagree, it's null: then rows are copied one line each.
     */
    fun joins(emu: TerminalEmulator, selection: TerminalSelection, read: String): Map<Int, Byte>? {
        val first = selection.start.row
        val last = selection.end.row
        if (last <= first) return emptyMap()
        val wrapped = wrap(read, emu.cols)
        fun screenRow(y: Int) = emu.rowText(y).trimEnd()
        // Core leaves out the blank rows under the last text: past its end, a blank row matches.
        fun matches(at: Int, from: Int, to: Int) = (from..to).all { y ->
            val i = at + (y - first)
            if (i >= wrapped.size) i > 0 && screenRow(y).isEmpty()
            else i >= 0 && wrapped[i].text.trimEnd() == screenRow(y)
        }
        var candidates = (wrapped.indices).filter { matches(it, first, last) }
        var above = first
        var below = last
        // More of the screen around them, a row at a time, until one place is left.
        while (candidates.size > 1 && (above > 0 || below < emu.rows - 1)) {
            if (above > 0) above--
            if (below < emu.rows - 1) below++
            candidates = candidates.filter { matches(it, above, below) }
        }
        if (candidates.isEmpty()) return null
        val answers = candidates.map { at ->
            (first until last).associateWith { y -> wrapped[at + (y - first)].ends }.filterValues { it != RowEnd.LINE }
        }.distinct()
        return answers.singleOrNull()
    }
}
