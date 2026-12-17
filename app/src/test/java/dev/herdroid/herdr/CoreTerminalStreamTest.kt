package dev.herdroid.herdr

import dev.herdroid.ssh.CommandChannel
import dev.herdroid.ui.terminal.paneSwitcherLabel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

class CoreTerminalStreamTest {
    private class StaticChannel(payload: ByteArray) : CommandChannel {
        @Volatile var closed = false
        override val stdout: InputStream = payload.inputStream()
        override val stdin: ByteArrayOutputStream = ByteArrayOutputStream()
        override val stderr: InputStream = ByteArray(0).inputStream()
        override val isOpen: Boolean get() = !closed
        override fun close() { closed = true }
    }

    private fun DataOutputStream.writeFrame(channel: Int, kind: Int, payload: ByteArray) {
        writeInt(Integer.reverseBytes(channel))
        writeByte(kind)
        writeInt(Integer.reverseBytes(payload.size))
        write(payload)
    }

    private fun sizePayload(cols: Int, rows: Int): ByteArray =
        ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN)
            .putShort(cols.toShort())
            .putShort(rows.toShort())
            .array()

    private fun staticWire(cols: Int = 85, rows: Int = 27, body: DataOutputStream.() -> Unit): StaticChannel {
        val out = ByteArrayOutputStream()
        DataOutputStream(out).apply {
            writeBytes("""{"id":1,"result":{"generation":1,"framed":true,"features":["resize_notifications"]}}""" + "\n")
            writeFrame(
                0,
                0,
                """{"id":2,"result":{"channel":5,"resize_notifications":true,"terminal":{"cols":$cols,"rows":$rows}}}""".toByteArray(),
            )
            body()
        }
        return StaticChannel(out.toByteArray())
    }

    @Test(timeout = 5000)
    fun handshakeInitialFullFrameDataAndCleanClose(): Unit = runBlocking {
        val channel = staticWire {
            writeFrame(5, 0, "hello ".toByteArray())
            writeFrame(5, 0, "world".toByteArray())
            writeFrame(5, 2, byteArrayOf())
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val stream = CoreTerminalStream.fromChannel(channel, scope, "t1", 80, 24, readOnly = false)
            assertFalse(stream.supportsServerScroll)
            val events = stream.events.toList()
            val frames = events.filterIsInstance<TerminalEvent.Frame>()
            assertEquals(3, frames.size)
            assertTrue(frames[0].full)
            assertEquals(85, frames[0].width)
            assertEquals(27, frames[0].height)
            assertEquals("", frames[0].bytes.decodeToString())

            assertFalse(frames[1].full)
            assertEquals(0, frames[1].width)
            assertEquals("hello ", frames[1].bytes.decodeToString())

            assertFalse(frames[2].full)
            assertEquals("world", frames[2].bytes.decodeToString())

            val closed = events.last() as TerminalEvent.Closed
            assertFalse(closed.interrupted)
            assertEquals("Terminal closed", closed.reason)
            assertTrue(channel.closed)
        } finally {
            scope.cancel()
        }
    }

    @Test(timeout = 5000)
    fun observeModeRejectsInputAndResizeAndEmitsServerResizes(): Unit = runBlocking {
        val channel = staticWire(cols = 85, rows = 27) {
            writeFrame(5, 3, sizePayload(100, 35))
            writeFrame(5, 0, "observed".toByteArray())
            writeFrame(5, 2, byteArrayOf())
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val stream = CoreTerminalStream.fromChannel(channel, scope, "t1", 60, 20, readOnly = true)
            assertTrue(stream.readOnly)
            assertFalse(stream.tryInput("secret"))
            stream.resize(60, 20)
            val events = stream.events.toList()
            val frames = events.filterIsInstance<TerminalEvent.Frame>()
            assertEquals(listOf(85 to 27, 100 to 35, 0 to 0), frames.map { it.width to it.height })
            assertEquals(listOf(true, false, false), frames.map { it.full })
            assertEquals("observed", frames[2].bytes.decodeToString())
            assertFalse((events.last() as TerminalEvent.Closed).interrupted)
        } finally {
            scope.cancel()
        }
    }

    @Test(timeout = 5000)
    fun attachRejectionEmitsNonInterruptedClosed(): Unit = runBlocking {
        val out = ByteArrayOutputStream()
        DataOutputStream(out).apply {
            writeBytes("""{"id":1,"result":{"generation":1,"framed":true}}""" + "\n")
            writeFrame(0, 0, """{"id":2,"error":{"code":-32000,"message":"Terminal not found"}}""".toByteArray())
        }
        val channel = StaticChannel(out.toByteArray())
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val events = CoreTerminalStream.fromChannel(channel, scope, "missing", 80, 24).events.toList()
            val closed = events.single() as TerminalEvent.Closed
            assertFalse(closed.interrupted)
            assertEquals("Terminal not found", closed.reason)
        } finally {
            scope.cancel()
        }
    }

    @Test(timeout = 5000)
    fun unexpectedEofMarksClosedAsInterrupted(): Unit = runBlocking {
        val channel = staticWire {
            writeFrame(5, 0, "partial".toByteArray())
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val events = CoreTerminalStream.fromChannel(channel, scope, "t1", 80, 24).events.toList()
            val closed = events.last() as TerminalEvent.Closed
            assertTrue(closed.interrupted)
        } finally {
            scope.cancel()
        }
    }

    @Test(timeout = 5000)
    fun invalidDimensionsFailWithoutEmittingFrames(): Unit = runBlocking {
        val channel = staticWire(cols = 0, rows = 24) {
            writeFrame(5, 2, byteArrayOf())
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val events = CoreTerminalStream.fromChannel(channel, scope, "t1", 80, 24).events.toList()
            assertTrue(events.none { it is TerminalEvent.Frame })
            val closed = events.last() as TerminalEvent.Closed
            assertTrue(closed.interrupted)
            assertTrue(closed.reason!!.contains("Unsupported terminal size"))
        } finally {
            scope.cancel()
        }
    }

    @Test(timeout = 5000)
    fun activeResizeDefersBeforeReadyAndAppliesOnReadyWithInput(): Unit = runBlocking {
        val serverToClientOut = PipedOutputStream()
        val serverToClientIn = PipedInputStream(serverToClientOut)
        val clientToServerIn = PipedInputStream()
        val clientToServerOut = PipedOutputStream(clientToServerIn)
        val channel = object : CommandChannel {
            @Volatile var closed = false
            override val stdout: InputStream = serverToClientIn
            override val stdin: OutputStream = clientToServerOut
            override val stderr: InputStream = ByteArray(0).inputStream()
            override val isOpen: Boolean get() = !closed
            override fun close() {
                closed = true
                runCatching { serverToClientOut.close() }
                runCatching { clientToServerIn.close() }
            }
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val stream = CoreTerminalStream.fromChannel(channel, scope, "t1", 80, 24, readOnly = false)
            val fromClient = DataInputStream(clientToServerIn)
            // Read hello newline request
            val line = buildString {
                while (true) {
                    val b = fromClient.readUnsignedByte()
                    if (b == 10) break
                    append(b.toChar())
                }
            }
            assertTrue(line.contains("\"hello\""))
            val toClient = DataOutputStream(serverToClientOut)
            toClient.writeBytes("""{"id":1,"result":{"generation":1,"framed":true}}""" + "\n")
            toClient.flush()

            // Wait for terminal.attach frame on channel 0
            assertEquals(0, Integer.reverseBytes(fromClient.readInt()))
            assertEquals(0, fromClient.readUnsignedByte())
            val reqLen = Integer.reverseBytes(fromClient.readInt())
            ByteArray(reqLen).also(fromClient::readFully)

            // Pre-ready input returns false, while pre-ready resize is deferred until onReady.
            assertFalse(stream.tryInput("early"))
            stream.resize(100, 40)

            toClient.writeFrame(0, 0, """{"id":2,"result":{"channel":5,"terminal":{"cols":80,"rows":24}}}""".toByteArray())
            toClient.flush()

            // Verify kind-3 deferred resize reaches client->server stdin.
            assertEquals(5, Integer.reverseBytes(fromClient.readInt()))
            assertEquals(3, fromClient.readUnsignedByte())
            assertEquals(4, Integer.reverseBytes(fromClient.readInt()))
            val dims = ByteArray(4).also(fromClient::readFully)
            val bb = ByteBuffer.wrap(dims).order(ByteOrder.LITTLE_ENDIAN)
            assertEquals(100, bb.short.toInt())
            assertEquals(40, bb.short.toInt())

            // Wait until stream becomes ready (initial + resize frames emitted)
            withTimeout(1000) {
                while (!stream.tryInput("ls\r")) delay(5)
            }
            // Subsequent active resize also emits frame & sends kind-3
            stream.resize(110, 42)
            val sentKinds = mutableListOf<Int>()
            repeat(2) {
                val ch = Integer.reverseBytes(fromClient.readInt())
                assertEquals(5, ch)
                val kind = fromClient.readUnsignedByte()
                val len = Integer.reverseBytes(fromClient.readInt())
                ByteArray(len).also(fromClient::readFully)
                sentKinds += kind
            }
            assertEquals(setOf(0, 3), sentKinds.toSet())

            toClient.writeFrame(5, 2, byteArrayOf())
            toClient.flush()
            val events = stream.events.toList()
            val frames = events.filterIsInstance<TerminalEvent.Frame>()
            assertEquals(listOf(80 to 24, 100 to 40, 110 to 42), frames.map { it.width to it.height })
            assertTrue(paneSwitcherLabel("ridium-lead", "ridium") == "lead")
        } finally {
            scope.cancel()
        }
    }

    @Test(timeout = 5000)
    fun explicitCloseEndsStreamWithoutInterruptedError(): Unit = runBlocking {
        val serverToClientOut = PipedOutputStream()
        val serverToClientIn = PipedInputStream(serverToClientOut)
        val clientToServerIn = PipedInputStream()
        val clientToServerOut = PipedOutputStream(clientToServerIn)
        val channel = object : CommandChannel {
            @Volatile var closed = false
            override val stdout: InputStream = serverToClientIn
            override val stdin: OutputStream = clientToServerOut
            override val stderr: InputStream = ByteArray(0).inputStream()
            override val isOpen: Boolean get() = !closed
            override fun close() {
                closed = true
                runCatching { serverToClientOut.close() }
                runCatching { clientToServerIn.close() }
            }
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val stream = CoreTerminalStream.fromChannel(channel, scope, "t1", 80, 24, readOnly = true)
            val fromClient = DataInputStream(clientToServerIn)
            while (fromClient.readUnsignedByte() != 10) { }
            val toClient = DataOutputStream(serverToClientOut)
            toClient.writeBytes("""{"id":1,"result":{"generation":1,"framed":true}}""" + "\n")
            toClient.flush()
            assertEquals(0, Integer.reverseBytes(fromClient.readInt()))
            fromClient.readUnsignedByte()
            ByteArray(Integer.reverseBytes(fromClient.readInt())).also(fromClient::readFully)
            toClient.writeFrame(0, 0, """{"id":2,"result":{"channel":5,"terminal":{"cols":80,"rows":24}}}""".toByteArray())
            toClient.flush()

            // Wait until initial frame arrives, then explicitly close while reader is blocked.
            assertTrue(stream.events.first() is TerminalEvent.Frame)
            stream.close()
            val closed = stream.events.toList().last() as TerminalEvent.Closed
            assertFalse(closed.interrupted)
            assertEquals(null, closed.reason)
        } finally {
            scope.cancel()
        }
    }
}
