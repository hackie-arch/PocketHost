package app.pockethost

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import java.io.File

object Monitor {
    private var lastTicks = 0L
    private var lastAt = 0L

    /** Process id of the server process, if the platform lets us read it. */
    fun pidOf(p: Process): Int? = runCatching {
        if (Build.VERSION.SDK_INT >= 33) {
            p.pid().toInt()
        } else {
            val f = p.javaClass.getDeclaredField("pid")
            f.isAccessible = true
            f.getInt(p)
        }
    }.getOrNull()

    fun read(pid: Int?): Stats {
        val ctx = Host.app
        val b = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val temp = (b?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10f
        val level = b?.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) ?: 0
        val scale = (b?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100).coerceAtLeast(1)
        val plugged = (b?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0

        val mi = ActivityManager.MemoryInfo()
        (ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(mi)

        var rss: Int? = null
        var cpu: Int? = null
        if (pid != null) {
            rss = runCatching {
                val line = File("/proc/$pid/status").readLines().first { it.startsWith("VmRSS:") }
                (line.filter { it.isDigit() }.toLong() / 1024).toInt()
            }.getOrNull()
            cpu = runCatching {
                // utime + stime, in 1/100 s ticks, are fields 14 and 15 of /proc/<pid>/stat
                val f = File("/proc/$pid/stat").readText().substringAfterLast(')').trim().split(' ')
                val ticks = f[11].toLong() + f[12].toLong()
                val now = System.nanoTime()
                val pct = if (lastAt > 0 && ticks >= lastTicks && now > lastAt) {
                    ((ticks - lastTicks) * 1_000_000_000L / (now - lastAt)).toInt()
                } else {
                    null
                }
                lastTicks = ticks
                lastAt = now
                pct
            }.getOrNull()
        } else {
            lastAt = 0L
        }

        val thermal = if (Build.VERSION.SDK_INT >= 29) {
            when ((ctx.getSystemService(Context.POWER_SERVICE) as PowerManager).currentThermalStatus) {
                PowerManager.THERMAL_STATUS_NONE -> "Normal"
                PowerManager.THERMAL_STATUS_LIGHT -> "Light"
                PowerManager.THERMAL_STATUS_MODERATE -> "Moderate"
                PowerManager.THERMAL_STATUS_SEVERE -> "Severe"
                else -> "Critical"
            }
        } else {
            ""
        }

        return Stats(
            batteryTemp = temp,
            batteryPct = level * 100 / scale,
            charging = plugged,
            ramTotalMb = (mi.totalMem / 1048576).toInt(),
            ramFreeMb = (mi.availMem / 1048576).toInt(),
            serverRssMb = rss,
            serverCpuPct = cpu,
            thermal = thermal,
        )
    }
}
