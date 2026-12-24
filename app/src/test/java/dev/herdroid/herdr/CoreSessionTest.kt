package dev.herdroid.herdr

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.produceIn
import dev.herdroid.ssh.CommandChannel
import dev.herdroid.ssh.RemoteShell
import dev.herdroid.ui.components.AgentKeyReplies
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.*
import org.junit.Test

class CoreSessionTest {
    private class Shell(private vararg val replies: String) : RemoteShell {
        var command = ""
        var execCount = 0
        val outputs = mutableListOf<ByteArrayOutputStream>()
        val closedFlags = mutableListOf<Boolean>()
        override val isConnected = true
        override fun close() = Unit
        override suspend fun exec(command: String): CommandChannel {
            this.command = command
            val idx = execCount++
            val out = ByteArrayOutputStream()
            outputs += out
            closedFlags += false
            val reply = replies.getOrElse(idx) { "" }
            val input = reply.byteInputStream()
            return object : CommandChannel {
                override val stdin = out
                override val stdout = input
                override val stderr = "".byteInputStream()
                override val isOpen get() = !closedFlags[idx]
                override fun close() { closedFlags[idx] = true }
            }
        }
    }

    /** Interactive JSON-RPC fake server over piped streams for testing multi-step CAS flows. */
    private class InteractiveShell(
        private val handler: (method: String, params: JsonObject, id: Int) -> String,
    ) : RemoteShell {
        var execCount = 0
        val recordedMethods = mutableListOf<String>()
        val closedChannels = mutableListOf<Boolean>()
        override val isConnected = true
        override fun close() = Unit
        override suspend fun exec(command: String): CommandChannel {
            val idx = execCount++
            closedChannels += false
            val toClientOut = PipedOutputStream()
            val toClientIn = PipedInputStream(toClientOut)
            val fromClientIn = PipedInputStream()
            val fromClientOut = PipedOutputStream(fromClientIn)
            Thread {
                val reader = fromClientIn.bufferedReader()
                while (true) {
                    val line = runCatching { reader.readLine() }.getOrNull() ?: break
                    val req = herdrJson.parseToJsonElement(line).jsonObject
                    val id = req["id"]!!.jsonPrimitive.content.toInt()
                    val method = req["method"]!!.jsonPrimitive.content
                    val params = req["params"]?.jsonObject ?: JsonObject(emptyMap())
                    recordedMethods += method
                    val response = handler(method, params, id)
                    try {
                        toClientOut.write((response + "\n").toByteArray())
                        toClientOut.flush()
                    } catch (_: Exception) {
                        break
                    }
                }
                runCatching { toClientOut.close() }
            }.apply { isDaemon = true }.start()
            return object : CommandChannel {
                override val stdin = fromClientOut
                override val stdout: InputStream = toClientIn
                override val stderr = "".byteInputStream()
                override val isOpen get() = !closedChannels[idx]
                override fun close() {
                    closedChannels[idx] = true
                    runCatching { fromClientOut.close() }
                    runCatching { toClientIn.close() }
                }
            }
        }
    }

    @Test fun listsTerminalsOnNamedCoreSessionAndReusesChannel() = runBlocking {
        val shell = Shell(
            """{"id":1,"result":{"terminals":[{"address":"t3"}]}}""" + "\n" +
                """{"id":2,"result":{"terminals":[{"address":"t4"}]}}""" + "\n",
        )
        val core = CoreSession(shell, "mobile")
        assertEquals(listOf("t3"), core.terminals())
        assertEquals(listOf("t4"), core.terminals())
        assertEquals(1, shell.execCount)
        assertFalse(shell.closedFlags[0])
        assertTrue(shell.command.contains("connect --session mobile"))
        assertFalse(shell.command.contains("remote-api-bridge"))
        val methods = shell.outputs[0].toString().trim().lines().map {
            herdrJson.parseToJsonElement(it).jsonObject["method"]!!.jsonPrimitive.content
        }
        assertEquals(listOf("terminal.list", "terminal.list"), methods)
        core.closeBounded()
        assertTrue(shell.closedFlags[0])
    }

    @Test fun refusesUnrelatedReplyAndReleasesChannel() = runBlocking {
        val shell = Shell("""{"id":99,"result":{"terminals":[]}}""")
        val core = CoreSession(shell, "mobile")
        assertTrue(runCatching { core.terminals() }.isFailure)
        assertTrue(shell.closedFlags[0])
    }

    @Test fun retriesOnceOnStaleEofForReadsButNeverForMutations() = runBlocking {
        val readShell = Shell(
            """{"id":1,"result":{"terminals":[{"address":"t1"}]}}""" + "\n",
            """{"id":1,"result":{"terminals":[{"address":"t2"}]}}""" + "\n",
        )
        val readCore = CoreSession(readShell, "mobile")
        assertEquals(listOf("t1"), readCore.terminals())
        // Second call gets EOF on the reused channel and transparently retries on a fresh channel.
        assertEquals(listOf("t2"), readCore.terminals())
        assertEquals(2, readShell.execCount)
        assertTrue(readShell.closedFlags[0])
        readCore.close()

        val sendShell = Shell(
            """{"id":1,"result":{"terminals":[{"address":"t1"}]}}""" + "\n",
            """{"id":1,"result":{}}""" + "\n",
        )
        val sendCore = CoreSession(sendShell, "mobile")
        assertEquals(listOf("t1"), sendCore.terminals())
        // Mutation fails on reused channel EOF and must NOT retry on a second channel.
        assertTrue(runCatching { sendCore.newTerminal() }.isFailure)
        assertEquals(1, sendShell.execCount)
        sendCore.closeBounded()
    }

    @Test fun readsOfficialDocumentsAndTerminalsOverSingleChannel() = runBlocking {
        val replies = listOf(
            """{"jsonrpc":"2.0","id":1,"result":{"version":4,"value":{"spaces":[{"id":"s1","name":"","folder":"/src/api","tabs":[{"id":"tab1","name":"Server","root":{"type":"block","content":{"terminal":"t1"}}}]}]}}}""",
            """{"jsonrpc":"2.0","id":2,"result":{"version":1,"value":{"schema":1,"crewSpaces":{"crew-a":"s1"}}}}""",
            """{"jsonrpc":"2.0","id":3,"result":{"terminals":[{"address":"t1","cols":100,"rows":30,"cwd":"/src/api","foreground":{"cwd":"/src/wooloo-mobile","argv":["nvim","README.md"]},"labels":{"herdr.pinned":"1"},"argv":["zsh"],"state":"live"}]}}""",
        ).joinToString("\n") + "\n"
        val shell = Shell(replies)
        val core = CoreSession(shell, "mobile")

        val arrangement = core.arrangement()
        core.closeBounded()

        assertEquals(1, shell.execCount)
        assertTrue(shell.closedFlags[0])
        val requests = shell.outputs[0].toString().trim().lines().map { herdrJson.parseToJsonElement(it).jsonObject }
        assertEquals(listOf("doc.get", "doc.get", "terminal.list"), requests.map { it["method"]?.jsonPrimitive?.content })
        assertEquals("herdr-app", requests[0]["params"]?.jsonObject?.get("name")?.jsonPrimitive?.content)
        assertEquals("wooloo-shared", requests[1]["params"]?.jsonObject?.get("name")?.jsonPrimitive?.content)

        assertEquals(1, arrangement.spaces.size)
        assertEquals("wooloo-mobile", arrangement.spaces[0].name)
        assertEquals("Server", arrangement.spaces[0].tabNameOf("t1"))
        assertEquals("/src/wooloo-mobile", arrangement.terminals[0].currentDirectory)
        assertEquals(listOf("nvim", "README.md"), arrangement.terminals[0].foregroundArgv)
        assertEquals(mapOf("herdr.pinned" to "1"), arrangement.terminals[0].labels)
        assertEquals(listOf("zsh"), arrangement.terminals[0].argv)
    }

    @Test fun arrangementDegradesGracefullyWhenDocumentsAreMissingOrErrored() = runBlocking {
        val replies = listOf(
            """{"jsonrpc":"2.0","id":1,"error":{"code":-32601,"message":"Method not found"}}""",
            """{"jsonrpc":"2.0","id":2,"result":{"version":0,"value":null}}""",
            """{"jsonrpc":"2.0","id":3,"result":{"terminals":[{"address":"t1","cwd":"/tmp/demo"}]}}""",
        ).joinToString("\n") + "\n"
        val shell = Shell(replies)
        val core = CoreSession(shell, "mobile")

        val arrangement = core.arrangement()
        core.closeBounded()

        assertEquals(listOf("unfiled"), arrangement.spaces.map { it.id })
        assertEquals("Unfiled", arrangement.spaces[0].name)
        assertEquals(listOf("t1"), arrangement.spaces[0].terminals)
        assertTrue(shell.closedFlags[0])
    }

    /**
     * The event stream as the test feeds it: [feed] appends lines, and [awaitDrained] returns once
     * the reader has consumed everything fed and is blocked waiting for more, i.e. has handled it.
     */
    private class FedEvents : InputStream() {
        private val lock = Object()
        private var data = ByteArray(0)
        private var position = 0
        private var waiting = false
        private var closed = false

        fun feed(vararg lines: String) = synchronized(lock) {
            data = data.copyOfRange(position, data.size) + lines.joinToString("") { it + "\n" }.toByteArray()
            position = 0
            lock.notifyAll()
        }

        fun awaitDrained(timeoutMs: Long = 5_000) = synchronized(lock) {
            val deadline = System.currentTimeMillis() + timeoutMs
            while (!(waiting && position >= data.size)) {
                val left = deadline - System.currentTimeMillis()
                if (left <= 0) throw AssertionError("The event reader never caught up")
                lock.wait(left)
            }
        }

        override fun read(): Int {
            val one = ByteArray(1)
            return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xFF
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int = synchronized(lock) {
            while (position >= data.size && !closed) {
                waiting = true
                lock.notifyAll()
                try { lock.wait() } catch (e: InterruptedException) {
                    throw java.io.InterruptedIOException("Event read interrupted")
                } finally { waiting = false }
            }
            if (position >= data.size) return -1
            val count = minOf(length, data.size - position)
            data.copyInto(buffer, offset, position, position + count)
            position += count
            count
        }

        override fun close() = synchronized(lock) {
            closed = true
            lock.notifyAll()
        }
    }

    @Test fun changesIgnoresHeartbeatsAndSizeEventsAndEmitsOnRealEvents() = runBlocking {
        val events = FedEvents()
        // Completed from the thread that closes the channel, awaited here: no shared plain field.
        val closed = CompletableDeferred<Unit>()
        val shell = object : RemoteShell {
            override val isConnected = true
            override fun close() = Unit
            override suspend fun exec(command: String): CommandChannel = object : CommandChannel {
                override val stdin = ByteArrayOutputStream()
                override val stdout: InputStream = events
                override val stderr = "".byteInputStream()
                override val isOpen get() = !closed.isCompleted
                override fun close() { closed.complete(Unit); events.close() }
            }
        }
        // Received straight from the conflated buffer: an emission is there before the reader blocks.
        val changes = CoreSession(shell, "mobile").changes().produceIn(this)
        try {
            events.feed("""{"jsonrpc":"2.0","id":1,"result":{"seq":1,"terminals":[]}}""")
            assertEquals(Unit, withTimeout(5_000) { changes.receive() }) // on subscribe

            events.feed("""{"jsonrpc":"2.0","method":"event","params":{"seq":2}}""")
            events.feed("""{"jsonrpc":"2.0","method":"event","params":{"seq":3,"type":"size","terminal":"t1","data":{"cols":90,"rows":30}}}""")
            // Off this thread: the flow resumes here between reads.
            withContext(Dispatchers.IO) { events.awaitDrained() }
            assertTrue("A heartbeat or size event emitted", changes.tryReceive().isFailure)

            events.feed("""{"jsonrpc":"2.0","method":"event","params":{"seq":4,"type":"doc","name":"herdr-app"}}""")
            assertEquals(Unit, withTimeout(5_000) { changes.receive() })
            events.feed("""{"jsonrpc":"2.0","method":"event","params":{"seq":5,"type":"status","terminal":"t1"}}""")
            assertEquals(Unit, withTimeout(5_000) { changes.receive() })
        } finally {
            changes.cancel()
        }
        withTimeout(5_000) { closed.await() }
    }

    @Test fun changesThrowsOnSilenceTimeout() = runBlocking {
        val toClientOut = PipedOutputStream()
        val toClientIn = PipedInputStream(toClientOut)
        val shell = object : RemoteShell {
            override val isConnected = true
            override fun close() = Unit
            override suspend fun exec(command: String): CommandChannel {
                val out = ByteArrayOutputStream()
                return object : CommandChannel {
                    override val stdin = out
                    override val stdout: InputStream = toClientIn
                    override val stderr = "".byteInputStream()
                    override val isOpen = true
                    override fun close() {
                        runCatching { toClientIn.close() }
                        runCatching { toClientOut.close() }
                    }
                }
            }
        }
        toClientOut.write("""{"jsonrpc":"2.0","id":1,"result":{"seq":1,"terminals":[]}}""".plus("\n").toByteArray())
        toClientOut.flush()
        val err = runCatching {
            CoreSession(shell, "mobile").changes(silenceTimeoutMs = 150).toList()
        }.exceptionOrNull()
        assertNotNull(err)
        assertTrue(err!!.message!!.contains("timed out"))
    }

    @Test fun parsesStatusTurnAndCoreVersion() = runBlocking {
        val helloShell = Shell("""{"jsonrpc":"2.0","id":1,"result":{"version":"0.1.23","generation":1,"framed":true}}""")
        val helloCore = CoreSession(helloShell, "mobile")
        assertEquals("0.1.23", helloCore.version())
        helloCore.closeBounded()
        assertTrue(helloShell.closedFlags[0])

        val replies = listOf(
            """{"jsonrpc":"2.0","id":1,"result":{"version":0,"value":null}}""",
            """{"jsonrpc":"2.0","id":2,"result":{"version":0,"value":null}}""",
            """{"jsonrpc":"2.0","id":3,"result":{"terminals":[{"address":"t1","status":{"state":"working","app":"claude-code","msg":"Running tests"},"turn":9},{"address":"t2","status":"blocked","agent":"codex","turn":4}]}}""",
        ).joinToString("\n") + "\n"
        val shell = Shell(replies)
        val core = CoreSession(shell, "mobile")
        val arrangement = core.arrangement()
        core.closeBounded()
        assertEquals(CoreSession.Status("working", app = "claude-code", msg = "Running tests"), arrangement.terminals[0].status)
        assertEquals(9L, arrangement.terminals[0].turn)
        assertEquals(CoreSession.Status("blocked", app = "codex"), arrangement.terminals[1].status)
        assertEquals(4L, arrangement.terminals[1].turn)
    }

    @Test fun markSeenRaisesSeenLabelOnlyWhenTurnIncreased() = runBlocking {
        val labelsSent = mutableListOf<String>()
        val shell = InteractiveShell { method, params, id ->
            when (method) {
                "terminal.list" ->
                    """{"jsonrpc":"2.0","id":$id,"result":{"terminals":[{"address":"t1","turn":5,"labels":{"herdr.seen":"3"}},{"address":"t2","turn":2,"labels":{"herdr.seen":"2"}}]}}"""
                "terminal.label" -> {
                    labelsSent += params["labels"]!!.jsonObject["herdr.seen"]!!.jsonPrimitive.content
                    """{"jsonrpc":"2.0","id":$id,"result":{}}"""
                }
                else -> error("unexpected $method")
            }
        }
        val core = CoreSession(shell, "mobile")
        assertTrue(core.markSeen("t1"))
        assertFalse(core.markSeen("t2"))
        assertEquals(listOf("5"), labelsSent)
        core.close()
    }

    @Test fun casWriteFlowCreateSplitRenameAndCloseSpace() = runBlocking {
        var appDoc = """{"spaces":[]}"""
        var appVersion = 1
        var metaDoc = """{"schema":1}"""
        var metaVersion = 1
        var nextTerm = 1
        val terminals = linkedMapOf<String, String>()
        val killed = mutableListOf<String>()
        var injectConflictOnce = true

        val shell = InteractiveShell { method, params, id ->
            when (method) {
                "doc.get" -> {
                    val name = params["name"]!!.jsonPrimitive.content
                    if (name == CoreStructure.HERDR_APP_DOC) {
                        """{"jsonrpc":"2.0","id":$id,"result":{"version":$appVersion,"value":$appDoc}}"""
                    } else {
                        """{"jsonrpc":"2.0","id":$id,"result":{"version":$metaVersion,"value":$metaDoc}}"""
                    }
                }
                "doc.set" -> {
                    val name = params["name"]!!.jsonPrimitive.content
                    val ver = params["version"]!!.jsonPrimitive.content.toInt()
                    if (name == CoreStructure.HERDR_APP_DOC && injectConflictOnce) {
                        injectConflictOnce = false
                        """{"jsonrpc":"2.0","id":$id,"error":{"code":-32000,"message":"conflict","data":{"kind":"conflict"}}}"""
                    } else if (name == CoreStructure.HERDR_APP_DOC && ver == appVersion) {
                        appDoc = params["value"]!!.toString()
                        appVersion++
                        """{"jsonrpc":"2.0","id":$id,"result":{"version":$appVersion}}"""
                    } else if (name == CoreStructure.WOOLOO_SHARED_DOC && ver == metaVersion) {
                        metaDoc = params["value"]!!.toString()
                        metaVersion++
                        """{"jsonrpc":"2.0","id":$id,"result":{"version":$metaVersion}}"""
                    } else {
                        """{"jsonrpc":"2.0","id":$id,"error":{"code":-32000,"message":"conflict","data":{"kind":"conflict"}}}"""
                    }
                }
                "terminal.run" -> {
                    val addr = "t${nextTerm++}"
                    terminals[addr] = params["labels"]?.toString() ?: "{}"
                    """{"jsonrpc":"2.0","id":$id,"result":{"address":"$addr"}}"""
                }
                "terminal.list" -> {
                    val items = terminals.keys.joinToString(",") { addr ->
                        """{"address":"$addr","cols":80,"rows":24,"cwd":"/src/api","state":"live"}"""
                    }
                    """{"jsonrpc":"2.0","id":$id,"result":{"terminals":[$items]}}"""
                }
                "terminal.label" -> """{"jsonrpc":"2.0","id":$id,"result":{}}"""
                "terminal.kill" -> {
                    val addr = params["terminal"]!!.jsonPrimitive.content
                    killed += addr
                    terminals.remove(addr)
                    """{"jsonrpc":"2.0","id":$id,"result":{}}"""
                }
                else -> """{"jsonrpc":"2.0","id":$id,"result":{}}"""
            }
        }

        val core = CoreSession(shell, "mobile")
        // Create automatic Space (empty name -> name="") with conflict retry!
        val spaceId = core.createSpace(name = "", cwd = "/src/api")
        assertTrue(spaceId.startsWith("sp"))
        assertEquals(2, appVersion) // initial 1 -> bumped once after retry succeeded

        // Split t1 right -> t2
        val splitAddr = core.splitPane("t1", "right")
        assertEquals("t2", splitAddr)

        // Rename Space to custom, then empty back to automatic
        core.renameSpace(spaceId, "Backend")
        assertEquals("Backend", core.arrangement().spaces.single().name)
        core.renameSpace(spaceId, "")
        assertTrue(core.arrangement().spaces.single().automaticName)

        // Rename Tab and Pane
        val tabId = core.arrangement().spaces.single().tabs.single().id
        core.renameTab(tabId, "Editor")
        assertEquals("Editor", core.arrangement().spaces.single().tabs.single().name)
        core.renamePane("t1", "Lead")
        assertEquals("Lead", core.arrangement().paneTitles["t1"])

        // Create second tab and close it
        val tab2Term = core.createTab(spaceId, "Logs")
        assertEquals("t3", tab2Term)
        val tab2Id = core.arrangement().spaces.single().tabs[1].id
        core.closeTab(tab2Id)
        assertEquals(listOf("t3"), killed)

        // Close whole Space -> kills remaining terminals
        core.closeSpace(spaceId)
        assertEquals(listOf("t3", "t1", "t2"), killed)
        core.close()
    }

    @Test fun createTabKillsOrphanShellIfSpaceClosedAndClosePaneRefusesUncLosable() = runBlocking {
        val killed = mutableListOf<String>()
        val doc = """{"spaces":[{"id":"sp1","name":"s","tabs":[{"id":"tb1","root":{"type":"block","closable":false,"content":{"terminal":"t1"}}}]}]}"""
        var phase = 0
        val shell = InteractiveShell { method, params, id ->
            when (method) {
                "doc.get" -> {
                    val name = params["name"]!!.jsonPrimitive.content
                    if (name == CoreStructure.HERDR_APP_DOC) {
                        val value = if (phase >= 1) """{"spaces":[]}""" else doc
                        """{"jsonrpc":"2.0","id":$id,"result":{"version":1,"value":$value}}"""
                    } else {
                        """{"jsonrpc":"2.0","id":$id,"result":{"version":0,"value":null}}"""
                    }
                }
                "terminal.list" -> """{"jsonrpc":"2.0","id":$id,"result":{"terminals":[{"address":"t1","state":"live"}]}}"""
                "terminal.run" -> {
                    phase = 1 // Space disappears before mutateShared runs!
                    """{"jsonrpc":"2.0","id":$id,"result":{"address":"t-orphan"}}"""
                }
                "terminal.kill" -> {
                    killed += params["terminal"]!!.jsonPrimitive.content
                    """{"jsonrpc":"2.0","id":$id,"result":{}}"""
                }
                else -> """{"jsonrpc":"2.0","id":$id,"result":{}}"""
            }
        }
        val core = CoreSession(shell, "mobile")

        val closableErr = runCatching { core.closePane("t1") }.exceptionOrNull()
        assertTrue(closableErr is CoreLayoutRefusalException)

        val closedErr = runCatching { core.createTab("sp1", "tab") }.exceptionOrNull()
        assertTrue(closedErr is CoreLayoutRefusalException)
        assertEquals(listOf("t-orphan"), killed)
        core.closeBounded()
    }

    /** terminal.send pastes and presses Enter: with it Esc submitted what was typed on the machine. */
    @Test fun keysArePressedByNameAndNeverPasted() = runBlocking {
        val asked = mutableListOf<String>()
        val shell = InteractiveShell { _, params, id -> asked += params.toString(); """{"jsonrpc":"2.0","id":$id,"result":{"status":"blocked","turn":1}}""" }
        val core = CoreSession(shell, "mobile")
        val up = "\u001b[A"
        val down = "\u001b[B"
        val expected = AgentKeyReplies.map { it.input }.zip(listOf("enter", "y", "n", "esc", "shift+tab", "ctrl+c").map { listOf(it) }) +
            listOf("1" to listOf("1"), "9" to listOf("9"), "${up}2" to listOf("up", "2"),
                "$down$down\r" to listOf("down", "down", "enter"), "$up$up\r" to listOf("up", "up", "enter"))
        for ((input, keys) in expected) {
            core.press("t1", input)
            assertEquals("""{"terminal":"t1","keys":[${keys.joinToString(",") { "\"$it\"" }}]}""", asked.last())
        }
        assertEquals(List(expected.size) { "terminal.keys" }, shell.recordedMethods)
        assertTrue("each closes its channel", shell.closedChannels.all { it })
    }

    @Test fun whatIsNotOnlyKeysIsNotSent() = runBlocking {
        val shell = InteractiveShell { _, _, id -> """{"jsonrpc":"2.0","id":$id,"result":{}}""" }
        val core = CoreSession(shell, "mobile")
        // A menu takes the 1 of 10 as its answer.
        for (input in listOf("10", "\u001b[A12", "", "clear\u0000", "\u001b[C")) {
            assertTrue(input, runCatching { core.press("t1", input) }.exceptionOrNull() is KeysNotSentException)
        }
        assertEquals(0, shell.execCount)
    }

    @Test fun refusedKeysAreNotSentInAnotherWay() = runBlocking {
        var error = "unknown_method"
        val shell = InteractiveShell { _, _, id -> """{"jsonrpc":"2.0","id":$id,"error":{"code":-32601,"message":"no t9","data":{"kind":"$error"}}}""" }
        val core = CoreSession(shell, "mobile")
        val old = runCatching { core.press("t9", "\r") }.exceptionOrNull()
        assertTrue(old is KeysNotSentException && "terminal" in old.message!!)
        error = "not_found"
        assertEquals("no t9", runCatching { core.press("t9", "\r") }.exceptionOrNull()?.message)
        assertEquals(listOf("terminal.keys", "terminal.keys"), shell.recordedMethods)
    }

    @Test fun aLostReplyToKeysIsUnconfirmedAndNotRetried() = runBlocking {
        val shell = InteractiveShell { _, _, _ -> "" }
        val lost = runCatching { CoreSession(shell, "mobile").press("t1", "1") }.exceptionOrNull()
        assertTrue("$lost", lost!!.message!!.startsWith("Delivery unconfirmed"))
        assertEquals(listOf("terminal.keys"), shell.recordedMethods)
        // Not even asked for.
        val offline = object : RemoteShell {
            override val isConnected = false
            override fun close() = Unit
            override suspend fun exec(command: String): CommandChannel = throw IOException("offline")
        }
        assertEquals("offline", runCatching { CoreSession(offline, "mobile").press("t1", "1") }.exceptionOrNull()?.message)
    }

    @Test fun sendDoesNotBlockConcurrentTerminalsOnRpcMutex() = runBlocking {
        val sendStarted = CountDownLatch(1)
        val releaseSend = CountDownLatch(1)
        val shell = InteractiveShell { method, _, id ->
            when (method) {
                "terminal.send" -> {
                    sendStarted.countDown()
                    releaseSend.await(5, TimeUnit.SECONDS)
                    """{"jsonrpc":"2.0","id":$id,"result":{}}"""
                }
                "terminal.list" -> """{"jsonrpc":"2.0","id":$id,"result":{"terminals":[{"address":"t1"}]}}"""
                else -> """{"jsonrpc":"2.0","id":$id,"result":{}}"""
            }
        }
        val core = CoreSession(shell, "mobile")
        val sending = launch(Dispatchers.IO) { core.send("t1", "hello") }
        assertTrue(sendStarted.await(5, TimeUnit.SECONDS))
        val listed = withTimeout(2_000) { core.terminals() }
        assertEquals(listOf("t1"), listed)
        releaseSend.countDown()
        sending.join()
        core.closeBounded()
    }

    @Test fun closesRemotelyClosedCachedRpcChannelBeforeOpeningReplacement() = runBlocking {
        var openChannel0 = true
        val closedFlags = mutableListOf<Boolean>()
        var execCount = 0
        val replies = listOf(
            """{"id":1,"result":{"terminals":[{"address":"t1"}]}}""" + "\n",
            """{"id":1,"result":{"terminals":[{"address":"t2"}]}}""" + "\n",
        )
        val shell = object : RemoteShell {
            override val isConnected = true
            override fun close() = Unit
            override suspend fun exec(command: String): CommandChannel {
                val idx = execCount++
                closedFlags += false
                val input = replies[idx].byteInputStream()
                return object : CommandChannel {
                    override val stdin = ByteArrayOutputStream()
                    override val stdout = input
                    override val stderr = "".byteInputStream()
                    override val isOpen get() = if (idx == 0) openChannel0 && !closedFlags[idx] else !closedFlags[idx]
                    override fun close() { closedFlags[idx] = true }
                }
            }
        }
        val core = CoreSession(shell, "mobile")
        assertEquals(listOf("t1"), core.terminals())
        openChannel0 = false
        assertEquals(listOf("t2"), core.terminals())
        assertEquals(2, execCount)
        assertTrue(closedFlags[0])
        core.closeBounded()
    }

    @Test fun coreNotFoundStderrThrowsHerdrNotFoundException() = runBlocking {
        val stderrMessages = listOf(RemoteCommand.CORE_NOT_FOUND_MESSAGE + "\n", "")
        var idx = 0
        val shell = object : RemoteShell {
            override val isConnected = true
            override fun close() = Unit
            override suspend fun exec(command: String): CommandChannel {
                val err = stderrMessages[idx++]
                return object : CommandChannel {
                    override val stdin = ByteArrayOutputStream()
                    override val stdout = "".byteInputStream()
                    override val stderr = err.byteInputStream()
                    override val isOpen = true
                    override fun close() = Unit
                }
            }
        }
        val core = CoreSession(shell, "mobile")
        val missingErr = runCatching { core.terminals() }.exceptionOrNull()
        assertTrue(missingErr is HerdrNotFoundException)
        val plainEof = runCatching { core.terminals() }.exceptionOrNull()
        assertTrue(plainEof is IOException)
        core.closeBounded()
    }

    @Test fun closeTabConflictRetryDoesNotKillTerminalMovedElsewhere() = runBlocking {
        val killed = mutableListOf<String>()
        var appVersion = 1
        var appDoc = """{"spaces":[{"id":"sp1","name":"Work","tabs":[{"id":"tb1","root":{"type":"block","content":{"terminal":"t1"}}},{"id":"tb2","root":{"type":"block","content":{"terminal":"t2"}}}]}]}"""
        var conflictedOnce = false
        val shell = InteractiveShell { method, params, id ->
            when (method) {
                "doc.get" -> {
                    val name = params["name"]!!.jsonPrimitive.content
                    if (name == CoreStructure.HERDR_APP_DOC) {
                        """{"jsonrpc":"2.0","id":$id,"result":{"version":$appVersion,"value":$appDoc}}"""
                    } else {
                        """{"jsonrpc":"2.0","id":$id,"result":{"version":0,"value":null}}"""
                    }
                }
                "doc.set" -> {
                    if (!conflictedOnce) {
                        conflictedOnce = true
                        // Simulate another client moving t1 into tb2 and dropping tb1 before our retry.
                        appVersion = 2
                        appDoc = """{"spaces":[{"id":"sp1","name":"Work","tabs":[{"id":"tb2","root":{"type":"row","children":[{"type":"block","content":{"terminal":"t2"}},{"type":"block","content":{"terminal":"t1"}}]}}]}]}"""
                        """{"jsonrpc":"2.0","id":$id,"error":{"code":-32000,"message":"conflict","data":{"kind":"conflict"}}}"""
                    } else {
                        appDoc = params["value"]!!.toString()
                        appVersion++
                        """{"jsonrpc":"2.0","id":$id,"result":{"version":$appVersion}}"""
                    }
                }
                "terminal.list" -> """{"jsonrpc":"2.0","id":$id,"result":{"terminals":[{"address":"t1","state":"live"},{"address":"t2","state":"live"}]}}"""
                "terminal.kill" -> {
                    killed += params["terminal"]!!.jsonPrimitive.content
                    """{"jsonrpc":"2.0","id":$id,"result":{}}"""
                }
                else -> """{"jsonrpc":"2.0","id":$id,"result":{}}"""
            }
        }
        val core = CoreSession(shell, "mobile")
        core.closeTab("tb1")
        assertTrue(killed.isEmpty())
        core.closeBounded()
    }
}
