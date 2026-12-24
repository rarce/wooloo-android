package dev.herdroid.ssh

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import net.schmizz.sshj.SSHClient
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.util.concurrent.CopyOnWriteArrayList
import javax.net.SocketFactory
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

    /** On the socket that OkHttp connected, whatever it set on it since it was created. */
    @Test(timeout = 20_000) fun soDoesTheTunnelsConnection() {
        val client = CloudflareTunnelSocketFactory.sharedClient
        val created = CopyOnWriteArrayList<Socket>()
        val recording = object : SocketFactory() {
            override fun createSocket(): Socket = client.socketFactory.createSocket().also(created::add)
            override fun createSocket(host: String?, port: Int) = error("not by OkHttp")
            override fun createSocket(host: InetAddress?, port: Int) = error("not by OkHttp")
            override fun createSocket(host: String?, port: Int, localHost: InetAddress?, localPort: Int) = error("not by OkHttp")
            override fun createSocket(address: InetAddress?, port: Int, localAddress: InetAddress?, localPort: Int) = error("not by OkHttp")
        }
        MockWebServer().use { server ->
            server.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null) }
            }))
            server.start()
            val tunnel = CloudflareTunnel("example.trycloudflare.com")
            CloudflareTunnelSocket(tunnel, client.newBuilder().socketFactory(recording).build(), server.url("/").toString()).use {
                it.connect(InetSocketAddress.createUnresolved(tunnel.hostname, 443), 5_000)
                assertTrue(it.isConnected)
                assertTrue(created.single().isConnected && created.single().tcpNoDelay)
            }
        }
    }

    @Test fun aSocketThatCannotBeSetUpIsClosed() {
        val refusing = object : Socket() {
            override fun setTcpNoDelay(on: Boolean) = throw SocketException("no")
        }
        val thrown = runCatching { with(NoDelaySocketFactory) { refusing.sendingAtOnce() } }.exceptionOrNull()
        assertEquals("no", thrown?.message)
        assertTrue(refusing.isClosed)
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
