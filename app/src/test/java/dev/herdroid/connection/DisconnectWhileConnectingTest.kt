package dev.herdroid.connection

import android.app.Application
import dev.herdroid.data.AuthMethod
import dev.herdroid.data.HostProfile
import dev.herdroid.data.HostRepository
import dev.herdroid.data.KnownHostsStore
import dev.herdroid.data.SecretStore
import dev.herdroid.data.SshKeyManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class DisconnectWhileConnectingTest {
    @get:Rule val temporary = TemporaryFolder()

    private fun manager(profile: HostProfile): ConnectionManager {
        val context = RuntimeEnvironment.getApplication()
        val directory = temporary.newFolder()
        val secrets = SecretStore(context)
        val hosts = HostRepository(File(directory, "hosts.json")).apply { upsert(profile) }
        return ConnectionManager(context, ConnectionDeps(
            hosts, SshKeyManager(File(directory, "keys.json"), secrets), secrets,
            KnownHostsStore(File(directory, "known-hosts.json")), Notifier(context),
        ))
    }

    /** Disconnects, then waits long enough for what was interrupted to fail. */
    private suspend fun assertStaysIdle(manager: ConnectionManager, connection: HerdrConnection) {
        manager.disconnect(connection.profile.id)
        assertNull(manager.get(connection.profile.id))
        delay(500)
        assertEquals(ConnectionStatus.Idle, connection.status.value)
        assertNull(connection.prompt.value)
    }

    @Test(timeout = 20_000)
    fun aConnectionEndedWhileConnectingStaysIdle(): Unit = runBlocking {
        // Accepts and never sends its SSH banner, so the connection waits for it.
        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { server ->
            val manager = manager(HostProfile(id = "silent", hostname = "127.0.0.1", port = server.localPort,
                username = "test", keyId = "unused"))
            val connection = manager.connect("silent")!!
            try {
                withContext(Dispatchers.IO) { server.accept() }.use {
                    assertTrue(connection.status.value is ConnectionStatus.Connecting)
                    assertStaysIdle(manager, connection)
                }
            } finally { manager.disconnectAll() }
        }
    }

    @Test(timeout = 20_000)
    fun aConnectionEndedWhileAskingForThePasswordStaysIdle(): Unit = runBlocking {
        // Asked before anything is opened, so nothing listens at this address.
        val manager = manager(HostProfile(id = "asks", hostname = "127.0.0.1", port = 1, username = "test",
            auth = AuthMethod.PASSWORD))
        val connection = manager.connect("asks")!!
        try {
            assertTrue(withTimeout(10_000) { connection.prompt.first { it != null } } is UserPrompt.Password)
            assertStaysIdle(manager, connection)
        } finally { manager.disconnectAll() }
    }
}
