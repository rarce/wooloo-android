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
import kotlinx.coroutines.launch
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

    /**
     * Opens a stream over pipes, answering hello with [features] and the attach with [automatic], and returns it
     * with what the client sends from there on, as (kind, text) frames.
     */
    private fun answering(features: String, automatic: Boolean?, readOnly: Boolean = false,
                          use: suspend (CoreTerminalStream, () -> Pair<Int, String>) -> Unit): Unit = runBlocking {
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
            val stream = CoreTerminalStream.fromChannel(channel, scope, "t1", 80, 24, readOnly = readOnly)
            val fromClient = DataInputStream(clientToServerIn)
            while (fromClient.readUnsignedByte() != 10) Unit
            val toClient = DataOutputStream(serverToClientOut)
            toClient.writeBytes("""{"id":1,"result":{"generation":1,"framed":true,"features":[$features]}}""" + "\n")
            toClient.flush()
            fun next(): Pair<Int, String> {
                Integer.reverseBytes(fromClient.readInt())
                val kind = fromClient.readUnsignedByte()
                val bytes = ByteArray(Integer.reverseBytes(fromClient.readInt())).also(fromClient::readFully)
                return kind to bytes.decodeToString()
            }
            next() // terminal.attach
            val flag = automatic?.let { ""","automatic_input":$it""" }.orEmpty()
            toClient.writeFrame(0, 0, """{"id":2,"result":{"channel":5$flag,"terminal":{"cols":80,"rows":24}}}""".toByteArray())
            toClient.flush()
            if (!readOnly) withTimeout(1000) { while (!stream.tryInput("a")) delay(5) }
            else delay(100)
            use(stream, ::next)
            toClient.writeFrame(5, 2, byteArrayOf())
            toClient.flush()
            stream.events.toList()
        } finally {
            scope.cancel()
        }
    }

    @Test(timeout = 5000)
    fun anAnswerGoesAsAutomaticInputInLineWithWhatIsTyped() = answering("\"automatic_input\"", automatic = true) { stream, next ->
        assertEquals(0 to "a", next())
        assertTrue(stream.tryAnswer("1"))
        assertTrue(stream.tryInput("b"))
        assertTrue(stream.tryAnswer("\u001b[B\r"))
        stream.inputBytes("c".toByteArray())
        assertEquals(listOf(6 to "1", 0 to "b", 0 to "\u001b[B\r", 0 to "c"), List(4) { next() })
    }

    /**
     * Only typed input moves Core's draft, and a typed Enter sends it: Submit under text typed in "Type something" goes
     * as typed, or the text would hold the next message a minute. The toggle before it stays an answer.
     */
    @Test(timeout = 5000)
    fun aSubmitUnderTypedTextGoesAsTyped() = answering("\"automatic_input\"", automatic = true) { stream, next ->
        assertEquals(0 to "a", next())
        assertTrue(stream.tryInput("pear"))
        assertTrue(stream.tryAnswer("\u001b[A1"))
        assertTrue(stream.tryAnswer("\u001b[B\u001b[B\r"))
        assertEquals(listOf(0 to "pear", 6 to "\u001b[A1", 0 to "\u001b[B\u001b[B\r"), List(3) { next() })
    }

    @Test(timeout = 5000)
    fun withoutAutomaticInputOnBothSidesAnAnswerGoesAsTyped() {
        for ((features, automatic) in listOf("\"automatic_input\"" to false, "\"automatic_input\"" to null, "" to true)) {
            answering(features, automatic) { stream, next ->
                assertEquals(0 to "a", next())
                assertTrue(stream.tryAnswer("1"))
                assertEquals("$features $automatic", 0 to "1", next())
            }
        }
    }

    @Test(timeout = 5000)
    fun anObserverSendsNoAnswer() = answering("\"automatic_input\"", automatic = true, readOnly = true) { stream, _ ->
        assertFalse(stream.tryAnswer("1"))
        assertTrue(stream.tryAnswer(""))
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

    /** A server past the handshake; [stall] holds every later write to it until [release]. */
    private inner class StallingServer(cols: Int, rows: Int) : CommandChannel {
        private val toClient = PipedOutputStream()
        private val out = DataOutputStream(toClient)
        private val gate = java.util.concurrent.Semaphore(1)
        private val written = ByteArrayOutputStream()
        val stalled = java.util.concurrent.CountDownLatch(1)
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

        init {
            out.writeBytes("""{"id":1,"result":{"generation":1,"framed":true}}""" + "\n")
            out.writeFrame(0, 0, """{"id":2,"result":{"channel":5,"terminal":{"cols":$cols,"rows":$rows}}}""".toByteArray())
        }

        fun stall() { gate.acquire(); stalling = true }
        fun release() = gate.release()
        fun data(text: String) { out.writeFrame(5, 0, text.toByteArray()); out.flush() }
        fun end() { out.writeFrame(5, 2, byteArrayOf()); out.flush() }

        /** What arrived after the attach: "20x8" for a size, the text of input. */
        fun received(): List<String> {
            val input = DataInputStream(synchronized(written) { written.toByteArray() }.inputStream())
            while (input.readUnsignedByte() != 10) { }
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
        checkNotNull(kotlinx.coroutines.withTimeoutOrNull(3_000) { while (!condition()) delay(5); true }) { what }

    @Test(timeout = 10_000)
    fun aSizeTheServerNeverGetsIsNotAppliedLocally(): Unit = runBlocking {
        val server = StallingServer(20, 8)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val stream = CoreTerminalStream.fromChannel(server, scope, "t1", 20, 8)
            val model = dev.herdroid.terminal.TerminalModel()
            val sizes = java.util.concurrent.CopyOnWriteArrayList<String>()
            val events = scope.launch {
                stream.events.collect { if (it is TerminalEvent.Frame) {
                    if (it.width > 0) sizes += "${it.width}x${it.height}"
                    model.applyFrame(it.width, it.height, it.full, it.bytes)
                } }
            }
            until("ready") { stream.tryInput("a") }
            val screen = (1..8).joinToString("\r\n") { "r$it" }
            server.data(screen)
            until("drawn") { "r8" in model.screenText() }
            until("sent") { server.received() == listOf("a") }
            server.stall()
            stream.tryInput("b")
            assertTrue(server.stalled.await(3, java.util.concurrent.TimeUnit.SECONDS))
            stream.resize(20, 4)
            stream.resize(20, 8)
            delay(100)
            assertEquals("nothing before it is sent", listOf("20x8"), sizes.toList())
            server.release()
            until("the size") { server.received().size == 3 }
            assertEquals(listOf("a", "b", "20x8"), server.received())
            until("applied") { sizes.size == 2 }
            assertEquals(screen.replace("\r", ""), model.screenText())
            // One that is sent is applied, too.
            stream.resize(20, 4)
            until("shrunk") { sizes.last() == "20x4" }
            until("sent") { server.received().last() == "20x4" }
            server.end()
            events.join()
        } finally {
            server.close()
            scope.cancel()
        }
    }

    @Test(timeout = 10_000)
    fun aSlowConsumerDelaysResizesAndInputButLosesNeither(): Unit = runBlocking {
        val server = StallingServer(20, 8)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val stream = CoreTerminalStream.fromChannel(server, scope, "t1", 20, 8)
            until("ready") { stream.tryInput("a") }
            // More than its queue holds, with nobody reading it yet.
            repeat(40) { server.data("x") }
            delay(100)
            stream.resize(20, 4)
            delay(50)
            stream.tryInput("b")
            stream.resize(20, 6)
            val frames = java.util.concurrent.CopyOnWriteArrayList<TerminalEvent.Frame>()
            scope.launch { stream.events.collect { if (it is TerminalEvent.Frame) frames += it } }
            until("everything sent") { server.received().toSet() == setOf("a", "b", "20x4", "20x6") }
            until("everything shown") { frames.count { it.bytes.isNotEmpty() } == 40 && frames.last { it.width > 0 }.height == 6 }
            assertEquals(listOf(8, 4, 6), frames.filter { it.width > 0 }.map { it.height })
        } finally {
            server.close()
            scope.cancel()
        }
    }

    /**
     * A size asked for as the stream closes: it closes all the same, and nothing changes the screen or reaches the server
     * afterwards. What the stalled writer still sends is a race with the close, which cancels it: a size is applied right
     * before it is written.
     */
    @Test(timeout = 10_000)
    fun aSizeAskedForRightBeforeClosingEndsCleanly() = closing(closeFirst = false)

    /** The same with the close handled before the writer can go on: nothing it held is sent. */
    @Test(timeout = 10_000)
    fun aSizeAskedForAsTheCloseIsHandledEndsCleanly() = closing(closeFirst = true)

    private fun closing(closeFirst: Boolean): Unit = runBlocking {
        val server = StallingServer(20, 8)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val stream = CoreTerminalStream.fromChannel(server, scope, "t1", 20, 8)
            val events = java.util.concurrent.CopyOnWriteArrayList<TerminalEvent>()
            val collecting = scope.launch { stream.events.collect { events += it } }
            fun heights() = events.filterIsInstance<TerminalEvent.Frame>().filter { it.width > 0 }.map { it.height }
            until("ready") { stream.tryInput("a") }
            until("sent") { server.received() == listOf("a") }
            server.stall()
            stream.tryInput("b")
            assertTrue(server.stalled.await(3, java.util.concurrent.TimeUnit.SECONDS))
            stream.resize(20, 4)
            server.end()
            if (!closeFirst) server.release()
            withTimeout(3_000) { collecting.join() }
            if (closeFirst) server.release()
            assertFalse((events.last() as TerminalEvent.Closed).interrupted)
            val sent = server.received()
            assertTrue("in order, at most once: $sent", sent in listOf(listOf("a"), listOf("a", "b"), listOf("a", "b", "20x4")))
            // Applied first, so the close can come in between.
            if ("20x4" in sent) assertEquals(listOf(8, 4), heights()) else assertTrue("${heights()}", heights() in listOf(listOf(8), listOf(8, 4)))
            if (closeFirst) assertEquals("nothing held was sent", listOf("a"), sent)
            // Closed: neither goes anywhere.
            stream.resize(20, 2)
            assertFalse(stream.tryInput("c"))
            delay(100)
            assertEquals("nothing sent after closing", sent, server.received())
        } finally {
            server.close()
            scope.cancel()
        }
    }
}
