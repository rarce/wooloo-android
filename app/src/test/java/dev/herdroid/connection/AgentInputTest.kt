package dev.herdroid.connection

import dev.herdroid.data.HostProfile
import dev.herdroid.data.HostRepository
import dev.herdroid.data.KnownHostsStore
import dev.herdroid.data.SecretStore
import dev.herdroid.data.SshKeyManager
import dev.herdroid.herdr.AgentAskingException
import dev.herdroid.herdr.CoreSession
import dev.herdroid.herdr.CreateUnconfirmedException
import dev.herdroid.herdr.HerdrApi
import dev.herdroid.herdr.HerdrApiException
import dev.herdroid.herdr.KeysNotSentException
import dev.herdroid.ssh.CommandChannel
import dev.herdroid.ssh.RemoteShell
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File

/** What a message and a key ask of each server. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class AgentInputTest {
    @get:Rule val temporary = TemporaryFolder()
    private val asked = ByteArrayOutputStream()

    private fun connection(): HerdrConnection {
        val context = RuntimeEnvironment.getApplication()
        val directory = temporary.newFolder()
        val secrets = SecretStore(context)
        return HerdrConnection(HostProfile(hostname = "example.invalid", username = "alice"), ConnectionDeps(
            HostRepository(File(directory, "hosts.json")), SshKeyManager(File(directory, "keys.json"), secrets), secrets,
            KnownHostsStore(File(directory, "known-hosts.json")), Notifier(context),
        ))
    }

    private fun answering(line: String) = answering((line + "\n").toByteArray())

    private fun answering(bytes: ByteArray) = object : CommandChannel {
        override val stdout = bytes.inputStream()
        override val stderr = byteArrayOf().inputStream()
        override val stdin = asked
        override val isOpen = true
        override fun close() = Unit
    }

    private fun core(line: String) = core((line + "\n").toByteArray())

    private fun core(bytes: ByteArray) = connection().also {
        val shell = object : RemoteShell {
            override val isConnected = true
            override fun close() = Unit
            override suspend fun exec(command: String) = answering(bytes)
        }
        @Suppress("UNCHECKED_CAST")
        (HerdrConnection::class.java.getDeclaredField("_core").apply { isAccessible = true }.get(it) as MutableStateFlow<CoreSession?>)
            .value = CoreSession(shell, "mobile")
    }

    private fun classic(line: String) = connection().also {
        HerdrConnection::class.java.getDeclaredField("api").apply { isAccessible = true }.set(it, HerdrApi({ answering(line) }, "default", null))
    }

    @Test fun keysGoAsTextOnClassic(): Unit = runBlocking {
        classic("""{"id":"1","result":{}}""").withPaneKeys("w1:p1") { it.press("\u001b", false) }
        assertTrue(asked.toString(), "pane.send_text" in asked.toString())
    }

    @Test fun keysAreAttachedForOnCore(): Unit = runBlocking {
        val refused = core("""{"jsonrpc":"2.0","id":1,"error":{"message":"no"}}""").withPaneKeys("t1") { error("not attached") }
        assertTrue("$refused", refused.exceptionOrNull() is KeysNotSentException)
        assertTrue(asked.toString(), "\"framed\":true" in asked.toString() && "terminal.send" !in asked.toString())
    }

    /** Whoever checks a key before it goes needs all that Core tells with the text. */
    @Test fun aLookAtCoreTellsTheAgentsState(): Unit = runBlocking {
        for (state in listOf("working", "blocked", "idle")) {
            val replies = ByteArrayOutputStream()
            DataOutputStream(replies).run {
                writeBytes("""{"id":1,"result":{"generation":1,"framed":true}}""" + "\n")
                for (reply in listOf(
                    """{"id":2,"result":{"channel":5,"terminal":{"cols":80,"rows":24,"turn":6}}}""",
                    """{"id":3,"result":{"text":"the screen"}}""",
                    """{"id":4,"result":{"cols":80,"rows":24,"turn":7,"status":{"state":"$state"}}}""",
                ).map { it.toByteArray() }) {
                    writeInt(0); writeByte(0); writeInt(Integer.reverseBytes(reply.size)); write(reply)
                }
            }
            var look: PaneLook? = null
            asked.reset()
            val used = core(replies.toByteArray()).withPaneKeys("t1") { keys -> keys.look!!(50).map { look = it } }
            assertTrue("$used", used.isSuccess)
            // However many rows the composer asks for, whatever the agent does: Core scrolls a full-screen program
            // to read its history.
            assertTrue(asked.toString(), "\"lines\":0" in asked.toString() && "\"lines\":50" !in asked.toString())
            assertEquals(state, listOf("the screen", 7L, state == "blocked", state == "working"), look!!.run { listOf(text, seq, blocked, working) })
        }
    }

    /** It may be there: the refresh shows it. */
    @Test fun aNewTerminalIsLookedForAlsoWhenUnconfirmed(): Unit = runBlocking {
        val connection = core(ByteArray(0))
        val created = connection.newTerminal()
        assertTrue("$created", created.exceptionOrNull() is CreateUnconfirmedException)
        val refreshes = HerdrConnection::class.java.getDeclaredField("refreshRequests").apply { isAccessible = true }.get(connection) as Channel<*>
        assertTrue(refreshes.tryReceive().isSuccess)
    }

    @Test fun aMessageRefusedForAQuestionSaysSo(): Unit = runBlocking {
        val refusals = listOf(
            core("""{"jsonrpc":"2.0","id":1,"error":{"code":-32000,"message":"t1 is blocked (permission)","data":{"kind":"blocked"}}}"""),
            classic("""{"id":"1","error":{"code":"agent_blocked","message":"agent w1:p1 is blocked and requires interactive input"}}"""),
        ).map { it.promptAgent("t1", "1. fix the test").exceptionOrNull() }
        assertEquals(List(2) { "The agent is waiting for an answer, so nothing was sent." }, refusals.map { it?.message })
        assertTrue(refusals.all { it is AgentAskingException })
        val other = classic("""{"id":"1","error":{"code":"not_found","message":"no such pane"}}""").promptAgent("t1", "hello").exceptionOrNull()
        assertTrue(other is HerdrApiException)
    }
}
