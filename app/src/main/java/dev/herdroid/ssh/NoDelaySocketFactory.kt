package dev.herdroid.ssh

import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import javax.net.SocketFactory

/**
 * Sockets that send at once (`TCP_NODELAY`), which neither sshj nor OkHttp asks for. Otherwise a small packet
 * waits while an earlier one isn't acknowledged, for up to 200 ms if the server has nothing to say: a key
 * checked against the screen then goes in after what it was checked for, let go by the very change of the screen.
 */
internal object NoDelaySocketFactory : SocketFactory() {
    override fun createSocket(): Socket = Socket().apply { tcpNoDelay = true }

    override fun createSocket(host: String?, port: Int): Socket = connected(InetSocketAddress(host, port))
    override fun createSocket(host: InetAddress?, port: Int): Socket = connected(InetSocketAddress(host, port))
    override fun createSocket(host: String?, port: Int, localHost: InetAddress?, localPort: Int): Socket =
        connected(InetSocketAddress(host, port), InetSocketAddress(localHost, localPort))
    override fun createSocket(address: InetAddress?, port: Int, localAddress: InetAddress?, localPort: Int): Socket =
        connected(InetSocketAddress(address, port), InetSocketAddress(localAddress, localPort))

    private fun connected(to: InetSocketAddress, from: InetSocketAddress? = null): Socket {
        val socket = createSocket()
        try {
            from?.let(socket::bind)
            socket.connect(to)
        } catch (e: Exception) {
            socket.close()
            throw e
        }
        return socket
    }
}
