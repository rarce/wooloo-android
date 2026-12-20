package dev.herdroid.herdr

import dev.herdroid.ssh.CommandChannel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.*

class CoreAttachmentTest {
    private class Wire(payload: ByteArray) : CommandChannel {
        override val stdout = payload.inputStream()
        override val stdin = ByteArrayOutputStream()
        override val stderr = ByteArray(0).inputStream()
        override val isOpen = true
        override fun close() = Unit
    }

    private fun DataOutputStream.frame(channel: Int, kind: Int, payload: ByteArray) {
        writeInt(Integer.reverseBytes(channel))
        writeByte(kind)
        writeInt(Integer.reverseBytes(payload.size))
        write(payload)
    }

    private fun stream(body: DataOutputStream.() -> Unit): Wire {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).apply {
            writeBytes("""{"id":1,"result":{"generation":1,"framed":true,"features":["resize_notifications"]}}""" + "\n")
            frame(0, 0, """{"id":2,"result":{"channel":5,"resize_notifications":true,"terminal":{"cols":85,"rows":27}}}""".toByteArray())
            body()
        }
        return Wire(bytes.toByteArray())
    }

    @Test fun observerConsumesResizeAndGrantsCreditAfterRendering() = runBlocking {
        val wire = stream {
            frame(5, 3, byteArrayOf(91, 0, 30, 0))
            frame(5, 0, "hello".toByteArray())
            frame(5, 2, byteArrayOf())
        }
        val attachment = CoreAttachment(wire, true)
        val received = mutableListOf<String>()
        attachment.run("t1", 60, 20, { x, y -> received.add("${x}x$y") },
            { received.add(it.decodeToString()) }, {
                assertFalse(attachment.type("x"))
                assertFalse(attachment.resize(4, 4))
            })
        assertEquals(listOf("85x27", "91x30", "hello"), received)
        val reader = DataInputStream(wire.stdin.toByteArray().inputStream())
        while (reader.readUnsignedByte() != 10) { }
        assertEquals(0, reader.readInt())
        assertEquals(0, reader.readUnsignedByte())
        val request = ByteArray(Integer.reverseBytes(reader.readInt())).also(reader::readFully)
        assertTrue(request.decodeToString().contains("\"observe\":true"))
        assertEquals(5, Integer.reverseBytes(reader.readInt()))
        assertEquals(1, reader.readUnsignedByte())
        assertEquals(4, Integer.reverseBytes(reader.readInt()))
        assertEquals(5, Integer.reverseBytes(reader.readInt()))
    }

    private fun sentKinds(features: String, attachConfirms: Boolean): List<Int> {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).apply {
            writeBytes("""{"id":1,"result":{"generation":1,"framed":true,"features":[$features]}}""" + "\n")
            frame(0, 0, """{"id":2,"result":{"channel":5,"automatic_input":$attachConfirms,"terminal":{"cols":80,"rows":24}}}""".toByteArray())
            frame(5, 2, byteArrayOf())
        }
        val wire = Wire(bytes.toByteArray())
        val attachment = CoreAttachment(wire, false)
        runBlocking {
            attachment.run("t1", 80, 24, { _, _ -> }, {}, {
                assertTrue(attachment.reply("\u001b_Gi=31;OK\u001b\\".toByteArray()))
                kotlinx.coroutines.delay(50)
            })
        }
        val reader = DataInputStream(wire.stdin.toByteArray().inputStream())
        while (reader.readUnsignedByte() != 10) { }
        val kinds = mutableListOf<Int>()
        while (reader.available() > 0) {
            reader.readInt()
            kinds += reader.readUnsignedByte()
            reader.skipBytes(Integer.reverseBytes(reader.readInt()))
        }
        return kinds.drop(1) // The attach request.
    }

    @Test fun repliesUseAutomaticInputOnlyWhenBothSidesConfirmIt() {
        assertEquals(listOf(6, 2), sentKinds("\"automatic_input\"", true))
        assertEquals(listOf(0, 2), sentKinds("\"automatic_input\"", false))
        assertEquals(listOf(0, 2), sentKinds("", true))
        assertFalse(CoreAttachment(stream {}, true).reply("x".toByteArray()))
    }

    @Test fun queuedInputDoesNotBlockNewGridSizes() {
        val attachment = CoreAttachment(stream {}, false)
        repeat(64) { assertTrue(attachment.type("x")) }
        assertFalse(attachment.type("y"))
        repeat(100) { assertTrue(attachment.resize(80 + it, 24)) }
    }

    @Test fun oversizedPasteLeavesInputQueueOpen() {
        val attachment = CoreAttachment(stream {}, false)
        assertFalse(attachment.type("é".repeat(32769)))
        assertTrue(attachment.type("next command"))
    }

    @Test fun rejectsOversizedFrame() = runBlocking {
        val wire = stream {
            writeInt(Integer.reverseBytes(5)); writeByte(0); writeInt(Integer.reverseBytes(16 * 1024 * 1024 + 1))
        }
        val failure = runCatching { CoreAttachment(wire, false).run("t1", 80, 24, { _, _ -> }, {}, {}) }.exceptionOrNull()
        assertTrue(failure is IllegalArgumentException)
    }
}
