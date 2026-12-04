package app.pockethost

import android.app.Application
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty

enum class RunState { STOPPED, STARTING, RUNNING, STOPPING }

data class Stats(
    val batteryTemp: Float = 0f,
    val batteryPct: Int = 0,
    val charging: Boolean = false,
    val ramTotalMb: Int = 0,
    val ramFreeMb: Int = 0,
    val serverRssMb: Int? = null,
    val serverCpuPct: Int? = null,
    val thermal: String = "",
)

/** App-wide singletons: paths, live server state and the console log. */
object Host {
    lateinit var app: Application
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val state = MutableStateFlow(RunState.STOPPED)
    val startedAt = MutableStateFlow(0L)
    val log = MutableStateFlow<List<String>>(emptyList())
    val lines = MutableSharedFlow<String>(extraBufferCapacity = 512)
    val players = MutableStateFlow<Set<String>>(emptySet())
    val publicAddr = MutableStateFlow<String?>(null)
    val tunnelStatus = MutableStateFlow("")
    val stats = MutableStateFlow(Stats())

    fun init(a: Application) {
        app = a
    }

    val prefs get() = app.getSharedPreferences("pockethost", 0)
    val serverDir: File get() = File(app.filesDir, "server").also { it.mkdirs() }
    val backupDir: File get() = File(app.filesDir, "backups").also { it.mkdirs() }
    val runtimeDir: File get() = File(app.filesDir, "runtime").also { it.mkdirs() }
    val homeDir: File get() = File(app.filesDir, "home").also { it.mkdirs() }
    val tmpDir: File get() = File(app.cacheDir, "tmp").also { it.mkdirs() }

    fun logLine(line: String) {
        log.update { (it + line).takeLast(1500) }
        lines.tryEmit(line)
    }

    /** A status line from the app itself (shown in the console). */
    fun say(msg: String) = logLine("[PocketHost] $msg")
}

private class Pref<T : Any>(private val key: String, private val def: T) : ReadWriteProperty<Any?, T> {
    @Suppress("UNCHECKED_CAST")
    override fun getValue(thisRef: Any?, property: KProperty<*>): T {
        val p = Host.prefs
        return when (def) {
            is String -> p.getString(key, def) ?: def
            is Int -> p.getInt(key, def)
            is Boolean -> p.getBoolean(key, def)
            else -> def
        } as T
    }

    override fun setValue(thisRef: Any?, property: KProperty<*>, value: T) {
        val e = Host.prefs.edit()
        when (value) {
            is String -> e.putString(key, value)
            is Int -> e.putInt(key, value)
            is Boolean -> e.putBoolean(key, value)
        }
        e.apply()
    }
}

/** User settings, saved automatically. */
object Cfg {
    var softwareName by Pref("software", "PAPER")
    var mcVersion by Pref("mcVersion", "")
    var javaMajor by Pref("javaMajor", 0)
    var ramMb by Pref("ramMb", 1536)
    var eula by Pref("eula", false)
    var autoRestart by Pref("autoRestart", true)
    var maxTempC by Pref("maxTempC", 46)
    var minBattery by Pref("minBattery", 10)
    var tunnelOn by Pref("tunnelOn", false)
    var tunnelAck by Pref("tunnelAck", false)
    var tunnelHost by Pref("tunnelHost", "bore.pub")
    var tunnelPort by Pref("tunnelPort", 0)
    var backupHours by Pref("backupHours", 0)
    var backupKeep by Pref("backupKeep", 5)
}
