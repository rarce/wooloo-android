package dev.herdroid.herdr

import dev.herdroid.ssh.CommandChannel
import dev.herdroid.ssh.RemoteShell
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException
import java.io.OutputStream
import java.net.SocketTimeoutException
import java.util.concurrent.CountDownLatch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

/** What is said about a message for herdr-core when no usable answer comes: the agent may have it. */
class CoreSendUnconfirmedTest {
    private var opened = 0

    private fun session(limitMs: Long = 5_000, open: suspend () -> CommandChannel) = CoreSession(object : RemoteShell {
        override val isConnected = true
        override fun close() = Unit
        override suspend fun exec(command: String): CommandChannel { opened++; return open() }
    }, "qa", limitMs)

    private class Channel(
        override val stdout: InputStream,
        stderr: String = "",
        override val stdin: OutputStream = ByteArrayOutputStream(),
    ) : CommandChannel {
        override val stderr = stderr.byteInputStream()
        override val isOpen = true
        override fun close() = Unit
    }

    /** Core holds the message, for a draft of another viewer, and says nothing until the connection is [cut]. */
    private class Held : InputStream() {
        val asked = CountDownLatch(1)
        val cut = CountDownLatch(1)
        override fun read(): Int {
            asked.countDown()
            try { cut.await() } catch (e: InterruptedException) { throw InterruptedIOException() }
            return -1
        }
    }

    private fun CoreSession.failure(): Throwable = runBlocking {
        checkNotNull(runCatching { send("t1", "fix the test") }.exceptionOrNull()) { "It went through" }
    }

    private fun answering(reply: String, stderr: String = "") = session { Channel(reply.byteInputStream(), stderr) }.failure()
    private fun refusing(kind: String, message: String) =
        answering("""{"jsonrpc":"2.0","id":1,"error":{"code":-32000,"message":"$message","data":{"kind":"$kind"}}}""" + "\n")

    private fun assertUnconfirmed(error: Throwable, reason: String = "") {
        assertTrue("$error", error is MessageUnconfirmedException)
        assertEquals("Delivery unconfirmed. Check the terminal output before sending again.$reason", error.message)
    }

    @Test(timeout = 10_000) fun aConnectionThatEndsLeavesItUnconfirmedAndIsNotRetried() {
        assertUnconfirmed(answering(""))
        assertEquals(1, opened)
        assertUnconfirmed(answering("", "Connection reset by peer"))
        assertUnconfirmed(answering("{\"jsonrpc\":\"2.0\",\"id\":1,\"resu\n"))
    }

    @Test(timeout = 10_000) fun aWriteThatBreaksOffLeavesItUnconfirmed() = assertUnconfirmed(session {
        Channel("".byteInputStream(), stdin = object : OutputStream() {
            override fun write(b: Int) = throw IOException("Broken pipe")
        })
    }.failure())

    @Test(timeout = 10_000) fun aConnectionCutWhileAnotherViewersDraftHoldsItLeavesItUnconfirmed(): Unit = runBlocking {
        val held = Held()
        launch(Dispatchers.IO) { held.asked.await(); held.cut.countDown() }
        val error = runCatching { session { Channel(held) }.send("t1", "fix the test") }.exceptionOrNull()
        assertUnconfirmed(checkNotNull(error))
    }

    @Test(timeout = 10_000) fun theLimitCountsFromWhereItGot() {
        assertUnconfirmed(session(200) { Channel(Held()) }.failure())
        val before = session(200) { awaitCancellation() }.failure()
        assertTrue("$before", before is SocketTimeoutException)
        assertEquals("Core request timed out", before.message)
    }

    @Test(timeout = 10_000) fun coresRefusalIsAFailure() {
        for ((kind, message) in listOf(
            "blocked" to "t1 is blocked (permission)", "finished" to "t1 has finished", "cancelled" to "send cancelled before typing",
            "unavailable" to "t1 is still starting: its output has not settled",
            "unavailable" to "t1 is lost, waiting for its new shell",
            "unavailable" to "box is unreachable: no route to host",
            "unavailable" to "still connecting to box",
            "unavailable" to "box needs a login typed by a person",
        )) assertEquals(message, (refusing(kind, message) as? CoreRpcException)?.message)
    }

    @Test(timeout = 10_000) fun anErrorFromAfterItWasTypedLeavesItUnconfirmed() {
        assertUnconfirmed(refusing("unavailable", "registry persistence timed out; the operation may already have completed"),
            " (registry persistence timed out; the operation may already have completed)")
        assertUnconfirmed(refusing("unavailable", "lost the line to box during the call"), " (lost the line to box during the call)")
        assertUnconfirmed(refusing("internal", "task failed"), " (task failed)")
    }

    @Test(timeout = 10_000) fun beforeItIsSentItJustFailed() {
        assertEquals("No channel", session { throw IOException("No channel") }.failure().message)
        assertTrue(answering("", RemoteCommand.CORE_NOT_FOUND_MESSAGE) is HerdrNotFoundException)
    }

    @Test(timeout = 10_000) fun cancellingStaysACancellation(): Unit = runBlocking {
        val held = Held()
        var ended: Throwable? = null
        val send = launch(Dispatchers.IO) {
            try { session { Channel(held) }.send("t1", "fix the test") } catch (e: Throwable) { ended = e; throw e }
        }
        held.asked.await()
        send.cancelAndJoin()
        assertTrue("$ended", ended is CancellationException)
    }
}
