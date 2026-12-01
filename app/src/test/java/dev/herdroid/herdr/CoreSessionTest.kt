package dev.herdroid.herdr

import dev.herdroid.ssh.CommandChannel
import dev.herdroid.ssh.RemoteShell
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

class CoreSessionTest {
    private class Shell(reply: String) : RemoteShell {
        var command = ""
        val output = ByteArrayOutputStream()
        var channelClosed = false
        val response = reply.byteInputStream()
        override val isConnected = true
        override fun close() = Unit
        override suspend fun exec(command: String): CommandChannel {
            this.command = command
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
}
