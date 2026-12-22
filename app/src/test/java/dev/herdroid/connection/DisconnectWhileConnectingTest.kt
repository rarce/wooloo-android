package dev.herdroid.connection

import android.app.Application
import dev.herdroid.data.HostProfile
import dev.herdroid.data.HostRepository
import dev.herdroid.data.KnownHostsStore
import dev.herdroid.data.SecretStore
import dev.herdroid.data.SshKeyManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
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

    @Test(timeout = 20_000)
    fun aConnectionEndedWhileConnectingStaysIdle(): Unit = runBlocking {
        // Accepts and never sends its SSH banner, so the connection waits for it.
        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { server ->
            val context = RuntimeEnvironment.getApplication()
            val directory = temporary.newFolder()
            val secrets = SecretStore(context)
            val hosts = HostRepository(File(directory, "hosts.json"))
            hosts.upsert(HostProfile(id = "silent", hostname = "127.0.0.1", port = server.localPort, username = "test", keyId = "unused"))
            val manager = ConnectionManager(context, ConnectionDeps(
                hosts, SshKeyManager(File(directory, "keys.json"), secrets), secrets,
                KnownHostsStore(File(directory, "known-hosts.json")), Notifier(context),
            ))
            val connection = manager.connect("silent")!!
            try {
                withContext(Dispatchers.IO) { server.accept() }.use {
                    assertTrue(connection.status.value is ConnectionStatus.Connecting)
                    manager.disconnect("silent")
                    assertNull(manager.get("silent"))
                    // Long enough for the interrupted connect to fail.
                    delay(500)
                    assertEquals(ConnectionStatus.Idle, connection.status.value)
                }
            } finally { manager.disconnectAll() }
        }
    }
}
