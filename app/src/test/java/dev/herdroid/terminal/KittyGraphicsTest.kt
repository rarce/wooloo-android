package dev.herdroid.terminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.zip.CRC32
import java.util.zip.Deflater

class KittyGraphicsTest {
    /** A minimal valid PNG header (signature + IHDR); the renderer decodes, the emulator doesn't. */
    private fun png(width: Int, height: Int): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10))
        val ihdr = ByteArrayOutputStream().apply {
            write("IHDR".toByteArray())
            for (v in intArrayOf(width, height)) for (s in intArrayOf(24, 16, 8, 0)) write(v ushr s and 0xFF)
            write(byteArrayOf(8, 6, 0, 0, 0))
        }.toByteArray()
        for (s in intArrayOf(24, 16, 8, 0)) out.write((ihdr.size - 4) ushr s and 0xFF)
        out.write(ihdr)
        val crc = CRC32().apply { update(ihdr) }.value.toInt()
        for (s in intArrayOf(24, 16, 8, 0)) out.write(crc ushr s and 0xFF)
        return out.toByteArray()
    }

    private val rowColumn = listOf("\u0305", "\u030D", "\u030E", "\u0310")

    private fun placeholders(cols: Int, rows: Int, fg: String = "38;5;42"): String = buildString {
        for (row in 0 until rows) {
            append("\u001b[48;5;236;${fg}m")
            for (col in 0 until cols) append("\udbfb\udeee").append(rowColumn[row]).append(rowColumn[col])
            append("\u001b[0m\r\n")
        }
    }

    @Test fun claudeCodeImageShowsAtItsPlaceholdersWithoutGlyphText() {
        val emu = TerminalEmulator(20, 5)
        emu.feed("hi\r\n")
        val data = Base64.getEncoder().encodeToString(png(32, 32))
        emu.feed("\u001b_Ga=T,U=1,q=2,f=100,i=42,c=4,r=2;$data\u001b\\")
        emu.feed(placeholders(4, 2))
        emu.feed("after")

        assertEquals("hi", emu.rowText(0))
        assertEquals("", emu.rowText(1))
        assertEquals("", emu.rowText(2))
        assertEquals("after", emu.rowText(3))
        assertTrue(emu.takeReplies().isEmpty()) // q=2

        val first = emu.imageRuns(1).single()
        assertEquals(listOf(0, 4, 0, 0, 4, 2), listOf(first.x, first.cells, first.col, first.row, first.cols, first.rows))
        assertEquals(42, first.image.id)
        assertEquals(32 to 32, first.image.width to first.image.height)
        val second = emu.imageRuns(2).single()
        assertEquals(listOf(0, 4, 0, 1), listOf(second.x, second.cells, second.col, second.row))
        assertTrue(emu.imageRuns(0).isEmpty())
    }

    @Test fun placeholdersWithoutDiacriticsContinueTheRunToTheirLeft() {
        val emu = TerminalEmulator(10, 2)
        emu.feed("\u001b_Ga=T,U=1,q=2,f=100,i=7,c=3,r=1;${Base64.getEncoder().encodeToString(png(30, 10))}\u001b\\")
        // Truecolor id (0,0,7); only the first cell names its row and column.
        emu.feed("\u001b[38;2;0;0;7m\udbfb\udeee\u0305\u0305\udbfb\udeee\udbfb\udeee")
        val run = emu.imageRuns(0).single()
        assertEquals(listOf(0, 3, 0, 0), listOf(run.x, run.cells, run.col, run.row))
    }

    @Test fun unknownImagesAndPlacementsDrawNothing() {
        val emu = TerminalEmulator(10, 2)
        emu.feed("\u001b_Gi=9,f=100,q=2;${Base64.getEncoder().encodeToString(png(8, 8))}\u001b\\") // stored, no placement
        emu.feed(placeholders(2, 1, fg = "38;5;9"))
        emu.feed(placeholders(2, 1, fg = "38;5;10"))
        assertTrue(emu.imageRuns(0).isEmpty())
        assertTrue(emu.imageRuns(1).isEmpty())
    }

    @Test fun chunkedTransmissionIsAssembled() {
        val emu = TerminalEmulator(10, 2)
        val data = Base64.getEncoder().encodeToString(png(16, 8))
        val chunks = data.chunked(12)
        emu.feed("\u001b_Ga=T,U=1,f=100,i=3,c=2,r=1,m=1;${chunks.first()}\u001b\\")
        for (chunk in chunks.drop(1).dropLast(1)) emu.feed("\u001b_Gm=1;$chunk\u001b\\")
        emu.feed("\u001b_Gm=0;${chunks.last()}\u001b\\")
        assertEquals(listOf("\u001b_Gi=3;OK\u001b\\"), emu.takeReplies().map { it.decodeToString() })
        assertEquals(16, emu.graphics.image(3)?.width)
        assertEquals(2 to 1, emu.graphics.placement(3))
    }

    @Test fun supportQueryIsAnsweredWithoutStoringTheImage() {
        val emu = TerminalEmulator(10, 2)
        emu.feed("\u001b_Gi=31,s=1,v=1,a=q,t=d,f=24;AAAA\u001b\\\u001b[c")
        assertEquals(listOf("\u001b_Gi=31;OK\u001b\\"), emu.takeReplies().map { it.decodeToString() })
        assertNull(emu.graphics.image(31))
        assertTrue(emu.takeReplies().isEmpty())
        // Other media would read the viewer's files: refused.
        emu.feed("\u001b_Gi=32,a=q,t=f,f=100;L2V0Yy9wYXNzd2Q=\u001b\\")
        assertEquals("\u001b_Gi=32;EINVAL:only direct transmission is supported\u001b\\", emu.takeReplies().single().decodeToString())
        // A PNG that isn't one.
        emu.feed("\u001b_Gi=33,a=q,f=100;${Base64.getEncoder().encodeToString("GIF89a....".toByteArray())}\u001b\\")
        assertTrue(emu.takeReplies().single().decodeToString().contains("EBADPNG"))
    }

    @Test fun rawPixelsWithZlibAreStoredWithTheirSize() {
        val pixels = ByteArray(2 * 2 * 4) { 0x7F }
        val deflater = Deflater().apply { setInput(pixels); finish() }
        val buffer = ByteArray(256)
        val compressed = buffer.copyOf(deflater.deflate(buffer))
        val emu = TerminalEmulator(10, 2)
        emu.feed("\u001b_Ga=t,f=32,s=2,v=2,o=z,i=5;${Base64.getEncoder().encodeToString(compressed)}\u001b\\")
        val image = emu.graphics.image(5)!!
        assertEquals(KittyImage.Format.RGBA, image.format)
        assertEquals(16, image.data.size)
        // Wrong amount of pixel data is an error.
        emu.feed("\u001b_Ga=t,f=24,s=2,v=2,i=6;AAAA\u001b\\")
        assertTrue(emu.takeReplies().last().decodeToString().contains("ENODATA"))
        assertNull(emu.graphics.image(6))
    }

    @Test fun deleteAndResetDropImages() {
        val emu = TerminalEmulator(10, 2)
        val data = Base64.getEncoder().encodeToString(png(8, 8))
        emu.feed("\u001b_Ga=T,U=1,q=2,f=100,i=1;$data\u001b\\\u001b_Ga=T,U=1,q=2,f=100,i=2;$data\u001b\\")
        emu.feed("\u001b_Ga=d,d=I,i=1\u001b\\")
        assertNull(emu.graphics.image(1))
        assertNotNull(emu.graphics.image(2))
        emu.feed("\u001bc")
        assertNull(emu.graphics.image(2))
    }

    @Test fun otherApcAndUnterminatedCommandsDoNotLeakIntoText() {
        val emu = TerminalEmulator(20, 1)
        emu.feed("a\u001b_Xsomething\u001b\\b\u001b_Gi=1,a=q;AAAA\u001b[31mc")
        assertEquals("abc", emu.rowText(0))
        assertTrue(emu.takeReplies().isEmpty())
    }

    @Test fun sliceFitsTheImageIntoThePlacementKeepingItsAspect() {
        val image = KittyImage(1, KittyImage.Format.PNG, ByteArray(0), 100, 50)
        // 4x4 cells of 10x10: the image is 40x20 centred vertically (10px above and below).
        fun slice(row: Int) = KittyGraphics.slice(ImageRun(image, 0, 4, 0, row, 4, 4), 10f, 10f)
        assertNull(slice(0))
        val top = slice(1)!!
        assertEquals(listOf(0f, 0f, 100f, 25f), listOf(top.srcLeft, top.srcTop, top.srcRight, top.srcBottom))
        assertEquals(listOf(0f, 0f, 40f, 10f), listOf(top.dstLeft, top.dstTop, top.dstRight, top.dstBottom))
        val bottom = slice(2)!!
        assertEquals(25f, bottom.srcTop)
        assertEquals(50f, bottom.srcBottom)
        assertNull(slice(3))
        // A run that starts mid-image takes the matching columns.
        val right = KittyGraphics.slice(ImageRun(image, 5, 2, 2, 1, 4, 4), 10f, 10f)!!
        assertEquals(listOf(50f, 100f), listOf(right.srcLeft, right.srcRight))
    }

    @Test fun diacriticTableMatchesKitty() {
        assertEquals(0, KittyGraphics.diacriticIndex(0x0305))
        assertEquals(3, KittyGraphics.diacriticIndex(0x0310))
        assertEquals(296, KittyGraphics.diacriticIndex(0x1D244))
        assertEquals(-1, KittyGraphics.diacriticIndex('a'.code))
    }
}
