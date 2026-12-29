package dev.herdroid.terminal

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Decoded bitmaps for [KittyImage]s, made on a background thread so a screenshot never stalls
 * a frame. [get] returns null until the bitmap is ready, then [onReady] asks for a redraw.
 * Large images are downsampled to [MAX_SIDE]; callers scale source rectangles by
 * `bitmap.width / image.width`.
 */
internal class KittyBitmaps(private val onReady: () -> Unit) {
    private val lock = Any()
    /** Most recently drawn last, so the eldest is evicted first. */
    private val cache = object : LinkedHashMap<KittyImage, Bitmap>(16, 0.75f, true) {}
    private val pending = HashSet<KittyImage>()
    private val failed = HashSet<KittyImage>()
    private var cachedBytes = 0L
    private var executor: ExecutorService? = null

    fun get(image: KittyImage): Bitmap? {
        synchronized(lock) {
            cache[image]?.let { return it }
            if (image in failed || !pending.add(image)) return null
            val worker = executor ?: Executors.newSingleThreadExecutor { r ->
                Thread(r, "kitty-images").apply { isDaemon = true; priority = Thread.NORM_PRIORITY - 1 }
            }.also { executor = it }
            worker.execute { decodeInto(image) }
        }
        return null
    }

    private fun decodeInto(image: KittyImage) {
        val bitmap = runCatching { decode(image) }.getOrNull()
        synchronized(lock) {
            if (!pending.remove(image)) return // Released meanwhile.
            if (bitmap == null) { failed.add(image); return }
            cache[image] = bitmap
            cachedBytes += bitmap.byteCount
            val it = cache.entries.iterator()
            while (cachedBytes > MAX_CACHED && cache.size > 1) {
                val eldest = it.next()
                if (eldest.key === image) break
                cachedBytes -= eldest.value.byteCount
                it.remove()
            }
        }
        onReady()
    }

    /** Drops bitmaps of images the terminal no longer has. */
    fun retainOnly(alive: (KittyImage) -> Boolean) = synchronized(lock) {
        val it = cache.entries.iterator()
        while (it.hasNext()) {
            val entry = it.next()
            if (!alive(entry.key)) { cachedBytes -= entry.value.byteCount; it.remove() }
        }
        failed.retainAll(alive)
    }

    fun release() = synchronized(lock) {
        cache.clear(); pending.clear(); failed.clear(); cachedBytes = 0
        executor?.shutdownNow(); executor = null
    }

    companion object {
        private const val MAX_SIDE = 2048
        private const val MAX_CACHED = 64L * 1024 * 1024

        /** [image] as a bitmap, with mipmaps so a screenshot shrunk to a few cells stays readable. Slow: off the UI thread. */
        fun decode(image: KittyImage): Bitmap? = pixels(image)?.apply { setHasMipMap(true) }

        private fun pixels(image: KittyImage): Bitmap? = when (image.format) {
            KittyImage.Format.PNG -> {
                var sample = 1
                while (image.width / sample > MAX_SIDE || image.height / sample > MAX_SIDE) sample *= 2
                val options = BitmapFactory.Options().apply { inSampleSize = sample }
                BitmapFactory.decodeByteArray(image.data, 0, image.data.size, options)
            }
            KittyImage.Format.RGB, KittyImage.Format.RGBA -> {
                val bpp = if (image.format == KittyImage.Format.RGB) 3 else 4
                val pixels = IntArray(image.width * image.height)
                for (i in pixels.indices) {
                    val o = i * bpp
                    val r = image.data[o].toInt() and 0xFF
                    val g = image.data[o + 1].toInt() and 0xFF
                    val b = image.data[o + 2].toInt() and 0xFF
                    val a = if (bpp == 4) image.data[o + 3].toInt() and 0xFF else 0xFF
                    pixels[i] = (a shl 24) or (r shl 16) or (g shl 8) or b
                }
                Bitmap.createBitmap(pixels, image.width, image.height, Bitmap.Config.ARGB_8888)
            }
        }
    }
}
