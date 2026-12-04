package app.pockethost

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

object Server {
    @Volatile private var proc: Process? = null
    @Volatile private var stopping = false
    @Volatile private var restartRequested = false

    /** True while a restart (requested or after a crash) is scheduled; keeps the service alive. */
    @Volatile var pendingRestart = false
        private set

    @Volatile var pid: Int? = null
        private set

    private var crashes = 0
    private var crashWindow = 0L
    private val stdin = Executors.newSingleThreadExecutor()

    private val doneRe = Regex("Done \\(\\d+[.,]\\d+s\\)!")
    private val joinRe = Regex("(\\S+) joined the game")
    private val leftRe = Regex("(\\S+) left the game")

    fun jar() = File(Host.serverDir, "server.jar")

    fun isActive() = proc != null

    /** A message explaining what is missing, or null when the server can start. */
    fun check(): String? {
        if (proc != null) return "The server is already running."
        if (!jar().exists()) return "Install a server first (Setup tab)."
        val major = Cfg.javaMajor
        if (major <= 0 || JavaRuntime.javaHome(major) == null) {
            return "Install Java ${if (major > 0) major.toString() else ""} first (Setup tab)."
        }
        if (!Cfg.eula) return "Accept the Minecraft EULA first (Setup tab)."
        return null
    }

    /** Starts the server process. Returns an error message, or null on success. */
    @Synchronized
    fun start(): String? {
        check()?.let { return it }
        val major = Cfg.javaMajor
        val jh = JavaRuntime.javaHome(major) ?: return "Java $major is missing."
        File(Host.serverDir, "eula.txt").writeText("eula=true\n")
        Props.ensureDefaults()

        val cmd = mutableListOf(
            File(jh, "bin/java").path,
            "-Xms256M",
            "-Xmx${Cfg.ramMb}M",
            "-XX:+UseSerialGC",
            "-XX:-UsePerfData",
            "-Dfile.encoding=UTF-8",
            "-Djava.io.tmpdir=${Host.tmpDir.path}",
        )
        JavaRuntime.trustStore(jh)?.let {
            cmd.add("-Djavax.net.ssl.trustStore=${it.path}")
            cmd.add("-Djavax.net.ssl.trustStorePassword=changeit")
        }
        cmd.addAll(listOf("-jar", jar().path, "nogui"))

        val pb = ProcessBuilder(cmd).directory(Host.serverDir).redirectErrorStream(true)
        JavaRuntime.applyEnv(pb, jh)
        val p = try {
            pb.start()
        } catch (e: IOException) {
            return "Could not start Java: ${e.message}"
        }
        proc = p
        pid = Monitor.pidOf(p)
        stopping = false
        pendingRestart = false
        Host.players.value = emptySet()
        Host.startedAt.value = System.currentTimeMillis()
        Host.state.value = RunState.STARTING
        Host.say("Starting ${Cfg.softwareName.lowercase()} ${Cfg.mcVersion} with Java $major and ${Cfg.ramMb} MB…")
        thread(isDaemon = true, name = "mc-output") { pump(p) }
        return null
    }

    private fun pump(p: Process) {
        try {
            p.inputStream.bufferedReader().forEachLine { onLine(it) }
        } catch (_: IOException) {
        }
        val code = runCatching { p.waitFor() }.getOrDefault(-1)
        onExit(code)
    }

    private fun onLine(line: String) {
        Host.logLine(line)
        if (Host.state.value == RunState.STARTING && doneRe.containsMatchIn(line)) {
            Host.state.value = RunState.RUNNING
            if (Cfg.tunnelOn) Tunnel.start(Props.port)
        }
        joinRe.find(line)?.let { m -> Host.players.update { it + m.groupValues[1] } }
        leftRe.find(line)?.let { m -> Host.players.update { it - m.groupValues[1] } }
    }

    private fun onExit(code: Int) {
        val requested = stopping
        stopping = false
        proc = null
        pid = null
        Tunnel.stop()
        Host.players.value = emptySet()
        val delayMs: Long? = when {
            restartRequested -> {
                restartRequested = false
                1500L
            }
            !requested && Cfg.autoRestart && crashAllowed() -> 8000L
            else -> null
        }
        pendingRestart = delayMs != null
        Host.state.value = RunState.STOPPED
        Host.say("Server stopped (exit code $code).")
        if (delayMs != null) {
            Host.say(if (requested) "Restarting…" else "The server crashed. Restarting in ${delayMs / 1000}s…")
            Host.scope.launch {
                delay(delayMs)
                if (pendingRestart) {
                    pendingRestart = false
                    start()?.let { Host.say(it) }
                }
            }
        }
    }

    /** Allows up to 3 automatic restarts per 10 minutes so a broken server can't loop forever. */
    private fun crashAllowed(): Boolean {
        val now = System.currentTimeMillis()
        if (now - crashWindow > 10 * 60_000L) {
            crashWindow = now
            crashes = 0
        }
        crashes++
        return crashes <= 3
    }

    /** Sends a console command to the server. */
    fun send(cmd: String) {
        val p = proc ?: return
        Host.logLine("> $cmd")
        stdin.execute {
            try {
                p.outputStream.write((cmd + "\n").toByteArray())
                p.outputStream.flush()
            } catch (_: IOException) {
            }
        }
    }

    fun stop(reason: String? = null) {
        restartRequested = false
        halt(reason)
    }

    fun restart() {
        if (proc == null) return
        restartRequested = true
        halt(null)
    }

    private fun halt(reason: String?) {
        val p = proc
        if (p == null) {
            pendingRestart = false
            return
        }
        if (stopping) return
        stopping = true
        reason?.let { Host.say(it) }
        Host.state.value = RunState.STOPPING
        Tunnel.stop()
        send("stop")
        Host.scope.launch(Dispatchers.IO) {
            if (!p.waitFor(60, TimeUnit.SECONDS)) {
                Host.say("The server did not stop in time. Forcing it.")
                p.destroy()
                if (!p.waitFor(8, TimeUnit.SECONDS)) p.destroyForcibly()
            }
        }
    }

    fun kill() {
        proc?.destroyForcibly()
    }
}
