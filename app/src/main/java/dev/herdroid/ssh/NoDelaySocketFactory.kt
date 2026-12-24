package dev.herdroid.ssh

import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import javax.net.SocketFactory

/**
 * Sockets that send at once (`TCP_NODELAY`), which neither sshj nor OkHttp asks for. Otherwise a small packet
 * waits while an earlier one isn't acknowledged, for up to 200 ms if the server has nothing to say: a key
 * checked against the screen then goes in after what it was checked for, let go by the very change of the screen.
 *
 * Through a SOCKS proxy of the system's, OkHttp opens its sockets without asking here, and those can still wait.
 */
internal object NoDelaySocketFactory : SocketFactory() {
    override fun createSocket(): Socket = Socket().sendingAtOnce()

    override fun createSocket(host: String?, port: Int): Socket = connected(InetSocketAddress(host, port))
    override fun createSocket(host: InetAddress?, port: Int): Socket = connected(InetSocketAddress(host, port))
    override fun createSocket(host: String?, port: Int, localHost: InetAddress?, localPort: Int): Socket =
        connected(InetSocketAddress(host, port), InetSocketAddress(localHost, localPort))
    override fun createSocket(address: InetAddress?, port: Int, localAddress: InetAddress?, localPort: Int): Socket =
        connected(InetSocketAddress(address, port), InetSocketAddress(localAddress, localPort))

    private fun connected(to: InetSocketAddress, from: InetSocketAddress? = null): Socket = createSocket().orClosed {
        from?.let(::bind)
        connect(to)
    }

    internal fun Socket.sendingAtOnce(): Socket = orClosed { tcpNoDelay = true }

    /** Nobody else has it yet to close it. */
    private inline fun Socket.orClosed(prepare: Socket.() -> Unit): Socket {
        try {
            prepare()
        } catch (e: Exception) {
            close()
            throw e
        }
        return this
    }
}
