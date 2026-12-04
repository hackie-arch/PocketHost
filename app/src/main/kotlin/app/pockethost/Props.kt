package app.pockethost

import java.io.File
import java.util.Properties

/** Reads and writes server/server.properties using the same format Minecraft uses. */
object Props {
    private val file get() = File(Host.serverDir, "server.properties")

    private fun load(): Properties = Properties().also { p ->
        if (file.exists()) file.inputStream().use { p.load(it) }
    }

    fun get(key: String, def: String = ""): String = load().getProperty(key, def)

    fun getAll(vararg keys: Pair<String, String>): Map<String, String> {
        val p = load()
        return keys.associate { (k, d) -> k to p.getProperty(k, d) }
    }

    fun set(values: Map<String, String>) {
        val p = load()
        values.forEach { (k, v) -> p.setProperty(k, v) }
        file.outputStream().use { p.store(it, "Edited by PocketHost") }
    }

    /** Phone-friendly defaults, written only if the server has never run. */
    fun ensureDefaults() {
        if (file.exists()) return
        set(
            mapOf(
                "motd" to "PocketHost server",
                "max-players" to "10",
                "view-distance" to "6",
                "simulation-distance" to "4",
                "online-mode" to "true",
                "server-port" to "25565",
            )
        )
    }

    val port: Int get() = get("server-port", "25565").toIntOrNull() ?: 25565
}
