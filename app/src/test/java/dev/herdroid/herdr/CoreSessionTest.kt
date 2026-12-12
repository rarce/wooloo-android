package dev.herdroid.herdr

import dev.herdroid.ssh.CommandChannel
import dev.herdroid.ssh.RemoteShell
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.*
import org.junit.Test

class CoreSessionTest {
    private class Shell(reply: String) : RemoteShell {
        var command = ""
        var execCount = 0
        val output = ByteArrayOutputStream()
        var channelClosed = false
        val response = reply.byteInputStream()
        override val isConnected = true
        override fun close() = Unit
        override suspend fun exec(command: String): CommandChannel {
            this.command = command
            execCount++
            return object : CommandChannel {
                override val stdin = output
                override val stdout = response
                override val stderr = "".byteInputStream()
                override val isOpen get() = !channelClosed
                override fun close() { channelClosed = true }
            }
        }
    }

    @Test fun listsTerminalsOnNamedCoreSession() = runBlocking {
        val shell = Shell("""{"id":1,"result":{"terminals":[{"address":"t3"}]}}""")
        assertEquals(listOf("t3"), CoreSession(shell, "mobile").terminals())
        assertTrue(shell.command.contains("connect --session mobile"))
        assertFalse(shell.command.contains("remote-api-bridge"))
        assertEquals("terminal.list", herdrJson.parseToJsonElement(shell.output.toString()).jsonObject["method"].toString().trim('"'))
        assertTrue(shell.channelClosed)
    }

    @Test fun refusesUnrelatedReplyAndReleasesChannel() = runBlocking {
        val shell = Shell("""{"id":2,"result":{"terminals":[]}}""")
        assertTrue(runCatching { CoreSession(shell, "mobile").terminals() }.isFailure)
        assertTrue(shell.channelClosed)
    }

    @Test fun readsOfficialDocumentsAndTerminalsOverSingleChannel() = runBlocking {
        val replies = listOf(
            """{"jsonrpc":"2.0","id":1,"result":{"version":4,"value":{"spaces":[{"id":"s1","name":"","folder":"/src/api","tabs":[{"id":"tab1","name":"Server","root":{"type":"block","content":{"terminal":"t1"}}}]}]}}}""",
            """{"jsonrpc":"2.0","id":2,"result":{"version":1,"value":{"schema":1,"crewSpaces":{"crew-a":"s1"}}}}""",
            """{"jsonrpc":"2.0","id":3,"result":{"terminals":[{"address":"t1","cols":100,"rows":30,"cwd":"/src/api","foreground":{"cwd":"/src/wooloo-mobile"},"labels":{"herdr.pinned":"1"},"argv":["zsh"],"state":"live"}]}}""",
        ).joinToString("\n") + "\n"
        val shell = Shell(replies)

        val arrangement = CoreSession(shell, "mobile").arrangement()

        assertEquals(1, shell.execCount)
        assertTrue(shell.channelClosed)
        val requests = shell.output.toString().trim().lines().map { herdrJson.parseToJsonElement(it).jsonObject }
        assertEquals(listOf("doc.get", "doc.get", "terminal.list"), requests.map { it["method"]?.jsonPrimitive?.content })
        assertEquals("herdr-app", requests[0]["params"]?.jsonObject?.get("name")?.jsonPrimitive?.content)
        assertEquals("wooloo-shared", requests[1]["params"]?.jsonObject?.get("name")?.jsonPrimitive?.content)

        assertEquals(1, arrangement.spaces.size)
        assertEquals("wooloo-mobile", arrangement.spaces[0].name)
        assertEquals("Server", arrangement.spaces[0].tabNameOf("t1"))
        assertEquals("/src/wooloo-mobile", arrangement.terminals[0].currentDirectory)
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

        val arrangement = CoreSession(shell, "mobile").arrangement()

        assertEquals(listOf("unfiled"), arrangement.spaces.map { it.id })
        assertEquals("Unfiled", arrangement.spaces[0].name)
        assertEquals(listOf("t1"), arrangement.spaces[0].terminals)
        assertTrue(shell.channelClosed)
    }

    @Test fun changesIgnoresHeartbeatsAndEmitsOnRealEvents() = runBlocking {
        val stream = listOf(
            """{"jsonrpc":"2.0","id":1,"result":{"seq":1,"terminals":[]}}""",
            """{"jsonrpc":"2.0","method":"event","params":{"seq":2}}""",
            """{"jsonrpc":"2.0","method":"event","params":{"seq":3,"type":"doc","name":"herdr-app"}}""",
            """{"jsonrpc":"2.0","method":"event","params":{"seq":4}}""",
            """{"jsonrpc":"2.0","method":"event","params":{"seq":5,"type":"size","terminal":"t1","data":{"cols":90,"rows":30}}}""",
        ).joinToString("\n") + "\n"
        val shell = Shell(stream)

        // Initial emission on subscribe + doc + size (2 heartbeats skipped) = 3 emissions.
        val emissions = CoreSession(shell, "mobile").changes().take(3).toList()
        assertEquals(3, emissions.size)
        assertTrue(shell.channelClosed)
    }

    @Test fun parsesStatusTurnAndCoreVersion() = runBlocking {
        val helloShell = Shell("""{"jsonrpc":"2.0","id":1,"result":{"version":"0.1.23","generation":1,"framed":true}}""")
        assertEquals("0.1.23", CoreSession(helloShell, "mobile").version())
        assertTrue(helloShell.channelClosed)

        val replies = listOf(
            """{"jsonrpc":"2.0","id":1,"result":{"version":0,"value":null}}""",
            """{"jsonrpc":"2.0","id":2,"result":{"version":0,"value":null}}""",
            """{"jsonrpc":"2.0","id":3,"result":{"terminals":[{"address":"t1","status":{"state":"working","app":"claude-code","msg":"Running tests"},"turn":9},{"address":"t2","status":"blocked","agent":"codex","turn":4}]}}""",
        ).joinToString("\n") + "\n"
        val shell = Shell(replies)
        val arrangement = CoreSession(shell, "mobile").arrangement()
        assertEquals(CoreSession.Status("working", app = "claude-code", msg = "Running tests"), arrangement.terminals[0].status)
        assertEquals(9L, arrangement.terminals[0].turn)
        assertEquals(CoreSession.Status("blocked", app = "codex"), arrangement.terminals[1].status)
        assertEquals(4L, arrangement.terminals[1].turn)
    }
}
