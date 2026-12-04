package app.pockethost

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.net.wifi.WifiManager
import android.os.IBinder
import android.os.PowerManager
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Keeps the app (and the Java process it started) alive while the screen is off:
 * foreground notification, CPU + Wi-Fi wake locks, temperature/battery protection and
 * scheduled backups. It stops itself once the server has stopped.
 */
class ServerService : Service() {
    private var wake: PowerManager.WakeLock? = null
    private var wifi: WifiManager.WifiLock? = null
    private var job: Job? = null
    private var lastText = ""

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            Server.stop()
            if (job == null) stopSelf()
            return START_NOT_STICKY
        }
        startForeground(NOTIF_ID, notification("Starting…"))
        acquireLocks()
        if (job == null) {
            if (!Server.isActive()) Server.start()?.let { Host.say(it) }
            job = Host.scope.launch { loop() }
        }
        return START_NOT_STICKY
    }

    private suspend fun loop() {
        var tick = 0
        while (true) {
            val st = Host.state.value
            val s = Monitor.read(Server.pid)
            Host.stats.value = s
            if (st == RunState.RUNNING) enforce(s)
            push(st)
            if (tick > 0 && tick % 20 == 0) autoBackup()
            if (st == RunState.STOPPED && !Server.pendingRestart) break
            tick++
            delay(3000)
        }
        stopSelf()
    }

    private fun enforce(s: Stats) {
        if (s.batteryTemp >= Cfg.maxTempC) {
            Server.stop("Phone is at ${s.batteryTemp}°C (limit ${Cfg.maxTempC}°C). Stopping to protect it.")
        } else if (!s.charging && s.batteryPct <= Cfg.minBattery) {
            Server.stop("Battery is at ${s.batteryPct}% and not charging. Stopping the server.")
        }
    }

    private suspend fun autoBackup() {
        val hours = Cfg.backupHours
        if (hours <= 0 || Host.state.value != RunState.RUNNING) return
        if (System.currentTimeMillis() - Backups.lastTime() < hours * 3_600_000L) return
        Host.say("Running scheduled backup…")
        try {
            Backups.create("auto")
            Host.say("Backup finished.")
        } catch (e: Exception) {
            Host.say("Backup failed: ${e.message}")
        }
    }

    private fun push(st: RunState) {
        val n = Host.players.value.size
        val addr = Host.publicAddr.value
        val text = when (st) {
            RunState.STARTING -> "Starting…"
            RunState.RUNNING -> "Running · $n online" + (addr?.let { " · $it" } ?: "")
            RunState.STOPPING -> "Stopping…"
            RunState.STOPPED -> if (Server.pendingRestart) "Restarting…" else "Stopped"
        }
        if (text == lastText) return
        lastText = text
        getSystemService(NotificationManager::class.java).notify(NOTIF_ID, notification(text))
    }

    @Suppress("DEPRECATION")
    private fun notification(text: String): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, ServerService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return Notification.Builder(this, App.CHANNEL)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("PocketHost")
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(0, "Stop", stop)
            .build()
    }

    @Suppress("DEPRECATION")
    private fun acquireLocks() {
        if (wake == null) {
            wake = (getSystemService(Context.POWER_SERVICE) as PowerManager)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "pockethost:server")
                .apply {
                    setReferenceCounted(false)
                    acquire()
                }
        }
        if (wifi == null) {
            wifi = (applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager)
                .createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "pockethost:wifi")
                .apply {
                    setReferenceCounted(false)
                    acquire()
                }
        }
    }

    override fun onDestroy() {
        job?.cancel()
        job = null
        runCatching { wake?.release() }
        wake = null
        runCatching { wifi?.release() }
        wifi = null
        if (Server.isActive()) Server.stop()
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "app.pockethost.START"
        const val ACTION_STOP = "app.pockethost.STOP"
        private const val NOTIF_ID = 1

        fun start(ctx: Context) {
            ctx.startForegroundService(Intent(ctx, ServerService::class.java).setAction(ACTION_START))
        }
    }
}
