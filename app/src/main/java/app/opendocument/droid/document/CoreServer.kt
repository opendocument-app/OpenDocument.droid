package app.opendocument.droid.document

import android.net.Uri
import app.opendocument.core.HtmlService
import app.opendocument.core.HttpServer
import app.opendocument.core.OdrException
import app.opendocument.droid.nonfree.CrashManager
import java.io.IOException

/**
 * A local http server of the core and the port it got. It is never stopped: one that was given back
 * goes to the next who asks, and process exit releases the socket.
 */
class CoreServer private constructor(private val server: HttpServer, private val port: Int) {

    fun publish(service: HtmlService, prefix: String) = server.connectService(service, prefix)

    /** Where [path] of what was published under [prefix] is served. */
    fun urlOf(prefix: String, path: String): String =
        "http://$SERVER_URL_HOST:$port$PATH$prefix/$path"

    fun clear() = server.clear()

    fun giveBack() {
        clear()
        synchronized(Companion) { idleServers += this }
    }

    /**
     * The system refuses the app any socket, as GrapheneOS does to an app without the Network
     * permission, so the core server cannot serve the document to the WebView.
     */
    class NetworkDenied(cause: Throwable) : IOException("core server denied a socket", cause)

    companion object {
        /** What the core serves its documents under. */
        private const val PATH = "/file/"

        /** The servers no loader has at the moment. */
        private val idleServers = ArrayDeque<CoreServer>()

        // written on a loader's thread, read by PageView on the main thread
        @Volatile private var serverPorts = emptySet<Int>()

        /** Only an active core server may receive the document bridge. */
        fun isHostedUri(uri: Uri): Boolean =
            uri.scheme == "http" &&
                uri.host == SERVER_URL_HOST &&
                uri.port in serverPorts &&
                uri.path?.startsWith(PATH) == true

        /**
         * Binds [server] to the preferred port, falling back to a free port when another edition
         * occupies it.
         */
        private fun bind(server: HttpServer, crashManager: CrashManager): Int {
            try {
                val port = if (serverPorts.isEmpty()) PREFERRED_SERVER_PORT else ANY_PORT
                return server.bind(SERVER_BIND_ADDRESS, port)
            } catch (e: OdrException.ServerSocketDenied) {
                // no other port is going to be granted either
                throw NetworkDenied(e)
            } catch (e: Throwable) {
                crashManager.log(
                    IOException(
                        "core server cannot bind $SERVER_BIND_ADDRESS:$PREFERRED_SERVER_PORT",
                        e,
                    )
                )
            }

            try {
                return server.bind(SERVER_BIND_ADDRESS, ANY_PORT)
            } catch (e: Throwable) {
                crashManager.log(IOException("core server cannot bind any port", e))
            }

            // nothing is bound, so listen() fails too - this port only decides which url the
            // documents that follow are refused at
            return PREFERRED_SERVER_PORT
        }

        /**
         * An idle server, or a new one. Throws [NetworkDenied] while the system refuses a socket.
         */
        @Synchronized
        fun take(crashManager: CrashManager): CoreServer {
            idleServers.removeFirstOrNull()?.let {
                return it
            }

            val server = HttpServer()
            val port = bind(server, crashManager)
            serverPorts = serverPorts + port

            Thread {
                try {
                    server.listen()
                } catch (e: Throwable) {
                    crashManager.log(e)
                }
            }
                .also {
                    // daemon so it cannot keep the process alive: it is never asked to stop
                    it.isDaemon = true
                    it.name = "odr-http-server"
                    it.start()
                }

            return CoreServer(server, port)
        }

        /** The loopback address the server binds to. */
        private const val SERVER_BIND_ADDRESS = "127.0.0.1"

        /**
         * The host the served pages are addressed by, deliberately not [SERVER_BIND_ADDRESS]:
         * res/xml/network_security_config.xml permits cleartext http for the domain "localhost"
         * only, so a page loaded from "http://127.0.0.1:..." never reaches the WebView.
         */
        private const val SERVER_URL_HOST = "localhost"

        /** What a bind asks for when any free port will do. */
        private const val ANY_PORT = 0

        /**
         * The port the server prefers. Only a preference: it is hardcoded and therefore shared with
         * the other flavor, so it is not always free. See [bind].
         */
        private const val PREFERRED_SERVER_PORT = 29665
    }
}
