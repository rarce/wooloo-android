package dev.herdroid.ssh

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import net.schmizz.sshj.SSHClient
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

/** A key that waits for the acknowledgement of an earlier packet can go into a question that wasn't there. */
class NoDelayTest {
    @Test(timeout = 10_000) fun sshSendsSmallPacketsAtOnce(): Unit = runBlocking {
        val server = ServerSocket(0, 1, InetAddress.getLoopbackAddress())
        val accepted = CompletableDeferred<Socket>()
        thread(isDaemon = true) { runCatching { accepted.complete(server.accept()) } }
        val ssh = SshSession("127.0.0.1", server.localPort, "test", { _, _ -> null }) { false }
        val connecting = async { runCatching { ssh.connect(SshCredential.Password("test-only")) } }
        try {
            withTimeout(5_000) { accepted.await() }
            val client = SshSession::class.java.getDeclaredField("client").apply { isAccessible = true }.get(ssh) as SSHClient
            withTimeout(5_000) { while (client.socket?.isConnected != true) delay(5) }
            assertTrue(client.socket.tcpNoDelay)
        } finally {
            accepted.await().close()
            ssh.close()
            connecting.await()
            server.close()
        }
    }

    @Test fun soDoesTheTunnelsConnection() {
        CloudflareTunnelSocketFactory.sharedClient.socketFactory.createSocket().use { assertTrue(it.tcpNoDelay) }
    }

    @Test fun connectedOnesToo() {
        ServerSocket(0, 5, InetAddress.getLoopbackAddress()).use { server ->
            val here = InetAddress.getLoopbackAddress()
            val f = NoDelaySocketFactory
            listOf(f.createSocket("127.0.0.1", server.localPort), f.createSocket(here, server.localPort),
                f.createSocket("127.0.0.1", server.localPort, here, 0), f.createSocket(here, server.localPort, here, 0))
                .forEach { it.use { socket -> assertTrue(socket.isConnected && socket.tcpNoDelay) } }
        }
    }
}
