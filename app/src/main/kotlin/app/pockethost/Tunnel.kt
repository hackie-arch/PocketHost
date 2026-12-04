package app.pockethost

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import org.json.JSONTokener
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import kotlin.concurrent.thread

/**
 * Gives the server a public address without port forwarding, using the open-source "bore"
 * protocol: this app keeps one control connection to a relay (default bore.pub) and the relay
 * hands over each player connection, which is then piped to the local Minecraft port.
 * Messages are JSON objects separated by a zero byte. Relay can be self-hosted (Setup tab).
 */
object Tunnel {
    private const val CONTROL_PORT = 7835

    @Volatile private var job: Job? = null
    @Volatile private var control: Socket? = null
    @Volatile private var askPort = 0

    fun start(localPort: Int) {
        stop()
        val host = Cfg.tunnelHost.trim().ifEmpty { "bore.pub" }
        askPort = Cfg.tunnelPort
        job = Host.scope.launch(Dispatchers.IO) {
            var attempt = 0
            while (isActive) {
                try {
                    session(host, localPort)
                    attempt = 0
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (isActive) Host.tunnelStatus.value = "Tunnel: ${e.message ?: e.javaClass.simpleName}"
                }
                Host.publicAddr.value = null
                if (!isActive) break
                attempt++
                delay(minOf(30_000L, 3_000L * attempt))
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
        runCatching { control?.close() }
        control = null
        Host.publicAddr.value = null
        Host.tunnelStatus.value = ""
    }

    private fun session(host: String, localPort: Int) {
        Host.tunnelStatus.value = "Connecting to $host…"
        val ctl = Socket()
        ctl.connect(InetSocketAddress(host, CONTROL_PORT), 8000)
        ctl.tcpNoDelay = true
        control = ctl
        val input = ctl.getInputStream().buffered()
        send(ctl.getOutputStream(), "{\"Hello\":$askPort}")
        ctl.soTimeout = 30_000 // the relay sends a heartbeat several times a second

        while (true) {
            val frame = readFrame(input) ?: throw IOException("relay closed the connection")
            val msg = JSONTokener(frame).nextValue()
            if (msg !is JSONObject) continue // plain "Heartbeat"
            when {
                msg.has("Hello") -> {
                    Host.publicAddr.value = "$host:${msg.getInt("Hello")}"
                    Host.tunnelStatus.value = "Tunnel online"
                }
                msg.has("Connection") -> {
                    val id = msg.getString("Connection")
                    thread(isDaemon = true, name = "tunnel-conn") { forward(host, id, localPort) }
                }
                msg.has("Challenge") -> throw IOException("this relay needs a secret (not supported)")
                msg.has("Error") -> {
                    askPort = 0 // maybe the preferred port is taken: retry with a random one
                    throw IOException("relay: ${msg.getString("Error")}")
                }
            }
        }
    }

    private fun forward(host: String, id: String, localPort: Int) {
        val local = Socket()
        val remote = Socket()
        try {
            local.connect(InetSocketAddress("127.0.0.1", localPort), 3000)
            remote.connect(InetSocketAddress(host, CONTROL_PORT), 8000)
            local.tcpNoDelay = true
            remote.tcpNoDelay = true
            send(remote.getOutputStream(), "{\"Accept\":\"$id\"}")
            thread(isDaemon = true, name = "tunnel-up") {
                pipe(remote.getInputStream(), local.getOutputStream(), local, remote)
            }
            pipe(local.getInputStream(), remote.getOutputStream(), local, remote)
        } catch (_: Exception) {
            runCatching { local.close() }
            runCatching { remote.close() }
        }
    }

    private fun pipe(i: InputStream, o: OutputStream, a: Socket, b: Socket) {
        try {
            val buf = ByteArray(16 * 1024)
            while (true) {
                val n = i.read(buf)
                if (n < 0) break
                o.write(buf, 0, n)
                o.flush()
            }
        } catch (_: Exception) {
        }
        runCatching { a.close() }
        runCatching { b.close() }
    }

    private fun readFrame(inp: InputStream): String? {
        val sb = ByteArrayOutputStream()
        while (true) {
            val b = inp.read()
            if (b < 0) return null
            if (b == 0) return sb.toString("UTF-8")
            sb.write(b)
            if (sb.size() > 4096) throw IOException("oversized message from relay")
        }
    }

    private fun send(out: OutputStream, json: String) {
        out.write(json.toByteArray())
        out.write(0)
        out.flush()
    }
}
