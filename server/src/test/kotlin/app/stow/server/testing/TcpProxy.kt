package app.stow.server.testing

import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/**
 * Test fixture: a plain TCP forwarder in front of the test database, so a test
 * can make the database unreachable while the server runs (AC-4) without
 * stopping the shared database. [close] stops listening and cuts every open
 * connection; after that, connecting to [port] is refused.
 */
class TcpProxy(
    private val targetHost: String,
    private val targetPort: Int,
) : Closeable {
    private val listener = ServerSocket(0, BACKLOG, InetAddress.getLoopbackAddress())
    private val sockets = CopyOnWriteArrayList<Socket>()

    @Volatile
    private var closed = false

    val port: Int = listener.localPort

    init {
        thread(name = "tcp-proxy-accept", isDaemon = true) { acceptLoop() }
    }

    private fun acceptLoop() {
        while (!closed) {
            val client =
                try {
                    listener.accept()
                } catch (ignored: IOException) {
                    return
                }
            try {
                val upstream = Socket(targetHost, targetPort)
                sockets += client
                sockets += upstream
                pump(client.getInputStream(), upstream.getOutputStream(), client, upstream)
                pump(upstream.getInputStream(), client.getOutputStream(), client, upstream)
            } catch (ignored: IOException) {
                client.close()
            }
        }
    }

    private fun pump(
        from: InputStream,
        to: OutputStream,
        vararg ends: Socket,
    ) {
        thread(name = "tcp-proxy-pump", isDaemon = true) {
            try {
                from.copyTo(to)
            } catch (ignored: IOException) {
                // The other side or close() ended the connection.
            } finally {
                ends.forEach { closeQuietly(it) }
            }
        }
    }

    override fun close() {
        closed = true
        closeQuietly(listener)
        sockets.forEach { closeQuietly(it) }
    }

    private fun closeQuietly(resource: Closeable) {
        try {
            resource.close()
        } catch (ignored: IOException) {
            // Already closed or broken; nothing left to clean up.
        }
    }

    companion object {
        private const val BACKLOG = 50
        private const val MARIADB_DEFAULT_PORT = 3306
        private val JDBC_URL = Regex("""^jdbc:mariadb://([^:/?]+)(?::(\d+))?(.*)$""")

        /**
         * Starts a proxy in front of the database at [jdbcUrl] and returns it
         * with the same URL rewritten to go through the proxy.
         */
        fun forJdbcUrl(jdbcUrl: String): Pair<TcpProxy, String> {
            val match = JDBC_URL.matchEntire(jdbcUrl) ?: error("Not a single-host MariaDB JDBC URL: $jdbcUrl")
            val (host, port, rest) = match.destructured
            val proxy = TcpProxy(host, port.toIntOrNull() ?: MARIADB_DEFAULT_PORT)
            return proxy to "jdbc:mariadb://127.0.0.1:${proxy.port}$rest"
        }
    }
}
