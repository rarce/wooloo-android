package dev.herdroid.terminal

/**
 * A screen-grid terminal emulator sized for herdr's server-rendered pane frames.
 *
 * herdr does the heavy lifting (it runs the real VT engine for each pane) and streams compact
 * ANSI repaints: synchronized-output brackets, CUP positioning, full SGR state per run,
 * `2J` on full redraws, cursor visibility/shape and OSC 8 hyperlinks. This class decodes that
 * stream (plus common extras for robustness) into a grid the renderer can draw.
 *
 * Not thread-safe by itself; [TerminalModel] guards it with a lock.
 */
class TerminalEmulator(
    cols: Int = 80,
    rows: Int = 24,
    /** kitty graphics: images and virtual placements, drawn where their placeholder cells are. */
    val graphics: KittyGraphics = KittyGraphics(),
    /** How many of the rows that scroll off the top of the primary screen to keep, for [withHistory]. */
    private val historyLimit: Int = 0,
) {

    var cols: Int = cols.coerceAtLeast(1); private set
    var rows: Int = rows.coerceAtLeast(1); private set

    // Grid storage as parallel arrays (row-major).
    private var text: Array<String> = Array(this.cols * this.rows) { " " }
    private var fgs = IntArray(this.cols * this.rows)
    private var bgs = IntArray(this.cols * this.rows)
    private var attrs = IntArray(this.cols * this.rows)
    private var linkIds = IntArray(this.cols * this.rows)
    /**
     * Of each row, whether the text written on it ran on to the next row by itself: [RowEnd.WRAPPED], or [RowEnd.PADDED]
     * when a wide glyph that didn't fit left its last column blank. [RowEnd.LINE] for a line that ended there, and for any
     * row drawn by placing the cursor, as repaints are: there it can't be told.
     */
    private var wraps = ByteArray(this.rows)

    private class HistoryRow(
        val text: Array<String>, val fgs: IntArray, val bgs: IntArray, val attrs: IntArray, val links: IntArray, val wrap: Byte,
    )
    /** The rows that scrolled off the top, oldest first: see [historyLimit]. */
    private val history = ArrayDeque<HistoryRow>()
    val historyRows: Int get() = history.size

    /**
     * Whether herdr-core's paint of a terminal, which it starts each attach with, is all in: it ends by telling the
     * win32-input-mode (`?9001`), after the history, the screen and the cursor.
     */
    var painted = false; private set

    /** OSC 8 targets; index+1 is stored per cell (0 means no link). */
    private val links = ArrayList<String>()
    private val linkIndex = HashMap<String, Int>()

    var cursorX = 0; private set
    var cursorY = 0; private set
    var cursorVisible = true; private set
    var cursorShape = CursorShape.BLOCK; private set

    /** Bumped on every mutation so renderers can skip identical frames. */
    var revision: Long = 0; private set

    // Current pen.
    private var penFg = Color.DEFAULT
    private var penBg = Color.DEFAULT
    private var penAttrs = 0
    private var penLink = 0
    private var pendingWrap = false
    private var scrollTop = 0
    private var scrollBottom = this.rows - 1
    private var savedX = 0
    private var savedY = 0
    /** The alternate screen's saved cursor while the primary one is up; [Screen] has the primary's meanwhile. */
    private var alternateSavedX = 0
    private var alternateSavedY = 0

    // Parser state.
    private var state = State.GROUND
    private val params = StringBuilder()
    private var intermediate: Char? = null
    private var privateMarker: Char? = null
    private val oscBuffer = StringBuilder()
    private val apcBuffer = StringBuilder()
    private var apcOverflow = false

    private val replies = ArrayList<ByteArray>()
    private var utf8Remaining = 0
    private var utf8Codepoint = 0
    private var lastPrintedIndex = -1
    private var lastPrintedCp = 0
    /** What REP (`CSI n b`) repeats: the last character printed that takes a cell, or 0. Moving the cursor keeps it. */
    private var repeatable = 0

    private data class Rendition(val fg: Int, val bg: Int, val attrs: Int)
    private class Screen(
        val cols: Int, val rows: Int, val text: Array<String>, val fgs: IntArray, val bgs: IntArray,
        val attrs: IntArray, val links: IntArray, val cursorX: Int, val cursorY: Int, val rendition: Rendition?,
        val savedX: Int, val savedY: Int,
    )
    private var primary: Screen? = null
    val alternateScreen: Boolean get() = primary != null

    /** The DECSET mouse tracking mode the app turned on (9, 1000, 1002 or 1003), or 0. */
    var mouseTracking: Int = 0
        private set
    /** DECSET 1006: mouse reports in SGR form rather than the legacy X10 bytes. */
    var mouseSgr: Boolean = false
        private set
    /** DECSET 1007: wheel turns into cursor keys while the alternate screen is up. */
    var alternateScroll: Boolean = false
        private set

    /** [saveCursor] is 1049's: entering also saves the cursor in the primary screen's ESC 7 slot, and the pen. */
    private fun alternate(on: Boolean, saveCursor: Boolean) {
        if (on && primary == null) {
            // 1049 replaces what an earlier ESC 7 saved there, as Ghostty does; 47 and 1047 leave it.
            primary = Screen(cols, rows, text, fgs, bgs, attrs, linkIds, cursorX, cursorY,
                if (saveCursor) Rendition(penFg, penBg, penAttrs) else null,
                if (saveCursor) cursorX else savedX, if (saveCursor) cursorY else savedY)
            savedX = alternateSavedX; savedY = alternateSavedY
            text = Array(cols * rows) { " " }
            wraps = ByteArray(rows)
            fgs = IntArray(text.size)
            bgs = IntArray(text.size)
            attrs = IntArray(text.size)
            linkIds = IntArray(text.size)
            moveTo(0, 0)
        } else if (!on) {
            val saved = primary ?: return
            primary = null
            val width = cols
            val height = rows
            cols = saved.cols; rows = saved.rows
            text = saved.text; fgs = saved.fgs; bgs = saved.bgs; attrs = saved.attrs; linkIds = saved.links
            wraps = ByteArray(rows)
            // Before the resize, which moves both cursors along with their rows.
            cursorX = saved.cursorX; cursorY = saved.cursorY
            alternateSavedX = savedX; alternateSavedY = savedY
            savedX = saved.savedX; savedY = saved.savedY
            resize(width, height)
            saved.rendition?.let { penFg = it.fg; penBg = it.bg; penAttrs = it.attrs }
            moveTo(cursorX, cursorY)
        }
        scrollTop = 0
        scrollBottom = rows - 1
        repeatable = 0
    }

    /**
     * Fewer rows drop the blank ones below the cursor first and then rows from the top, like the
     * terminal the server keeps (Ghostty): the program may not redraw after it. Claude Code doesn't
     * when the old size is back before it looks, and its prompt is in the last rows.
     *
     * That is where the two agree on the alternate screen, which Claude Code uses. On the primary one,
     * growing back only adds blank rows here, while Ghostty brings rows back from its scrollback.
     * And a row of written spaces is blank here but not to Ghostty, which only drops erased ones; Claude
     * Code's prompts leave none, and end on the last row.
     */
    fun resize(newCols: Int, newRows: Int) {
        val c = newCols.coerceAtLeast(1)
        val r = newRows.coerceAtLeast(1)
        if (c == cols && r == rows) return
        val newText = Array(c * r) { " " }
        val newFg = IntArray(c * r)
        val newBg = IntArray(c * r)
        val newAttrs = IntArray(c * r)
        val newLinks = IntArray(c * r)
        var kept = rows
        while (kept > r && kept - 1 > cursorY && (0 until cols).all { text[(kept - 1) * cols + it].isBlank() }) kept--
        val dropped = (kept - r).coerceAtLeast(0)
        for (y in 0 until minOf(rows, r)) {
            for (x in 0 until minOf(cols, c)) {
                val from = (y + dropped) * cols + x
                val to = y * c + x
                newText[to] = text[from]
                newFg[to] = fgs[from]
                newBg[to] = bgs[from]
                newAttrs[to] = attrs[from]
                newLinks[to] = linkIds[from]
            }
        }
        // Wider or narrower, the rows no longer end where they ran on.
        wraps = if (c == cols) ByteArray(r) { y -> wraps.getOrElse(y + dropped) { RowEnd.LINE } } else ByteArray(r)
        cols = c; rows = r
        text = newText; fgs = newFg; bgs = newBg; attrs = newAttrs; linkIds = newLinks
        cursorX = cursorX.coerceIn(0, cols - 1)
        cursorY = (cursorY - dropped).coerceIn(0, rows - 1)
        savedY = (savedY - dropped).coerceAtLeast(0)
        scrollTop = 0
        scrollBottom = rows - 1
        pendingWrap = false
        revision++
    }

    fun reset() {
        primary = null
        mouseTracking = 0
        mouseSgr = false
        alternateScroll = false
        graphics.screenReset()
        apcBuffer.setLength(0)
        utf8Remaining = 0
        lastPrintedIndex = -1
        lastPrintedCp = 0
        repeatable = 0
        pendingWrap = false
        scrollTop = 0
        scrollBottom = rows - 1
        savedX = 0
        savedY = 0
        alternateSavedX = 0
        alternateSavedY = 0
        clearRegion(0, cols * rows)
        links.clear(); linkIndex.clear()
        history.clear()
        painted = false
        cursorX = 0; cursorY = 0
        penFg = Color.DEFAULT; penBg = Color.DEFAULT; penAttrs = 0; penLink = 0
        state = State.GROUND
        revision++
    }

    /**
     * The screen as it is now, to draw and read while this one goes on taking frames: its cells, links and
     * cursor. Its images are this one's, so one deleted meanwhile is gone from both. Nothing should feed it.
     */
    fun copy(): TerminalEmulator = TerminalEmulator(cols, rows, graphics).also {
        it.text = text.copyOf()
        it.fgs = fgs.copyOf()
        it.bgs = bgs.copyOf()
        it.attrs = attrs.copyOf()
        it.linkIds = linkIds.copyOf()
        it.links.addAll(links)
        it.wraps = wraps.copyOf()
        it.cursorX = cursorX
        it.cursorY = cursorY
        it.cursorVisible = cursorVisible
        it.cursorShape = cursorShape
        it.revision = revision
    }

    /**
     * The history kept and the screen under it as one tall screen without a cursor, to read. Nothing should feed it.
     * Without the blank row that herdr-core's paint pushes off after the history.
     */
    fun withHistory(): TerminalEmulator {
        val count = if (history.lastOrNull()?.text?.all { it.isBlank() } == true) history.size - 1 else history.size
        return tallScreen(count)
    }

    private fun tallScreen(count: Int): TerminalEmulator = TerminalEmulator(cols, count + rows, graphics).also {
        val above = count * cols
        for (y in 0 until count) {
            val row = history[y]
            // A row kept at another width is cut, or leaves the rest blank.
            val n = minOf(cols, row.text.size)
            row.text.copyInto(it.text, y * cols, 0, n)
            row.fgs.copyInto(it.fgs, y * cols, 0, n)
            row.bgs.copyInto(it.bgs, y * cols, 0, n)
            row.attrs.copyInto(it.attrs, y * cols, 0, n)
            row.links.copyInto(it.linkIds, y * cols, 0, n)
            it.wraps[y] = row.wrap
        }
        text.copyInto(it.text, above)
        fgs.copyInto(it.fgs, above)
        bgs.copyInto(it.bgs, above)
        attrs.copyInto(it.attrs, above)
        linkIds.copyInto(it.linkIds, above)
        wraps.copyInto(it.wraps, count)
        it.links.addAll(links)
        it.cursorVisible = false
    }

    // ---- Cell accessors for renderers -------------------------------------------------

    fun textAt(x: Int, y: Int): String = text[y * cols + x]
    fun fgAt(x: Int, y: Int): Int = fgs[y * cols + x]
    fun bgAt(x: Int, y: Int): Int = bgs[y * cols + x]
    fun attrsAt(x: Int, y: Int): Int = attrs[y * cols + x]
    fun linkAt(x: Int, y: Int): String? {
        if (x !in 0 until cols || y !in 0 until rows) return null
        val id = linkIds[y * cols + x]
        return if (id == 0) null else links.getOrNull(id - 1)
    }

    /** How row [y] ends: [RowEnd.LINE], [RowEnd.WRAPPED] or [RowEnd.PADDED]; see [wraps]. */
    fun wrapAt(y: Int): Byte = if (y in 0 until rows) wraps[y] else RowEnd.LINE

    fun rowText(y: Int): String = buildString {
        for (x in 0 until cols) {
            val cell = text[y * cols + x]
            // A kitty image placeholder is part of a picture, not text.
            if (KittyGraphics.isPlaceholder(cell)) append(' ') else if (cell.isNotEmpty()) append(cell)
        }
    }.trimEnd()

    /** The rows down to the last one with something on it: text, a background, an image or the visible cursor. */
    fun usedRows(): Int {
        var last = if (cursorVisible) cursorY else -1
        for (i in text.indices.reversed()) {
            if (i / cols <= last) break
            if (text[i].isNotBlank() || bgs[i] != Color.DEFAULT || attrs[i] and Attr.INVERSE != 0) last = i / cols
        }
        return last + 1
    }

    /** Answers to queries the program made (the kitty graphics query), oldest first; clears them. */
    fun takeReplies(): List<ByteArray> {
        if (replies.isEmpty()) return emptyList()
        return ArrayList(replies).also { replies.clear() }
    }

    /**
     * The runs of kitty Unicode placeholder cells on row [y] whose image and virtual placement
     * are known, following kitty's rules (as Ghostty implements them): the foreground colour is
     * the image id's low 24 bits, the diacritics give the image row, column and id's high byte,
     * and a cell without them continues the run to its left.
     */
    fun imageRuns(y: Int): List<ImageRun> {
        if (!graphics.hasImages || y !in 0 until rows) return emptyList()
        var result: ArrayList<ImageRun>? = null
        var start = -1
        var low = 0; var high = -1; var row = 0; var col = 0; var width = 0
        fun flush() {
            if (start < 0) return
            val id = low or ((if (high < 0) 0 else high) shl 24)
            val image = graphics.image(id)
            val placement = graphics.placement(id)
            if (image != null && placement != null) {
                (result ?: ArrayList<ImageRun>().also { result = it })
                    .add(ImageRun(image, start, width, col, row, placement.first, placement.second))
            }
            start = -1
        }
        for (x in 0 until cols) {
            val i = y * cols + x
            val cell = text[i]
            if (!KittyGraphics.isPlaceholder(cell)) { flush(); continue }
            val fg = fgs[i]
            val cellLow = when {
                Color.isRgb(fg) -> Color.rgbValue(fg)
                Color.isIndexed(fg) -> Color.index(fg)
                else -> 0
            }
            var cellRow = -1; var cellCol = -1; var cellHigh = -1
            var offset = Character.charCount(KittyGraphics.PLACEHOLDER)
            var n = 0
            while (offset < cell.length && n < 3) {
                val cp = cell.codePointAt(offset)
                val index = KittyGraphics.diacriticIndex(cp)
                when (n) {
                    0 -> cellRow = index
                    1 -> cellCol = index
                    2 -> cellHigh = if (index in 0..255) index else -1
                }
                offset += Character.charCount(cp); n++
            }
            val continues = start >= 0 && cellLow == low &&
                (cellRow < 0 || cellRow == row) &&
                (cellCol < 0 || cellCol == col + width) &&
                (cellHigh < 0 || cellHigh == high)
            if (continues) { width++; continue }
            flush()
            start = x; low = cellLow; high = cellHigh
            row = maxOf(cellRow, 0); col = maxOf(cellCol, 0); width = 1
        }
        flush()
        return result ?: emptyList()
    }

    /** The image whose cells include column [x] of row [y], or null. */
    fun imageAt(x: Int, y: Int): KittyImage? = imageRuns(y).firstOrNull { x in it.x until it.x + it.cells }?.image

    fun screenText(): String = (0 until rows).joinToString("\n") { rowText(it) }.trimEnd()

    // ---- Input ------------------------------------------------------------------------

    fun feed(bytes: ByteArray, offset: Int = 0, length: Int = bytes.size) {
        for (i in offset until offset + length) {
            val b = bytes[i].toInt() and 0xFF
            if (utf8Remaining > 0) {
                if (b and 0xC0 == 0x80) {
                    utf8Codepoint = (utf8Codepoint shl 6) or (b and 0x3F)
                    utf8Remaining--
                    if (utf8Remaining == 0) {
                        val cp = if (utf8Codepoint in 0..0x10FFFF && utf8Codepoint !in 0xD800..0xDFFF) {
                            utf8Codepoint
                        } else {
                            0xFFFD
                        }
                        onCodepoint(cp)
                    }
                    continue
                }
                // Invalid continuation: emit replacement and reprocess this byte.
                utf8Remaining = 0
                onCodepoint(0xFFFD)
            }
            when {
                b < 0x80 -> onCodepoint(b)
                b and 0xE0 == 0xC0 -> { utf8Codepoint = b and 0x1F; utf8Remaining = 1 }
                b and 0xF0 == 0xE0 -> { utf8Codepoint = b and 0x0F; utf8Remaining = 2 }
                b and 0xF8 == 0xF0 -> { utf8Codepoint = b and 0x07; utf8Remaining = 3 }
                else -> onCodepoint(0xFFFD)
            }
        }
        revision++
    }

    fun feed(text: String) = feed(text.toByteArray(Charsets.UTF_8))

    private fun onCodepoint(cp: Int) {
        when (state) {
            State.GROUND -> ground(cp)
            State.ESCAPE -> escape(cp)
            State.CSI -> csi(cp)
            State.OSC -> osc(cp)
            State.OSC_ESC -> {
                if (cp == '\\'.code) { finishOsc(); state = State.GROUND } else {
                    oscBuffer.clear(); state = State.GROUND; onCodepoint(cp)
                }
            }
            State.STRING -> if (cp == 0x1B) state = State.STRING_ESC else if (cp == 0x07) state = State.GROUND
            State.STRING_ESC -> state = if (cp == '\\'.code) State.GROUND else State.STRING
            State.CHARSET -> state = State.GROUND
            State.APC -> when (cp) {
                0x1B -> state = State.APC_ESC
                else -> if (apcBuffer.length < MAX_APC) apcBuffer.appendCodePoint(cp) else apcOverflow = true
            }
            State.APC_ESC -> if (cp == '\\'.code) {
                state = State.GROUND
                finishApc()
            } else {
                // An ESC inside the command ends it unfinished; the byte starts a new sequence.
                apcBuffer.setLength(0)
                state = State.ESCAPE
                onCodepoint(cp)
            }
        }
    }

    private fun ground(cp: Int) {
        when (cp) {
            0x1B -> { state = State.ESCAPE }
            0x0D -> { cursorX = 0; pendingWrap = false }
            0x0A, 0x0B, 0x0C -> { wraps[cursorY] = RowEnd.LINE; lineFeed() }
            0x08 -> { if (cursorX > 0) cursorX--; pendingWrap = false }
            0x09 -> { cursorX = minOf(cols - 1, (cursorX / 8 + 1) * 8); pendingWrap = false }
            0x07, 0x00, 0x0E, 0x0F -> Unit
            else -> if (cp >= 0x20 && cp != 0x7F) print(cp)
        }
    }

    private fun escape(cp: Int) {
        state = State.GROUND
        when (cp.toChar()) {
            '[' -> { params.clear(); intermediate = null; privateMarker = null; state = State.CSI }
            ']' -> { oscBuffer.clear(); state = State.OSC }
            '_' -> { apcBuffer.setLength(0); apcOverflow = false; state = State.APC }
            'P', 'X', '^' -> state = State.STRING
            '(', ')', '*', '+' -> state = State.CHARSET
            '7' -> { savedX = cursorX; savedY = cursorY }
            '8' -> moveTo(savedX, savedY)
            'D' -> lineFeed()
            'E' -> { cursorX = 0; lineFeed() }
            'M' -> reverseIndex()
            'c' -> reset()
            else -> Unit
        }
    }

    private fun csi(cp: Int) {
        val c = cp.toChar()
        when {
            c in '0'..'9' || c == ';' || c == ':' -> if (params.length < 1024) params.append(c)
            c in "?<=>" && params.isEmpty() -> privateMarker = c
            cp in 0x20..0x2F -> intermediate = c
            cp in 0x40..0x7E -> { state = State.GROUND; dispatchCsi(c) }
            cp == 0x1B -> state = State.ESCAPE
            else -> Unit
        }
    }

    private fun osc(cp: Int) {
        when (cp) {
            0x07 -> { finishOsc(); state = State.GROUND }
            0x1B -> state = State.OSC_ESC
            else -> if (oscBuffer.length < 4096) oscBuffer.appendCodePoint(cp)
        }
    }

    private fun finishOsc() {
        val data = oscBuffer.toString()
        oscBuffer.clear()
        // OSC 8 ; params ; URI
        if (data.startsWith("8;")) {
            val uri = data.substringAfter(';').substringAfter(';', "")
            penLink = if (uri.isEmpty()) 0 else linkIndex.getOrPut(uri) {
                links.add(uri); links.size
            }
        }
    }

    private fun finishApc() {
        if (!apcOverflow && apcBuffer.isNotEmpty() && apcBuffer[0] == 'G') {
            graphics.command(apcBuffer.substring(1))?.let { if (replies.size < MAX_REPLIES) replies.add(it) }
        }
        apcBuffer.setLength(0)
        // Don't hold on to a large payload's buffer.
        if (apcBuffer.capacity() > 64 * 1024) apcBuffer.trimToSize()
    }

    // ---- Printing ---------------------------------------------------------------------

    private fun print(cp: Int) {
        val width = CharWidth.of(cp)
        if (width == 0) {
            // Combining mark / ZWJ / variation selector: attach to the previous glyph.
            if (lastPrintedIndex in text.indices) {
                text[lastPrintedIndex] = text[lastPrintedIndex] + String(Character.toChars(cp))
            }
            lastPrintedCp = cp
            return
        }
        if (lastPrintedCp == 0x200D && lastPrintedIndex in text.indices) {
            // Emoji ZWJ sequence continues in the same cell.
            text[lastPrintedIndex] = text[lastPrintedIndex] + String(Character.toChars(cp))
            lastPrintedCp = cp
            repeatable = 0
            return
        }
        repeatable = cp
        if (pendingWrap) {
            wraps[cursorY] = RowEnd.WRAPPED
            cursorX = 0
            lineFeed()
            pendingWrap = false
        }
        if (width == 2 && cursorX == cols - 1) {
            // A wide glyph doesn't fit in the last column: wrap first.
            writeCell(cursorX, cursorY, " ")
            wraps[cursorY] = RowEnd.PADDED
            cursorX = 0
            lineFeed()
        }
        // Printed on again (a progress line, a redraw by cursor), the row ends as it did, unless it wraps anew.
        wraps[cursorY] = RowEnd.LINE
        val index = cursorY * cols + cursorX
        writeCell(cursorX, cursorY, String(Character.toChars(cp)))
        lastPrintedIndex = index
        lastPrintedCp = cp
        if (width == 2 && cursorX + 1 < cols) {
            writeCell(cursorX + 1, cursorY, "", continuation = true)
        }
        val next = cursorX + width
        if (next >= cols) {
            cursorX = cols - 1
            pendingWrap = true
        } else {
            cursorX = next
        }
    }

    private fun writeCell(x: Int, y: Int, value: String, continuation: Boolean = false) {
        val i = y * cols + x
        if (!continuation) {
            val old = text[i]
            // Overwriting the right half of a wide glyph orphans its left half.
            if (old.isEmpty() && x > 0) text[i - 1] = " "
            // Overwriting a wide glyph orphans its continuation cell.
            if (old.isNotEmpty() && CharWidth.of(old.codePointAtOrZero()) == 2 &&
                x + 1 < cols && text[i + 1].isEmpty()
            ) text[i + 1] = " "
        }
        text[i] = value
        fgs[i] = penFg
        bgs[i] = penBg
        attrs[i] = penAttrs
        linkIds[i] = penLink
    }

    private fun String.codePointAtOrZero(): Int = if (isEmpty()) 0 else codePointAt(0)

    private fun lineFeed() {
        pendingWrap = false
        if (cursorY == scrollBottom) scrollUp(1) else if (cursorY < rows - 1) cursorY++
    }

    private fun reverseIndex() {
        pendingWrap = false
        if (cursorY == scrollTop) scrollDown(1) else if (cursorY > 0) cursorY--
    }

    private fun scrollUp(n: Int) {
        val count = n.coerceIn(1, scrollBottom - scrollTop + 1)
        if (historyLimit > 0 && scrollTop == 0 && !alternateScreen) for (y in 0 until count) keepRow(y)
        for (y in scrollTop..scrollBottom - count) copyRow(y + count, y)
        for (y in scrollBottom - count + 1..scrollBottom) clearRow(y)
    }

    private fun scrollDown(n: Int) {
        val count = n.coerceIn(1, scrollBottom - scrollTop + 1)
        for (y in scrollBottom downTo scrollTop + count) copyRow(y - count, y)
        for (y in scrollTop until scrollTop + count) clearRow(y)
    }

    private fun keepRow(y: Int) {
        val from = y * cols
        val to = from + cols
        if (history.size == historyLimit) history.removeFirst()
        history.addLast(HistoryRow(text.copyOfRange(from, to), fgs.copyOfRange(from, to), bgs.copyOfRange(from, to),
            attrs.copyOfRange(from, to), linkIds.copyOfRange(from, to), wraps[y]))
    }

    private fun copyRow(from: Int, to: Int) {
        System.arraycopy(text, from * cols, text, to * cols, cols)
        System.arraycopy(fgs, from * cols, fgs, to * cols, cols)
        System.arraycopy(bgs, from * cols, bgs, to * cols, cols)
        System.arraycopy(attrs, from * cols, attrs, to * cols, cols)
        System.arraycopy(linkIds, from * cols, linkIds, to * cols, cols)
        wraps[to] = wraps[from]
    }

    private fun clearRow(y: Int) = clearRegion(y * cols, (y + 1) * cols)

    /** Clears [start, end) using the current background, as terminals do for erase ops. */
    private fun clearRegion(start: Int, end: Int) {
        // A row erased to its end no longer runs on.
        for (y in start / cols until (end + cols - 1) / cols) if ((y + 1) * cols <= end && y < rows) wraps[y] = RowEnd.LINE
        for (i in start until end) {
            text[i] = " "
            fgs[i] = Color.DEFAULT
            bgs[i] = penBg
            attrs[i] = 0
            linkIds[i] = 0
        }
    }

    // ---- CSI dispatch -----------------------------------------------------------------

    private fun dispatchCsi(final: Char) {
        val raw = params.toString()
        val p = parseParams(raw)
        fun arg(i: Int, default: Int) = p.getOrNull(i)?.firstOrNull()?.takeIf { it > 0 } ?: default

        if (privateMarker == '?') {
            if (final == 'h' || final == 'l') {
                val on = final == 'h'
                for (group in p) when (group.firstOrNull()) {
                    25 -> cursorVisible = on
                    47, 1047 -> alternate(on, false)
                    1049 -> alternate(on, true)
                    // Modes are exclusive: turning one on replaces another; turning off the current one stops tracking.
                    9, 1000, 1002, 1003 -> {
                        val mode = group.first()
                        if (on) mouseTracking = mode else if (mouseTracking == mode) mouseTracking = 0
                    }
                    1006 -> mouseSgr = on
                    1007 -> alternateScroll = on
                    9001 -> painted = true
                    else -> Unit
                }
            }
            return
        }
        if (privateMarker != null) return

        if (intermediate == ' ' && final == 'q') {
            cursorShape = CursorShape.fromDecscusr(arg(0, 0))
            return
        }
        if (intermediate != null) return

        when (final) {
            'H', 'f' -> moveTo(arg(1, 1) - 1, arg(0, 1) - 1)
            'A' -> moveTo(cursorX, cursorY - arg(0, 1))
            'B' -> moveTo(cursorX, cursorY + arg(0, 1))
            'C' -> moveTo(cursorX + arg(0, 1), cursorY)
            'D' -> moveTo(cursorX - arg(0, 1), cursorY)
            'E' -> moveTo(0, cursorY + arg(0, 1))
            'F' -> moveTo(0, cursorY - arg(0, 1))
            'G', '`' -> moveTo(arg(0, 1) - 1, cursorY)
            'd' -> moveTo(cursorX, arg(0, 1) - 1)
            'J' -> eraseDisplay(p.getOrNull(0)?.firstOrNull() ?: 0)
            'K' -> eraseLine(p.getOrNull(0)?.firstOrNull() ?: 0)
            'X' -> {
                val start = cursorY * cols + cursorX
                clearRegion(start, minOf(start + arg(0, 1), (cursorY + 1) * cols))
            }
            'm' -> sgr(p)
            'r' -> {
                val top = arg(0, 1) - 1
                val bottom = arg(1, rows) - 1
                if (top < bottom && bottom < rows) {
                    scrollTop = top; scrollBottom = bottom
                    moveTo(0, 0)
                }
            }
            'L', 'M' -> if (cursorY in scrollTop..scrollBottom) {
                val top = scrollTop
                scrollTop = cursorY
                if (final == 'L') scrollDown(arg(0, 1)) else scrollUp(arg(0, 1))
                scrollTop = top
            }
            '@', 'P' -> {
                val start = cursorY * cols + cursorX
                val count = arg(0, 1).coerceAtMost(cols - cursorX)
                val end = (cursorY + 1) * cols
                // A shift can split a glyph at either end of the moved span.
                fun clearSplitAt(boundary: Int) {
                    if (boundary == end || text[boundary].isNotEmpty()) return
                    val hasWideLead = boundary > end - cols && CharWidth.of(text[boundary - 1].codePointAtOrZero()) == 2
                    clearRegion(if (hasWideLead) boundary - 1 else boundary, boundary + 1)
                }
                clearSplitAt(start)
                clearSplitAt(if (final == '@') end - count else start + count)
                lastPrintedIndex = -1
                val src = if (final == '@') start else start + count
                val dest = if (final == '@') start + count else start
                for (cells in listOf(text, fgs, bgs, attrs, linkIds)) {
                    System.arraycopy(cells, src, cells, dest, end - start - count)
                }
                val blank = if (final == '@') start else end - count
                clearRegion(blank, blank + count)
            }
            // REP: Claude Code draws runs of a character (box borders, rules, coloured blanks) this way on
            // herdr-core, whose terminal passes the test for it that Claude makes at its start.
            'b' -> if (repeatable != 0) repeat(arg(0, 1).coerceAtMost(cols * rows)) { print(repeatable) }
            'S' -> scrollUp(arg(0, 1))
            'T' -> scrollDown(arg(0, 1))
            's' -> { savedX = cursorX; savedY = cursorY }
            'u' -> moveTo(savedX, savedY)
            else -> Unit
        }
    }

    private fun moveTo(x: Int, y: Int) {
        cursorX = x.coerceIn(0, cols - 1)
        cursorY = y.coerceIn(0, rows - 1)
        pendingWrap = false
        lastPrintedIndex = -1
        lastPrintedCp = 0
    }

    private fun eraseDisplay(mode: Int) {
        val here = cursorY * cols + cursorX
        when (mode) {
            0 -> clearRegion(here, cols * rows)
            1 -> clearRegion(0, here + 1)
            2, 3 -> clearRegion(0, cols * rows)
        }
    }

    private fun eraseLine(mode: Int) {
        val start = cursorY * cols
        when (mode) {
            0 -> clearRegion(start + cursorX, start + cols)
            1 -> clearRegion(start, start + cursorX + 1)
            2 -> clearRegion(start, start + cols)
        }
    }

    /** Parses `1;38:2::10:20:30;4:3` into groups of colon-separated sub-parameters. */
    private fun parseParams(raw: String): List<IntArray> {
        if (raw.isEmpty()) return emptyList()
        return raw.split(';').map { group ->
            group.split(':').map { it.toIntOrNull() ?: 0 }.toIntArray()
        }
    }

    private fun sgr(p: List<IntArray>) {
        if (p.isEmpty()) { resetPen(); return }
        var i = 0
        while (i < p.size) {
            val group = p[i]
            val code = group.firstOrNull() ?: 0
            when (code) {
                0 -> resetPen()
                1 -> penAttrs = penAttrs or Attr.BOLD
                2 -> penAttrs = penAttrs or Attr.DIM
                3 -> penAttrs = penAttrs or Attr.ITALIC
                4 -> {
                    val style = group.getOrNull(1) ?: 1
                    penAttrs = if (style == 0) penAttrs and Attr.UNDERLINE.inv()
                    else penAttrs or Attr.UNDERLINE
                }
                5, 6 -> penAttrs = penAttrs or Attr.BLINK
                7 -> penAttrs = penAttrs or Attr.INVERSE
                8 -> penAttrs = penAttrs or Attr.HIDDEN
                9 -> penAttrs = penAttrs or Attr.STRIKE
                21 -> penAttrs = penAttrs or Attr.UNDERLINE
                22 -> penAttrs = penAttrs and (Attr.BOLD or Attr.DIM).inv()
                23 -> penAttrs = penAttrs and Attr.ITALIC.inv()
                24 -> penAttrs = penAttrs and Attr.UNDERLINE.inv()
                25 -> penAttrs = penAttrs and Attr.BLINK.inv()
                27 -> penAttrs = penAttrs and Attr.INVERSE.inv()
                28 -> penAttrs = penAttrs and Attr.HIDDEN.inv()
                29 -> penAttrs = penAttrs and Attr.STRIKE.inv()
                in 30..37 -> penFg = Color.indexed(code - 30)
                39 -> penFg = Color.DEFAULT
                in 40..47 -> penBg = Color.indexed(code - 40)
                49 -> penBg = Color.DEFAULT
                in 90..97 -> penFg = Color.indexed(code - 90 + 8)
                in 100..107 -> penBg = Color.indexed(code - 100 + 8)
                38, 48, 58 -> {
                    val (color, consumed) = extendedColor(p, i)
                    if (code == 38) penFg = color else if (code == 48) penBg = color
                    i += consumed
                }
                else -> Unit
            }
            i++
        }
    }

    /** Returns the color and how many extra `;` groups were consumed. */
    private fun extendedColor(p: List<IntArray>, i: Int): Pair<Int, Int> {
        val group = p[i]
        if (group.size > 1) {
            // Colon form: 38:5:n or 38:2:[colorspace]:r:g:b
            return when (group[1]) {
                5 -> Color.indexed(group.getOrElse(2) { 0 }) to 0
                2 -> {
                    val rgb = if (group.size >= 6) group.copyOfRange(3, 6) else group.copyOfRange(2, minOf(5, group.size))
                    Color.rgb(rgb.getOrElse(0) { 0 }, rgb.getOrElse(1) { 0 }, rgb.getOrElse(2) { 0 }) to 0
                }
                else -> Color.DEFAULT to 0
            }
        }
        return when (p.getOrNull(i + 1)?.firstOrNull()) {
            5 -> Color.indexed(p.getOrNull(i + 2)?.firstOrNull() ?: 0) to 2
            2 -> Color.rgb(
                p.getOrNull(i + 2)?.firstOrNull() ?: 0,
                p.getOrNull(i + 3)?.firstOrNull() ?: 0,
                p.getOrNull(i + 4)?.firstOrNull() ?: 0,
            ) to 4
            else -> Color.DEFAULT to 0
        }
    }

    private fun resetPen() {
        penFg = Color.DEFAULT
        penBg = Color.DEFAULT
        penAttrs = 0
    }

    private enum class State { GROUND, ESCAPE, CSI, OSC, OSC_ESC, STRING, STRING_ESC, CHARSET, APC, APC_ESC }

    private companion object {
        /** One APC command's characters; kitty clients send images in 4 KiB chunks. */
        const val MAX_APC = 16 * 1024 * 1024
        const val MAX_REPLIES = 64
    }
}

enum class CursorShape {
    BLOCK, UNDERLINE, BAR;

    companion object {
        fun fromDecscusr(n: Int) = when (n) {
            3, 4 -> UNDERLINE
            5, 6 -> BAR
            else -> BLOCK
        }
    }
}

object Attr {
    const val BOLD = 1
    const val DIM = 2
    const val ITALIC = 4
    const val UNDERLINE = 8
    const val BLINK = 16
    const val INVERSE = 32
    const val HIDDEN = 64
    const val STRIKE = 128
}

/**
 * Packed color: 0 = terminal default, 0x01_0000nn = palette index, 0x02_rrggbb = truecolor.
 */
object Color {
    const val DEFAULT = 0
    private const val INDEXED = 0x01000000
    private const val RGB = 0x02000000
    private const val TAG_MASK = 0x7F000000.toInt()

    fun indexed(i: Int) = INDEXED or (i and 0xFF)
    fun rgb(r: Int, g: Int, b: Int) =
        RGB or ((r and 0xFF) shl 16) or ((g and 0xFF) shl 8) or (b and 0xFF)

    fun isDefault(c: Int) = c == DEFAULT
    fun isIndexed(c: Int) = c and TAG_MASK == INDEXED
    fun isRgb(c: Int) = c and TAG_MASK == RGB
    fun index(c: Int) = c and 0xFF
    fun rgbValue(c: Int) = c and 0xFFFFFF
}

/** How a row of the screen ends ([TerminalEmulator.wrapAt]). */
object RowEnd {
    /** The line ended there, or that can't be told. */
    const val LINE: Byte = 0
    /** The text ran on to the next row by itself. */
    const val WRAPPED: Byte = 1
    /** The same, for a wide glyph that didn't fit: the row's last column is blank, and no part of the text. */
    const val PADDED: Byte = 2
}
