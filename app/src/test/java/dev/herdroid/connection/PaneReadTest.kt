package dev.herdroid.connection

import dev.herdroid.data.HostProfile
import dev.herdroid.data.HostRepository
import dev.herdroid.data.KnownHostsStore
import dev.herdroid.data.SecretStore
import dev.herdroid.data.SshKeyManager
import dev.herdroid.herdr.CoreSession
import dev.herdroid.herdr.HerdrApi
import dev.herdroid.ssh.CommandChannel
import dev.herdroid.ssh.RemoteShell
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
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
import java.io.File

/** The app never scrolls a program to read it: Core reads a full-screen one's history by scrolling it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class PaneReadTest {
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

    private fun core(bytes: ByteArray, opening: Long = 0) = connection().also {
        val shell = object : RemoteShell {
            override val isConnected = true
            override fun close() = Unit
            override suspend fun exec(command: String): CommandChannel { kotlinx.coroutines.delay(opening); return answering(bytes) }
        }
        @Suppress("UNCHECKED_CAST")
        (HerdrConnection::class.java.getDeclaredField("_core").apply { isAccessible = true }.get(it) as MutableStateFlow<CoreSession?>)
            .value = CoreSession(shell, "mobile")
    }

    private fun classic(line: String) = connection().also {
        HerdrConnection::class.java.getDeclaredField("api").apply { isAccessible = true }.set(it, HerdrApi({ answering(line) }, "default", null))
    }

    private val reply = """{"jsonrpc":"2.0","id":1,"result":{"text":"a\nb","complete":true,"how":"history"}}"""

    @Test fun coreIsAskedForHistoryOnlyOnAKnownPrimaryScreen(): Unit = runBlocking {
        val read = core(reply).readPaneText("t1", 2000) { true }.getOrThrow()
        assertTrue(asked.toString(), "\"lines\":2000" in asked.toString())
        assertEquals(PaneText("a\nb", 2000, complete = true, how = "history", core = true), read)
    }

    @Test fun anythingElseGetsTheScreenAlone(): Unit = runBlocking {
        core(reply).readPaneText("t1", 2000) { false }.getOrThrow()
        assertTrue(asked.toString(), "\"lines\":0" in asked.toString())
        asked.reset()
        // Callers that know nothing of the screen: the message sheet's question reading, among others.
        core(reply).readPane("t1", 24).getOrThrow()
        assertTrue(asked.toString(), "\"lines\":0" in asked.toString())
    }

    /** What the pane shows is asked right before the read goes out, not before the channel to Core is open. */
    @Test fun aProgramGoingFullScreenWhileTheChannelOpensIsReadWithoutHistory(): Unit = runBlocking {
        val connection = core((reply + "\n").toByteArray(), opening = 1_500)
        val primary = java.util.concurrent.atomic.AtomicBoolean(true)
        val read = async { connection.readPaneText("t1", 2000) { primary.get() }.getOrThrow() }
        delay(500)
        primary.set(false)
        assertEquals(0, read.await().asked)
        assertTrue(asked.toString(), "\"lines\":0" in asked.toString() && "\"lines\":2000" !in asked.toString())
    }

    @Test fun whatCoreSaysOfTheScreenIsKept(): Unit = runBlocking {
        val read = core("""{"jsonrpc":"2.0","id":1,"result":{"text":"s","complete":false,"how":"screen","why":"working"}}""")
            .readPaneText("t1", 400) { true }.getOrThrow()
        assertEquals(listOf(false, "screen", "working"), listOf(read.complete, read.how, read.why))
    }

    @Test fun classicReadsWhatItIsAskedFor(): Unit = runBlocking {
        val read = classic("""{"id":"1","result":{"read":{"text":"x"}}}""").readPaneText("w1:p1", 400) { false }.getOrThrow()
        assertTrue(asked.toString(), "\"lines\":400" in asked.toString())
        assertEquals(PaneText("x", 400), read)
    }
}
