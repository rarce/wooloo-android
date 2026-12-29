package dev.herdroid.herdr

import dev.herdroid.ssh.CommandChannel
import dev.herdroid.ssh.channelIo
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.*
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

internal class CoreAttachRejectedException(message: String) : IOException(message)

/**
 * The frame kind for keys that answer a question. Core takes a digit that a person types for a draft, and holds the
 * next message up to a minute: an answer is none, so it goes as AUTOMATIC_INPUT (6), which counts for nothing, if the
 * attach [automatic]ally takes it. But only typed input (0) moves the draft, and an Enter typed sends it: an answer
 * with Enter, such as a Submit under text typed in "Type something", goes as typed, or that text would hold the next
 * message. Typed, an Enter leaves no draft of its own, also from another attach than the text's.
 */
internal fun answerKind(input: String, automatic: Boolean): Int = if (automatic && '\r' !in input) 6 else 0

/**
 * The end of a terminal's output, as `terminal.read`, and what Core knew of it then: its `turn` and its status's
 * [state]. Each is the attach's only if Core doesn't tell a newer one.
 */
internal class CoreLook(val text: String, val turn: Long?, val state: String?) {
    val blocked get() = state == "blocked"
    val working get() = state == "working"
}

/** A terminal attached only to press keys in it, once. */
internal interface CoreKeys {
    /** Its screen alone: Core reads a full-screen program's history by scrolling it, and the app never does that. */
    suspend fun look(): CoreLook
    /**
     * Returns once Core has the keys that a terminal reads as [input]. [answers]: a prompt known to be up takes
     * them, so they leave nothing in an input line.
     */
    suspend fun press(input: String, answers: Boolean)
}

/** One framed terminal stream per SSH exec. Disposing the exec also releases its viewer. */
class CoreAttachment internal constructor(
    private val wire: CommandChannel,
    val observing: Boolean,
    /** How many lines above the primary screen its first paint brings. */
    private val history: Int = 0,
) {
    private val input = DataInputStream(wire.stdout.buffered())
    private val output = DataOutputStream(wire.stdin)
    private val writes = Mutex()
    private data class Frame(val channel: Int, val kind: Int, val bytes: ByteArray)
    private val outgoing = Channel<Frame>(64)
    private val sizes = Channel<Frame>(Channel.CONFLATED)
    @Volatile
    private var stream = 0
    /** Core takes query replies as AUTOMATIC_INPUT (kind 6): both `hello` and the attach confirmed it. */
    @Volatile
    var automaticInput = false
        private set

    fun type(text: String): Boolean = writeBytes(text.toByteArray())

    fun writeBytes(bytes: ByteArray): Boolean =
        !observing && bytes.size <= 65536 && outgoing.trySend(Frame(stream, 0, bytes)).isSuccess

    /** [text] that answers a question on screen, in line with what is typed, as [answerKind] tells. */
    fun answer(text: String): Boolean {
        val bytes = text.toByteArray()
        return !observing && bytes.size <= 65536 &&
            outgoing.trySend(Frame(stream, answerKind(text, automaticInput), bytes)).isSuccess
    }

    /**
     * Sends the emulator's answer to a query Core forwarded (the kitty graphics support query).
     * Without negotiated AUTOMATIC_INPUT it goes as DATA, Core's documented legacy behaviour.
     * An observer answers nothing: the active viewer does.
     */
    fun reply(bytes: ByteArray): Boolean =
        !observing && bytes.isNotEmpty() && bytes.size <= 65536 &&
            outgoing.trySend(Frame(stream, if (automaticInput) 6 else 0, bytes)).isSuccess

    fun resize(cols: Int, rows: Int): Boolean {
        if (observing || cols !in 1..65535 || rows !in 1..65535) return false
        val bytes = little(4).putShort(cols.toShort()).putShort(rows.toShort()).array()
        return sizes.trySend(Frame(stream, 3, bytes)).isSuccess
    }

    private suspend fun write(frame: Frame, first: suspend () -> Unit = {}) = writes.withLock {
        first()
        wire.channelIo {
            output.writeInt(Integer.reverseBytes(frame.channel))
            output.writeByte(frame.kind)
            output.writeInt(Integer.reverseBytes(frame.bytes.size))
            output.write(frame.bytes)
            output.flush()
        }
    }

    private suspend fun read() = wire.channelIo {
        val channel = Integer.reverseBytes(input.readInt())
        val kind = input.readUnsignedByte()
        val length = Integer.reverseBytes(input.readInt())
        require(length in 0..(16 * 1024 * 1024)) { "Invalid Core frame length" }
        Frame(channel, kind, ByteArray(length).also(input::readFully))
    }

    private fun request(id: Int, method: String, params: JsonObject) = buildJsonObject {
        put("jsonrpc", "2.0")
        put("id", id)
        put("method", method)
        put("params", params)
    }.toString()

    private fun message(frame: ByteArray): JsonObject = herdrJson.parseToJsonElement(frame.decodeToString()).jsonObject

    private fun JsonObject.answers(id: Int) = (this["id"] as? JsonPrimitive)?.intOrNull == id

    private fun result(bytes: ByteArray, id: Int): JsonObject =
        message(bytes).also { require(it.answers(id)) { "Unexpected Core reply" } }.let(::result)

    private fun result(reply: JsonObject): JsonObject {
        reply["error"]?.let {
            throw CoreAttachRejectedException(it.jsonObject["message"]?.jsonPrimitive?.content ?: "Core attach failed")
        }
        return reply.getValue("result").jsonObject
    }

    /** Attaches, and returns the terminal. [resumed]: its size stays the other viewers' until this one is active. */
    private suspend fun open(terminal: String, cols: Int, rows: Int, resumed: Boolean = false): JsonObject {
        val hello = wire.channelIo {
            output.write((request(1, "hello", buildJsonObject { put("generation", 1); put("framed", true) }) + "\n").toByteArray())
            output.flush()
            val line = ByteArrayOutputStream()
            while (line.size() < 65536) {
                val byte = input.readUnsignedByte()
                if (byte == 10) break
                line.write(byte)
            }
            result(line.toByteArray(), 1)
        }
        require(hello["framed"]?.jsonPrimitive?.boolean == true && hello["generation"]?.jsonPrimitive?.int == 1)
        val params = buildJsonObject {
            put("terminal", terminal)
            put("cols", cols)
            put("rows", rows)
            put("history", history)
            put("observe", observing)
            if (resumed) put("resumed", true)
            if (observing && hello["features"]?.jsonArray?.any { it.jsonPrimitive.content == "resize_notifications" } == true) {
                put("resize_notifications", true)
            }
        }
        write(Frame(0, 0, request(2, "terminal.attach", params).toByteArray()))
        val frame = read()
        require(frame.channel == 0 && frame.kind == 0)
        val reply = result(frame.bytes, 2)
        stream = reply.getValue("channel").jsonPrimitive.int
        require(stream != 0)
        automaticInput = hello["features"]?.jsonArray?.any { it.jsonPrimitive.content == "automatic_input" } == true &&
            reply["automatic_input"]?.jsonPrimitive?.booleanOrNull == true
        return reply.getValue("terminal").jsonObject
    }

    /**
     * Attaches only to press keys: at no size, which leaves the terminal's as it is, without a repaint
     * for anyone. Unlike `terminal.keys`, which waits until nobody typed for 3 s and then presses into
     * whatever is up by then, what is pressed here goes in at once.
     */
    internal suspend fun openKeys(terminal: String): CoreKeys {
        val info = open(terminal, 0, 0, resumed = true)
        var nextId = 3
        return object : CoreKeys {
            /** What the terminal draws is only taken in, for Core to go on to its replies. */
            private suspend fun next(): Frame = read().also {
                if (it.channel == stream && it.kind == 0) write(Frame(stream, 1, little(4).putInt(it.bytes.size).array()))
            }

            /**
             * The turn is asked for right behind the text, without waiting for that: the attach's can be a round
             * trip older, and miss a question that reads the same as the one before. Core works on both at once,
             * so either reply can come first.
             */
            override suspend fun look(): CoreLook {
                val read = nextId++
                val get = nextId++
                write(Frame(0, 0, request(read, "terminal.read", buildJsonObject { put("terminal", terminal); put("lines", 0) }).toByteArray()))
                write(Frame(0, 0, request(get, "terminal.get", buildJsonObject { put("terminal", terminal) }).toByteArray()))
                var text: String? = null
                var now: JsonObject? = null
                while (text == null || now == null) {
                    val frame = next()
                    if (frame.channel == stream && frame.kind == 2) throw IOException("the terminal closed")
                    if (frame.channel != 0) continue
                    val reply = message(frame.bytes)
                    if (reply.answers(read)) text = result(reply).getValue("text").jsonPrimitive.content
                    // Refused, it leaves what the attach told.
                    else if (reply.answers(get)) now = reply["result"] as? JsonObject ?: JsonObject(emptyMap())
                }
                return CoreLook(text, now.turn() ?: info.turn(), now.state() ?: info.state())
            }

            private fun JsonObject.turn() = (this["turn"] as? JsonPrimitive)?.longOrNull

            private fun JsonObject.state() = ((this["status"] as? JsonObject)?.get("state") as? JsonPrimitive)?.contentOrNull

            override suspend fun press(input: String, answers: Boolean) {
                write(Frame(stream, if (answers) answerKind(input, automaticInput) else 0, input.toByteArray()))
                // A channel that closes before Core took the keys loses them: wait for its reply to this.
                write(Frame(stream, 2, byteArrayOf()))
                while (true) {
                    val frame = next()
                    if (frame.channel != stream || frame.kind != 2) continue
                    // With a reason it is the terminal that ended, maybe before the keys.
                    if (frame.bytes.isNotEmpty()) throw IOException("the terminal closed")
                    return
                }
            }
        }
    }

    /**
     * [onResize] gets each size of [resize] right before it is written, so nothing drawn for it can come
     * earlier. Not one that a newer size replaced while the writer was busy: the server never sees it.
     */
    internal suspend fun run(
        terminal: String, cols: Int, rows: Int,
        onSize: suspend (Int, Int) -> Unit, onData: suspend (ByteArray) -> Unit, onReady: suspend () -> Unit,
        onResize: suspend (Int, Int) -> Unit = { _, _ -> },
    ) = coroutineScope {
        withTimeoutOrNull(10_000) {
            val info = open(terminal, cols, rows)
            onSize(info.getValue("cols").jsonPrimitive.int, info.getValue("rows").jsonPrimitive.int)
        } ?: throw IOException("Core terminal handshake timed out")
        val writer = launch {
            var preferSize = true
            while (true) {
                // select favors its first ready clause. Give the other queue first turn next.
                val first = if (preferSize) sizes else outgoing
                val second = if (preferSize) outgoing else sizes
                val frame = select<Frame?> {
                    first.onReceiveCatching { it.getOrNull() }
                    second.onReceiveCatching { it.getOrNull() }
                } ?: break
                if (frame.kind == 3) write(frame) { sizeOf(frame.bytes).let { (c, r) -> onResize(c, r) } } else write(frame)
                preferSize = frame.kind != 3
            }
        }
        try {
            onReady()
            while (true) {
                val frame = read()
                if (frame.channel != stream) continue
                when (frame.kind) {
                    0 -> {
                        withContext(Dispatchers.Default) { onData(frame.bytes) }
                        write(Frame(stream, 1, little(4).putInt(frame.bytes.size).array()))
                    }
                    2 -> break
                    3 -> {
                        require(frame.bytes.size == 4)
                        sizeOf(frame.bytes).let { (c, r) -> onSize(c, r) }
                    }
                }
            }
        } finally {
            sizes.close()
            outgoing.close()
            writer.cancel()
            withContext(NonCancellable) {
                withTimeoutOrNull(250) {
                    try { write(Frame(stream, 2, byteArrayOf())) } catch (_: IOException) { }
                }
            }
        }
    }

    private fun sizeOf(bytes: ByteArray): Pair<Int, Int> {
        val size = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        return (size.short.toInt() and 65535) to (size.short.toInt() and 65535)
    }

    private fun little(size: Int) = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN)
}
