package dev.herdroid.herdr

import dev.herdroid.ssh.CommandChannel
import dev.herdroid.ssh.RemoteShell
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.net.SocketTimeoutException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.*
import org.junit.Test

/** What is said about a new terminal when Core's reply is lost: it may be there. */
class CoreCreateUnconfirmedTest {
    /** A Core that does what it's asked, on a link that breaks at the first [breakAt]. */
    private class Core(private val breakAt: String?, private val how: Break = Break.DROPPED) : RemoteShell {
        enum class Break {
            /** Core gets the request, its reply is lost and the channel ends. The next channel works. */
            DROPPED,
            /** The same, and there is no working channel any more. */
            GONE,
            /** Core gets the request, but nothing comes back and nothing ends. */
            SILENT,
        }

        val terminals = linkedSetOf("t1")
        private var doc = """{"spaces":[{"id":"sp1","name":"s","tabs":[{"id":"tb1","root":{"type":"block","content":{"terminal":"t1"}}}]}]}"""
        private var version = 1
        @Volatile private var broken = false
        var refuses: String? = null
        var refusal = "refused" to "refused"
        var reachable = true
        var installed = true
        val asked = CompletableDeferred<Unit>()

        override val isConnected = true
        override fun close() = Unit
        override suspend fun exec(command: String): CommandChannel {
            if (!reachable) throw IOException("No channel")
            val toApp = PipedOutputStream()
            val appReads = PipedInputStream(toApp, 1 shl 16)
            val appWrites = PipedOutputStream()
            val requests = PipedInputStream(appWrites, 1 shl 16).bufferedReader()
            var open = true
            if (broken && how == Break.GONE || !installed) toApp.close()
            else Thread {
                runCatching {
                    while (true) {
                        val request = herdrJson.parseToJsonElement(requests.readLine() ?: break).jsonObject
                        val method = request.getValue("method").jsonPrimitive.content
                        val reply = answer(method, request["params"]?.jsonObject ?: JsonObject(emptyMap()))
                        if (method == breakAt && !broken) {
                            broken = true
                            asked.complete(Unit)
                            if (how != Break.SILENT) break
                        }
                        if (broken && how == Break.SILENT) continue
                        toApp.write("""{"jsonrpc":"2.0","id":${request["id"]},$reply}${"\n"}""".toByteArray())
                        toApp.flush()
                    }
                }
                runCatching { toApp.close() }
            }.apply { isDaemon = true }.start()
            return object : CommandChannel {
                override val stdin: OutputStream = appWrites
                override val stdout: InputStream = appReads
                override val stderr = (if (installed) "" else RemoteCommand.CORE_NOT_FOUND_MESSAGE).byteInputStream()
                override val isOpen get() = open
                override fun close() {
                    open = false
                    runCatching { appWrites.close() }
                    runCatching { appReads.close() }
                }
            }
        }

        @Synchronized private fun answer(method: String, params: JsonObject): String {
            if (method == refuses) return """"error":{"code":-32000,"message":"${refusal.second}","data":{"kind":"${refusal.first}"}}"""
            return """"result":""" + when (method) {
                "doc.get" ->
                    if (params["name"]?.jsonPrimitive?.content == CoreStructure.HERDR_APP_DOC) """{"version":$version,"value":$doc}"""
                    else """{"version":0,"value":null}"""
                "doc.set" -> {
                    if (params["name"]?.jsonPrimitive?.content == CoreStructure.HERDR_APP_DOC) {
                        doc = params.getValue("value").toString()
                        version++
                    }
                    """{"version":$version}"""
                }
                "terminal.run" -> """{"address":"${"t${terminals.size + 1}".also { terminals += it }}"}"""
                "terminal.list" -> """{"terminals":[${terminals.joinToString(",") { """{"address":"$it","state":"live"}""" }}]}"""
                "terminal.kill" -> "{}".also { terminals -= params.getValue("terminal").jsonPrimitive.content }
                else -> "{}"
            }
        }
    }

    private val creations = mapOf<String, suspend CoreSession.() -> Any>(
        "split" to { splitPane("t1", "right") },
        "new tab" to { createTab("sp1", "logs") },
        "new space" to { createSpace("docs", "/src/docs") },
    )

    private fun failure(core: Core, create: suspend CoreSession.() -> Any): Throwable = runBlocking {
        val session = CoreSession(core, "qa")
        try {
            checkNotNull(runCatching { session.create() }.exceptionOrNull()) { "It went through" }
        } finally {
            session.closeBounded()
        }
    }

    @Test(timeout = 30_000) fun aLostReplyLeavesItUnconfirmed() {
        for ((what, create) in creations + ("first terminal" to { newTerminal() })) {
            val core = Core(breakAt = "terminal.run")
            val error = failure(core, create)
            assertTrue("$what: $error", error is CreateUnconfirmedException)
            assertEquals(what, setOf("t1", "t2"), core.terminals)
        }
    }

    @Test(timeout = 30_000) fun aReplyThatNeverComesLeavesItUnconfirmed() {
        val core = Core(breakAt = "terminal.run", Core.Break.SILENT)
        val error = failure(core) { splitPane("t1", "right") }
        assertTrue("$error", error is CreateUnconfirmedException && error.cause is SocketTimeoutException)
        assertEquals(setOf("t1", "t2"), core.terminals)
    }

    @Test(timeout = 30_000) fun beforeItIsAskedForItJustFailed() {
        val core = Core(breakAt = "doc.get", Core.Break.SILENT)
        val error = failure(core) { splitPane("t1", "right") }
        assertTrue("$error", error is SocketTimeoutException)
        assertEquals(setOf("t1"), core.terminals)
    }

    @Test(timeout = 30_000) fun withoutAChannelItJustFailed() {
        val error = failure(Core(breakAt = null).apply { reachable = false }) { newTerminal() }
        assertEquals("No channel", error.message)
    }

    @Test(timeout = 30_000) fun withoutCoreThatIsWhatItSays() {
        val error = failure(Core(breakAt = null).apply { installed = false }) { newTerminal() }
        assertTrue("$error", error is HerdrNotFoundException)
    }

    @Test(timeout = 30_000) fun cancellingStaysACancellation(): Unit = runBlocking {
        for ((what, breakAt) in listOf("asked for" to "terminal.run", "being placed" to "doc.set")) {
            val core = Core(breakAt, Core.Break.SILENT)
            var ended: Throwable? = null
            val split = launch(Dispatchers.IO) {
                try { CoreSession(core, "qa").splitPane("t1", "right") } catch (e: Throwable) { ended = e; throw e }
            }
            core.asked.await()
            split.cancelAndJoin()
            assertTrue("$what: $ended", ended is CancellationException)
        }
    }

    @Test(timeout = 30_000) fun coresRefusalIsAFailure() {
        for ((what, create) in creations) {
            val error = failure(Core(breakAt = null).apply { refuses = "terminal.run" }, create)
            assertTrue("$what: $error", error is CoreRpcException)
        }
    }

    private fun refusedWith(kind: String, message: String) = failure(
        Core(breakAt = null).apply { refuses = "terminal.run"; refusal = kind to message },
    ) { newTerminal() }

    @Test(timeout = 30_000) fun anErrorThatCanFollowTheStartLeavesItUnconfirmed() {
        for ((kind, message) in listOf(
            "unavailable" to "cannot save terminals: disk full; the operation may already have completed",
            "unavailable" to "lost the line to box during the call",
            "internal" to "task failed",
            "spawn_failed" to "the holder did not answer",
        )) refusedWith(kind, message).let { assertTrue("$message: $it", it is CreateUnconfirmedException) }
    }

    @Test(timeout = 30_000) fun anErrorFromBeforeTheStartIsAFailure() {
        for ((kind, message) in listOf(
            "unavailable" to "the core is stopping",
            "unavailable" to "no holder: the holder disconnected before the terminal could start",
            "unavailable" to "this core has used every terminal id",
            "spawn_failed" to "No such file or directory",
            "name_taken" to "a live terminal is already named",
        )) refusedWith(kind, message).let { assertTrue("$message: $it", it is CoreRpcException) }
    }

    @Test(timeout = 30_000) fun oneTakenBackJustFailed() {
        for ((what, create) in creations) {
            val core = Core(breakAt = "doc.set")
            val error = failure(core, create)
            assertFalse("$what: $error", error is CreateUnconfirmedException)
            assertEquals(what, setOf("t1"), core.terminals)
        }
    }

    @Test(timeout = 30_000) fun oneThatCannotBeTakenBackIsUnconfirmed() {
        for ((what, create) in creations) {
            val core = Core(breakAt = "doc.set", Core.Break.GONE)
            val error = failure(core, create)
            assertTrue("$what: $error", error is CreateUnconfirmedException)
            assertEquals(what, setOf("t1", "t2"), core.terminals)
        }
    }
}
