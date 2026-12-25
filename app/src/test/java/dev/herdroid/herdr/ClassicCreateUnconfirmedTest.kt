package dev.herdroid.herdr

import dev.herdroid.ssh.CommandChannel
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException
import java.io.OutputStream
import java.net.SocketTimeoutException
import java.util.concurrent.CountDownLatch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.*
import org.junit.Test

/** What is said about something new on classic herdr when its reply is lost: it may be there. */
class ClassicCreateUnconfirmedTest {
    private val creations = mapOf<String, suspend HerdrApi.() -> Any?>(
        "split" to { splitPane("w1:p1", "right") },
        "new tab" to { createTab("w1", "logs") },
        "new space" to { createWorkspace("docs", "/src/docs") },
    )

    private class Channel(override val stdout: InputStream, stderr: String = "") : CommandChannel {
        override val stdin = ByteArrayOutputStream()
        override val stderr = stderr.byteInputStream()
        override val isOpen = true
        override fun close() = Unit
    }

    private class Silent : InputStream() {
        val read = CountDownLatch(1)
        override fun read(): Int {
            read.countDown()
            try { CountDownLatch(1).await() } catch (e: InterruptedException) { throw InterruptedIOException() }
            return -1
        }
    }

    private fun failures(open: () -> CommandChannel) = creations.mapValues { (what, create) ->
        checkNotNull(runCatching { runBlocking { HerdrApi({ open() }, "default", null).create() } }.exceptionOrNull()) { "$what went through" }
    }

    private fun answering(reply: String, stderr: String = "") = failures { Channel(reply.byteInputStream(), stderr) }
    private fun refusing(code: String, message: String) = answering("""{"id":"1","error":{"code":"$code","message":"$message"}}""" + "\n")

    private fun assertUnconfirmed(errors: Map<String, Throwable>) =
        errors.forEach { (what, error) -> assertTrue("$what: $error", error is CreateUnconfirmedException) }

    @Test(timeout = 10_000) fun aLostReplyLeavesItUnconfirmed() {
        assertUnconfirmed(answering(""))
        assertUnconfirmed(answering("", "Connection reset by peer"))
        assertUnconfirmed(answering("{\"id\":\"1\",\"resu"))
    }

    @Test(timeout = 10_000) fun aReplyThatNeverComesLeavesItUnconfirmed(): Unit = runBlocking {
        val api = HerdrApi({ Channel(Silent()) }, "default", null)
        val error = runCatching { api.create("pane.split", JsonObject(emptyMap()), timeoutMs = 200) { it } }.exceptionOrNull()
        assertTrue("$error", error is CreateUnconfirmedException && error.cause is SocketTimeoutException)
    }

    /** Some of it can have arrived. */
    @Test(timeout = 10_000) fun aWriteThatBreaksOffLeavesItUnconfirmed() = assertUnconfirmed(failures {
        object : CommandChannel by Channel("".byteInputStream()) {
            override val stdin = object : OutputStream() {
                override fun write(b: Int) = throw IOException("Broken pipe")
            }
        }
    })

    @Test(timeout = 10_000) fun aPaneThatCannotBeReadLeavesItUnconfirmed(): Unit = runBlocking {
        val api = HerdrApi({ Channel("""{"id":"1","result":{"pane":{"pane_id":["?"]}}}""".byteInputStream()) }, "default", null)
        val error = runCatching { api.splitPane("w1:p1", "right") }.exceptionOrNull()
        assertTrue("$error", error is CreateUnconfirmedException)
    }

    /** It took the request, and may have carried it out. */
    @Test(timeout = 10_000) fun aServerThatGoesAwayHalfwayLeavesItUnconfirmed() =
        assertUnconfirmed(refusing("server_unavailable", "request handling failed: receiving on a closed channel"))

    @Test(timeout = 10_000) fun herdrsRefusalIsAFailure() {
        for ((code, message) in listOf("pane_split_failed" to "no more ptys", "server_unavailable" to "server is shutting down")) {
            refusing(code, message).forEach { (what, error) ->
                assertEquals(what, message, (error as? HerdrApiException)?.message)
            }
        }
    }

    @Test(timeout = 10_000) fun beforeItIsAskedForItJustFailed() =
        failures { throw IOException("No channel") }.forEach { (what, error) -> assertEquals(what, "No channel", error.message) }

    @Test(timeout = 10_000) fun withoutHerdrOrItsServerThatIsWhatItSays() {
        answering("", RemoteCommand.NOT_FOUND_MESSAGE).forEach { (what, error) -> assertTrue("$what: $error", error is HerdrNotFoundException) }
        answering("", "failed to connect to remote Herdr API socket /run/x.sock: refused").forEach { (what, error) ->
            assertEquals(what, "server_not_running", (error as? HerdrApiException)?.code)
        }
    }

    @Test(timeout = 10_000) fun cancellingStaysACancellation(): Unit = runBlocking {
        val silent = Silent()
        var ended: Throwable? = null
        val split = launch(Dispatchers.IO) {
            try { HerdrApi({ Channel(silent) }, "default", null).splitPane("w1:p1", "right") } catch (e: Throwable) { ended = e; throw e }
        }
        silent.read.await()
        split.cancelAndJoin()
        assertTrue("$ended", ended is CancellationException)
    }

    @Test(timeout = 10_000) fun whatHerdrMadeIsReturned(): Unit = runBlocking {
        val api = HerdrApi({ Channel("""{"id":"1","result":{"pane":{"pane_id":"w1:p2","workspace_id":"w1","tab_id":"w1:t1"}}}""".byteInputStream()) }, "default", null)
        assertEquals("w1:p2", api.splitPane("w1:p1", "right")?.paneId)
    }
}
