package dev.herdroid.ui.session

import dev.herdroid.herdr.CoreAttachment
import dev.herdroid.herdr.CoreSession
import dev.herdroid.ssh.CommandChannel
import dev.herdroid.ssh.RemoteShell
import dev.herdroid.terminal.TerminalModel
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit

/**
 * A live Core terminal's local screen follows the sizes the server is told, when they are written. While the writer is
 * busy only the latest size is kept: a screen shrunk and grown back meanwhile lost the rows it dropped, and the server,
 * told only a size it already had, redrew nothing (r1..r8 became r5..r8 and four blank rows).
 */
class CoreLiveSizesTest {
    private fun DataOutputStream.frame(channel: Int, kind: Int, payload: ByteArray) {
        writeInt(Integer.reverseBytes(channel))
        writeByte(kind)
        writeInt(Integer.reverseBytes(payload.size))
        write(payload)
    }

    /** A Core server past the handshake at [cols] × [rows]; [stall] holds every later write to it until [release]. */
    private inner class StallingServer(cols: Int, rows: Int) : CommandChannel, RemoteShell {
        private val toClient = PipedOutputStream()
        private val out = DataOutputStream(toClient)
        private val gate = Semaphore(1)
        private val written = ByteArrayOutputStream()
        val stalled = CountDownLatch(1)
        @Volatile private var stalling = false
        @Volatile private var closed = false
        override val stdout = PipedInputStream(toClient, 65536)
        override val stderr: InputStream = ByteArray(0).inputStream()
        override val stdin = object : OutputStream() {
            override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)
            override fun write(b: ByteArray, off: Int, len: Int) {
                if (stalling) stalled.countDown()
                gate.acquire()
                gate.release()
                synchronized(written) { written.write(b, off, len) }
            }
        }
        override val isOpen get() = !closed
        override fun close() { closed = true; gate.release(); runCatching { toClient.close() } }
        override val isConnected = true
        override suspend fun exec(command: String): CommandChannel = this

        init {
            out.writeBytes("""{"id":1,"result":{"generation":1,"framed":true}}""" + "\n")
            out.frame(0, 0, """{"id":2,"result":{"channel":5,"terminal":{"cols":$cols,"rows":$rows}}}""".toByteArray())
        }

        fun stall() { gate.acquire(); stalling = true }
        fun release() = gate.release()
        fun data(text: String) { out.frame(5, 0, text.toByteArray()); out.flush() }
        fun end() { out.frame(5, 2, byteArrayOf()); out.flush() }

        /** What arrived after the attach: "20x8" for a size, the text of input. */
        fun received(): List<String> {
            val input = DataInputStream(synchronized(written) { written.toByteArray() }.inputStream())
            while (input.available() > 0 && input.readUnsignedByte() != 10) { }
            val frames = ArrayList<String>()
            while (input.available() >= 9) {
                input.readInt()
                val kind = input.readUnsignedByte()
                val length = Integer.reverseBytes(input.readInt())
                if (input.available() < length) break
                val bytes = ByteArray(length).also(input::readFully)
                when (kind) {
                    3 -> ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).let { frames += "${it.short}x${it.short}" }
                    0 -> frames += bytes.decodeToString()
                }
            }
            return frames.drop(1) // The attach request.
        }
    }

    private suspend fun until(what: String, condition: () -> Boolean) =
        checkNotNull(withTimeoutOrNull(3_000) { while (!condition()) delay(5); true }) { what }

    private fun TerminalModel.rows() = synchronized(lock) { emulator.rows }

    private class Live(val server: StallingServer, val model: TerminalModel, val sizes: CoreLiveSizes, val scope: CoroutineScope)

    /**
     * Attaches at 20×8 to a server at [cols] × [rows], with the view's grid [grid] by the time it is ready. Nothing may
     * reach the uncaught exception handler, not even as the server closes under a read at the end: that ends the attach
     * before the cancel, the order that leaked an EOFException into a later test in CI.
     */
    private fun live(cols: Int = 20, rows: Int = 8, grid: Pair<Int, Int> = 20 to 8, test: suspend Live.() -> Unit) = runBlocking {
        val server = StallingServer(cols, rows)
        val model = TerminalModel()
        val sizes = CoreLiveSizes(model, observe = false) { error(it) }
        val uncaught = java.util.concurrent.CopyOnWriteArrayList<Throwable>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, e -> uncaught += e })
        val attaching = scope.launch {
            // As CoreLiveTerminal does: a stream that ends is shown, not thrown.
            try {
                sizes.attach(CoreSession(server, "default"), "t1", 20, 8, { grid }) {}
            } catch (_: IOException) {
            }
        }
        try {
            Live(server, model, sizes, scope).test()
        } finally {
            server.close()
            withTimeout(3_000) { attaching.join() }
            scope.cancel()
        }
        assertEquals("uncaught", emptyList<Throwable>(), uncaught.toList())
    }

    private val screen = (1..8).joinToString("\r\n") { "r$it" }

    private suspend fun Live.drawn(): CoreAttachment {
        until("ready") { sizes.attachment != null }
        server.data(screen)
        until("drawn") { "r8" in model.screenText() }
        return sizes.attachment!!
    }

    @Test(timeout = 10_000)
    fun aScreenShrunkAndGrownWhileTheWriterIsBusyKeepsItsRows() = live {
        val attachment = drawn()
        server.stall()
        attachment.type("a")
        assertTrue(server.stalled.await(3, TimeUnit.SECONDS))
        // The keyboard opens and closes while the connection is stalled.
        sizes.gridChanged(20, 4)
        sizes.gridChanged(20, 8)
        delay(100)
        assertEquals("nothing applied before it is sent", 8, model.rows())
        server.release()
        until("sent") { server.received().size == 2 }
        assertEquals(listOf("a", "20x8"), server.received())
        // No redraw from the server: the rows are all still there.
        assertEquals(screen.replace("\r", ""), model.screenText())
        // A size that is sent is applied.
        sizes.gridChanged(20, 4)
        until("shrunk") { model.rows() == 4 }
        until("sent") { server.received() == listOf("a", "20x8", "20x4") }
    }

    @Test(timeout = 10_000)
    fun openingTakesTheServersSizeAndThenTheGridItHasByThen() = live(cols = 30, rows = 6, grid = 20 to 5) {
        until("ready") { sizes.attachment != null }
        // The server's size first, then the grid the view has by now, once it is sent.
        until("the grid's size") { model.rows() == 5 }
        // Applied right before it is written: the server can get it a moment later.
        until("sent") { server.received() == listOf("20x5") }
        assertEquals(20, synchronized(model.lock) { model.emulator.cols })
    }

    /**
     * A size asked for as the stream closes: it closes all the same, and nothing changes the screen or reaches the server
     * afterwards. What the stalled writer still sends is a race with the close, as in CoreTerminalStream: closing cancels
     * the writer, and a size is applied right before it is written.
     */
    @Test(timeout = 10_000)
    fun aSizeAskedForRightBeforeClosingEndsCleanly() = closing(closeFirst = false)

    /** The same with the close handled before the writer can go on: nothing it held is sent. */
    @Test(timeout = 10_000)
    fun aSizeAskedForAsTheCloseIsHandledEndsCleanly() = closing(closeFirst = true)

    private fun closing(closeFirst: Boolean) = live {
        val attachment = drawn()
        server.stall()
        attachment.type("a")
        assertTrue(server.stalled.await(3, TimeUnit.SECONDS))
        sizes.gridChanged(20, 4)
        server.end()
        if (!closeFirst) server.release()
        until("closed") { sizes.attachment == null }
        if (closeFirst) server.release()
        val sent = server.received()
        assertTrue("in order, at most once: $sent", sent in listOf(emptyList(), listOf("a"), listOf("a", "20x4")))
        val rows = model.rows()
        assertEquals("the size reached the screen if and only if it may have been sent", if ("20x4" in sent) 4 else rows, rows)
        assertTrue("rows $rows", rows == 4 || rows == 8)
        if (rows == 8) assertEquals(screen.replace("\r", ""), model.screenText())
        if (closeFirst) assertEquals("nothing held was sent", emptyList<String>(), sent)
        // Closed: the view's grid no longer goes anywhere.
        sizes.gridChanged(20, 2)
        delay(100)
        assertEquals(rows, model.rows())
        assertEquals("nothing sent after closing", sent, server.received())
    }
}
