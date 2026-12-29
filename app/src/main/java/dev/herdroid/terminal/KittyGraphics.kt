package dev.herdroid.terminal

import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.zip.DataFormatException
import java.util.zip.Inflater

/**
 * An image a program sent with the kitty graphics protocol. [data] is a PNG file
 * ([Format.PNG]) or packed pixels ([Format.RGB], [Format.RGBA]), never decoded here: the
 * renderer turns it into a bitmap off the UI thread. Immutable, so it may leave the lock.
 */
class KittyImage(
    val id: Int,
    val format: Format,
    val data: ByteArray,
    val width: Int,
    val height: Int,
) {
    enum class Format { PNG, RGB, RGBA }
}

/**
 * One run of kitty Unicode placeholder cells on a screen row: [cells] cells from column [x]
 * show the image cells ([col], [row]) onward of a virtual placement [cols]×[rows] cells big
 * (0 means "as many as the image needs at its own size").
 */
data class ImageRun(
    val image: KittyImage,
    val x: Int,
    val cells: Int,
    val col: Int,
    val row: Int,
    val cols: Int,
    val rows: Int,
)

/** A terminal's images and the (cols, rows) of their virtual placements, by image id. */
class KittySnapshot(val images: List<KittyImage>, val placements: Map<Int, Pair<Int, Int>>) {
    val bytes: Long get() = images.sumOf { it.data.size.toLong() }
}

/**
 * The images of panes that were left, by pane, to show them again on return: herdr-core paints a terminal without
 * them. In memory only; the panes left longest ago go first past [maxBytes]. Images that arrive while the pane isn't
 * open are not here.
 */
class KeptImages(private val maxBytes: Long = 32L * 1024 * 1024) {
    private val panes = LinkedHashMap<String, KittySnapshot>()

    @Synchronized fun take(paneId: String): KittySnapshot? = panes.remove(paneId)

    @Synchronized fun keep(paneId: String, images: KittySnapshot) {
        panes.remove(paneId)
        val kept = trim(images) ?: return
        panes[paneId] = kept
        val eldest = panes.values.iterator()
        var total = panes.values.sumOf { it.bytes }
        while (total > maxBytes) { total -= eldest.next().bytes; eldest.remove() }
    }

    /** The newest images of [snapshot] that fit in [maxBytes], oldest first, or null if none fit. */
    private fun trim(snapshot: KittySnapshot): KittySnapshot? {
        if (snapshot.images.isEmpty()) return null
        if (snapshot.bytes <= maxBytes) return snapshot
        val kept = ArrayList<KittyImage>()
        var bytes = 0L
        for (image in snapshot.images.asReversed()) {
            val size = image.data.size.toLong()
            if (bytes + size > maxBytes) continue
            kept.add(image)
            bytes += size
        }
        if (kept.isEmpty()) return null
        kept.reverse()
        val ids = kept.mapTo(HashSet()) { it.id }
        return KittySnapshot(kept, snapshot.placements.filterKeys { it in ids })
    }
}

/** Where to draw part of an image: [src] in image pixels, [dst] relative to the run's first cell. */
class ImageSlice(
    val srcLeft: Float, val srcTop: Float, val srcRight: Float, val srcBottom: Float,
    val dstLeft: Float, val dstTop: Float, val dstRight: Float, val dstBottom: Float,
)

/**
 * The kitty graphics protocol as herdr-core terminals need it: Claude Code shows images (for
 * example browser screenshots) as a virtual placement (`a=T,U=1`) plus cells of U+10EEEE whose
 * foreground colour is the image id and whose diacritics give the image row and column. Those
 * cells live in the grid like any text, so they scroll and clear with it; this class keeps the
 * images and the virtual placements' sizes and answers the support query that herdr-core
 * forwards to the viewer.
 *
 * Only direct transmission (`t=d`) is accepted: the file, temp-file and shared-memory media
 * would read the viewer's own files. Classic placements (an image at the cursor without
 * placeholders) are stored but not drawn.
 */
class KittyGraphics {
    private val images = LinkedHashMap<Int, KittyImage>()
    /** Image id to the virtual placement's (cols, rows); the latest placement wins. */
    private val placements = HashMap<Int, Pair<Int, Int>>()
    private var storedBytes = 0L

    /** A chunked transmission (`m=1`) in progress: its first command's keys and the payload so far. */
    private var pendingKeys: Map<Char, String>? = null
    private val pendingPayload = ByteArrayOutputStream()

    /** Bumped when images or placements change, so renderers can drop stale bitmaps. */
    var generation = 0L; private set

    val hasImages: Boolean get() = images.isNotEmpty()

    fun image(id: Int): KittyImage? = images[id]
    fun placement(id: Int): Pair<Int, Int>? = placements[id]

    /**
     * The screen was reset, by the program or because a stream starts to paint it anew. Only an unfinished
     * transmission goes: the images stay, unseen without cells that show them, because herdr-core's paint of a
     * terminal brings those cells back but not their images (herdr-core#234). [MAX_STORED] bounds them.
     */
    fun screenReset() { pendingKeys = null; pendingPayload.reset() }

    /** The images and virtual placements as they are now, oldest first, to [restore] in another terminal. */
    fun snapshot(): KittySnapshot = KittySnapshot(images.values.toList(), HashMap(placements))

    /** Takes [from]'s images, for a terminal that has none yet. */
    fun restore(from: KittySnapshot) {
        from.images.forEach(::store)
        for ((id, size) in from.placements) if (id in images) placements[id] = size
        generation++
    }

    /**
     * Handles one APC `G` command (without the leading `G` and the ST). Returns the reply to
     * send back to the program, or null.
     */
    fun command(body: String): ByteArray? {
        val semicolon = body.indexOf(';')
        val keys = parseKeys(if (semicolon < 0) body else body.substring(0, semicolon))
        val payload = if (semicolon < 0) "" else body.substring(semicolon + 1)

        // While a chunked transmission is open, every command continues it (only m and q count).
        val first = pendingKeys
        if (first != null) {
            if (!appendPayload(payload)) {
                pendingKeys = null; pendingPayload.reset()
                return reply(first, "EFBIG:image too large")
            }
            if (keys['m'] == "1") return null
            pendingKeys = null
            val data = pendingPayload.toByteArray().also { pendingPayload.reset() }
            return finish(first, data)
        }

        return when (val action = keys['a'] ?: "t") {
            "t", "T", "q" -> {
                if (keys['m'] == "1" && action != "q") {
                    pendingPayload.reset()
                    if (!appendPayload(payload)) return reply(keys, "EFBIG:image too large")
                    pendingKeys = keys
                    return null
                }
                pendingPayload.reset()
                if (!appendPayload(payload)) return reply(keys, "EFBIG:image too large")
                val data = pendingPayload.toByteArray().also { pendingPayload.reset() }
                finish(keys, data)
            }
            "p" -> {
                val id = keys.int('i')
                when {
                    id == 0 -> null
                    images[id] == null -> reply(keys, "ENOENT:no such image")
                    else -> {
                        if (keys['U'] == "1") place(id, keys)
                        reply(keys, null)
                    }
                }
            }
            "d" -> { delete(keys); null }
            else -> null
        }
    }

    /** Appends base64 text; false once the encoded payload passes [MAX_ENCODED]. */
    private fun appendPayload(base64: String): Boolean {
        if (pendingPayload.size() + base64.length > MAX_ENCODED) return false
        for (c in base64) if (!c.isWhitespace()) pendingPayload.write(c.code)
        return true
    }

    private fun finish(keys: Map<Char, String>, base64: ByteArray): ByteArray? {
        val action = keys['a'] ?: "t"
        val image = try {
            decode(keys, base64)
        } catch (e: GraphicsError) {
            return reply(keys, e.message)
        }
        if (action == "q") return reply(keys, null)
        val id = image.id
        if (id == 0) return null // No id to show it by (and kitty doesn't answer either).
        store(image)
        if (action == "T" && keys['U'] == "1") place(id, keys)
        return reply(keys, null)
    }

    private fun decode(keys: Map<Char, String>, base64: ByteArray): KittyImage {
        val medium = keys['t'] ?: "d"
        if (medium != "d") throw GraphicsError("EINVAL:only direct transmission is supported")
        var data = try {
            Base64.getDecoder().decode(base64)
        } catch (_: IllegalArgumentException) {
            throw GraphicsError("EINVAL:bad base64")
        }
        if (keys['o'] == "z") data = inflate(data)
        val format = when (keys.int('f').takeIf { it != 0 } ?: 32) {
            100 -> KittyImage.Format.PNG
            24 -> KittyImage.Format.RGB
            32 -> KittyImage.Format.RGBA
            else -> throw GraphicsError("EINVAL:unsupported format")
        }
        val (width, height) = if (format == KittyImage.Format.PNG) {
            pngSize(data) ?: throw GraphicsError("EBADPNG:not a PNG image")
        } else {
            val w = keys.int('s'); val h = keys.int('v')
            val bpp = if (format == KittyImage.Format.RGB) 3 else 4
            if (w <= 0 || h <= 0) throw GraphicsError("EINVAL:missing image size")
            if (w.toLong() * h * bpp != data.size.toLong()) throw GraphicsError("ENODATA:wrong amount of pixel data")
            w to h
        }
        if (width > MAX_SIDE || height > MAX_SIDE) throw GraphicsError("EINVAL:image too large")
        return KittyImage(keys.int('i'), format, data, width, height)
    }

    private fun inflate(data: ByteArray): ByteArray {
        val inflater = Inflater()
        try {
            inflater.setInput(data)
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(64 * 1024)
            while (!inflater.finished()) {
                val n = inflater.inflate(buffer)
                if (n == 0 && (inflater.needsInput() || inflater.needsDictionary())) break
                out.write(buffer, 0, n)
                if (out.size() > MAX_DECODED) throw GraphicsError("EFBIG:image too large")
            }
            return out.toByteArray()
        } catch (_: DataFormatException) {
            throw GraphicsError("EINVAL:bad zlib data")
        } finally {
            inflater.end()
        }
    }

    private fun store(image: KittyImage) {
        images.remove(image.id)?.let { storedBytes -= it.data.size }
        images[image.id] = image
        storedBytes += image.data.size
        // Oldest first: evict until within the quota, keeping the new one.
        val it = images.values.iterator()
        while (storedBytes > MAX_STORED && images.size > 1) {
            val old = it.next()
            if (old === image) continue
            storedBytes -= old.data.size
            placements.remove(old.id)
            it.remove()
        }
        generation++
    }

    private fun place(id: Int, keys: Map<Char, String>) {
        placements[id] = keys.int('c').coerceIn(0, MAX_CELLS) to keys.int('r').coerceIn(0, MAX_CELLS)
        generation++
    }

    private fun delete(keys: Map<Char, String>) {
        when (keys['d'] ?: "a") {
            "a", "A" -> {
                placements.clear()
                if (keys['d'] == "A") { images.clear(); storedBytes = 0 }
            }
            "i", "I" -> {
                val id = keys.int('i')
                placements.remove(id)
                if (keys['d'] == "I") images.remove(id)?.let { storedBytes -= it.data.size }
            }
            else -> return
        }
        generation++
    }

    /** kitty answers only commands that name an image id, and q=1/q=2 silence OK/errors. */
    private fun reply(keys: Map<Char, String>, error: String?): ByteArray? {
        val id = keys.int('i')
        if (id == 0) return null
        val quiet = keys.int('q')
        if (error == null && quiet >= 1 || error != null && quiet >= 2) return null
        val placement = keys.int('p').takeIf { it != 0 }?.let { ",p=$it" } ?: ""
        return "\u001b_Gi=$id$placement;${error ?: "OK"}\u001b\\".toByteArray()
    }

    private class GraphicsError(message: String) : Exception(message)

    companion object {
        const val PLACEHOLDER = 0x10EEEE

        /** Payloads past this many base64 characters are refused (about 24 MiB of image). */
        private const val MAX_ENCODED = 32 * 1024 * 1024
        private const val MAX_DECODED = 32 * 1024 * 1024
        /** Total image bytes kept per terminal; the oldest images go first. */
        private const val MAX_STORED = 64L * 1024 * 1024
        private const val MAX_SIDE = 10_000
        private const val MAX_CELLS = 1_000

        private fun parseKeys(text: String): Map<Char, String> {
            val keys = HashMap<Char, String>()
            for (pair in text.split(',')) {
                val eq = pair.indexOf('=')
                if (eq == 1) keys[pair[0]] = pair.substring(2)
            }
            return keys
        }

        private fun Map<Char, String>.int(key: Char): Int =
            this[key]?.toLongOrNull()?.takeIf { it in 0..0xFFFFFFFFL }?.toInt() ?: 0

        /** Width and height from a PNG's IHDR chunk, or null if [data] isn't a PNG. */
        fun pngSize(data: ByteArray): Pair<Int, Int>? {
            if (data.size < 24) return null
            val signature = byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10)
            for (i in signature.indices) if (data[i] != signature[i]) return null
            if (String(data, 12, 4, Charsets.ISO_8859_1) != "IHDR") return null
            fun int(at: Int) = (data[at].toInt() and 0xFF shl 24) or (data[at + 1].toInt() and 0xFF shl 16) or
                (data[at + 2].toInt() and 0xFF shl 8) or (data[at + 3].toInt() and 0xFF)
            val w = int(16); val h = int(20)
            return if (w > 0 && h > 0) w to h else null
        }

        /** The row/column index a placeholder diacritic stands for, or -1. */
        fun diacriticIndex(cp: Int): Int = DIACRITICS.binarySearch(cp).let { if (it < 0) -1 else it }

        fun isPlaceholder(cell: String): Boolean =
            cell.length >= 2 && cell.codePointAt(0) == PLACEHOLDER

        /**
         * Slices the image of a run into the part its cells show, as Ghostty and kitty do: the
         * image is fit into the placement's cells, keeping its aspect ratio, and centred.
         */
        fun slice(run: ImageRun, cellWidth: Float, cellHeight: Float): ImageSlice? {
            val image = run.image
            if (cellWidth <= 0f || cellHeight <= 0f) return null
            val cols = if (run.cols > 0) run.cols else kotlin.math.ceil(image.width / cellWidth).toInt()
            val rows = if (run.rows > 0) run.rows else kotlin.math.ceil(image.height / cellHeight).toInt()
            val boxW = cols * cellWidth
            val boxH = rows * cellHeight
            val scale = minOf(boxW / image.width, boxH / image.height)
            val imageW = image.width * scale
            val imageH = image.height * scale
            val imageLeft = (boxW - imageW) / 2f
            val imageTop = (boxH - imageH) / 2f
            // The run's cells inside the placement box.
            val runLeft = run.col * cellWidth
            val runTop = run.row * cellHeight
            val runRight = runLeft + run.cells * cellWidth
            val runBottom = runTop + cellHeight
            val left = maxOf(runLeft, imageLeft)
            val top = maxOf(runTop, imageTop)
            val right = minOf(runRight, imageLeft + imageW)
            val bottom = minOf(runBottom, imageTop + imageH)
            if (right - left < 0.01f || bottom - top < 0.01f) return null
            return ImageSlice(
                (left - imageLeft) / scale, (top - imageTop) / scale,
                (right - imageLeft) / scale, (bottom - imageTop) / scale,
                left - runLeft, top - runTop, right - runLeft, bottom - runTop,
            )
        }

        /** kitty's `rowcolumn-diacritics.txt`: the n-th entry stands for row or column n. */
        private val DIACRITICS = intArrayOf(
            0x0305, 0x030D, 0x030E, 0x0310, 0x0312, 0x033D, 0x033E, 0x033F, 0x0346, 0x034A, 0x034B, 0x034C,
            0x0350, 0x0351, 0x0352, 0x0357, 0x035B, 0x0363, 0x0364, 0x0365, 0x0366, 0x0367, 0x0368, 0x0369,
            0x036A, 0x036B, 0x036C, 0x036D, 0x036E, 0x036F, 0x0483, 0x0484, 0x0485, 0x0486, 0x0487, 0x0592,
            0x0593, 0x0594, 0x0595, 0x0597, 0x0598, 0x0599, 0x059C, 0x059D, 0x059E, 0x059F, 0x05A0, 0x05A1,
            0x05A8, 0x05A9, 0x05AB, 0x05AC, 0x05AF, 0x05C4, 0x0610, 0x0611, 0x0612, 0x0613, 0x0614, 0x0615,
            0x0616, 0x0617, 0x0657, 0x0658, 0x0659, 0x065A, 0x065B, 0x065D, 0x065E, 0x06D6, 0x06D7, 0x06D8,
            0x06D9, 0x06DA, 0x06DB, 0x06DC, 0x06DF, 0x06E0, 0x06E1, 0x06E2, 0x06E4, 0x06E7, 0x06E8, 0x06EB,
            0x06EC, 0x0730, 0x0732, 0x0733, 0x0735, 0x0736, 0x073A, 0x073D, 0x073F, 0x0740, 0x0741, 0x0743,
            0x0745, 0x0747, 0x0749, 0x074A, 0x07EB, 0x07EC, 0x07ED, 0x07EE, 0x07EF, 0x07F0, 0x07F1, 0x07F3,
            0x0816, 0x0817, 0x0818, 0x0819, 0x081B, 0x081C, 0x081D, 0x081E, 0x081F, 0x0820, 0x0821, 0x0822,
            0x0823, 0x0825, 0x0826, 0x0827, 0x0829, 0x082A, 0x082B, 0x082C, 0x082D, 0x0951, 0x0953, 0x0954,
            0x0F82, 0x0F83, 0x0F86, 0x0F87, 0x135D, 0x135E, 0x135F, 0x17DD, 0x193A, 0x1A17, 0x1A75, 0x1A76,
            0x1A77, 0x1A78, 0x1A79, 0x1A7A, 0x1A7B, 0x1A7C, 0x1B6B, 0x1B6D, 0x1B6E, 0x1B6F, 0x1B70, 0x1B71,
            0x1B72, 0x1B73, 0x1CD0, 0x1CD1, 0x1CD2, 0x1CDA, 0x1CDB, 0x1CE0, 0x1DC0, 0x1DC1, 0x1DC3, 0x1DC4,
            0x1DC5, 0x1DC6, 0x1DC7, 0x1DC8, 0x1DC9, 0x1DCB, 0x1DCC, 0x1DD1, 0x1DD2, 0x1DD3, 0x1DD4, 0x1DD5,
            0x1DD6, 0x1DD7, 0x1DD8, 0x1DD9, 0x1DDA, 0x1DDB, 0x1DDC, 0x1DDD, 0x1DDE, 0x1DDF, 0x1DE0, 0x1DE1,
            0x1DE2, 0x1DE3, 0x1DE4, 0x1DE5, 0x1DE6, 0x1DFE, 0x20D0, 0x20D1, 0x20D4, 0x20D5, 0x20D6, 0x20D7,
            0x20DB, 0x20DC, 0x20E1, 0x20E7, 0x20E9, 0x20F0, 0x2CEF, 0x2CF0, 0x2CF1, 0x2DE0, 0x2DE1, 0x2DE2,
            0x2DE3, 0x2DE4, 0x2DE5, 0x2DE6, 0x2DE7, 0x2DE8, 0x2DE9, 0x2DEA, 0x2DEB, 0x2DEC, 0x2DED, 0x2DEE,
            0x2DEF, 0x2DF0, 0x2DF1, 0x2DF2, 0x2DF3, 0x2DF4, 0x2DF5, 0x2DF6, 0x2DF7, 0x2DF8, 0x2DF9, 0x2DFA,
            0x2DFB, 0x2DFC, 0x2DFD, 0x2DFE, 0x2DFF, 0xA66F, 0xA67C, 0xA67D, 0xA6F0, 0xA6F1, 0xA8E0, 0xA8E1,
            0xA8E2, 0xA8E3, 0xA8E4, 0xA8E5, 0xA8E6, 0xA8E7, 0xA8E8, 0xA8E9, 0xA8EA, 0xA8EB, 0xA8EC, 0xA8ED,
            0xA8EE, 0xA8EF, 0xA8F0, 0xA8F1, 0xAAB0, 0xAAB2, 0xAAB3, 0xAAB7, 0xAAB8, 0xAABE, 0xAABF, 0xAAC1,
            0xFE20, 0xFE21, 0xFE22, 0xFE23, 0xFE24, 0xFE25, 0xFE26, 0x10A0F, 0x10A38, 0x1D185, 0x1D186,
            0x1D187, 0x1D188, 0x1D189, 0x1D1AA, 0x1D1AB, 0x1D1AC, 0x1D1AD, 0x1D242, 0x1D243, 0x1D244,
        )
    }
}
