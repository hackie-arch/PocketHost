package app.pockethost

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException

enum class Software(val label: String, val note: String) {
    PAPER("Paper", "Fast, runs Bukkit/Spigot plugins (recommended)"),
    PURPUR("Purpur", "Paper plus extra gameplay options"),
    FABRIC("Fabric", "Lightweight, runs Fabric mods"),
    VANILLA("Vanilla", "Official server, no plugins or mods"),
    CUSTOM("Custom JAR", "Use your own server file"),
}

object Catalog {
    private const val MANIFEST = "https://piston-meta.mojang.com/mc/game/version_manifest_v2.json"
    private var manifest: JSONObject? = null

    private fun mojang(): JSONObject = manifest ?: JSONObject(Http.getString(MANIFEST)).also { manifest = it }

    private fun versionInfo(mc: String): JSONObject {
        val arr = mojang().getJSONArray("versions")
        for (i in 0 until arr.length()) {
            val v = arr.getJSONObject(i)
            if (v.getString("id") == mc) return JSONObject(Http.getString(v.getString("url")))
        }
        throw IOException("Unknown Minecraft version $mc")
    }

    private fun isRelease(v: String) = Regex("^\\d+(\\.\\d+)+$").matches(v)

    /** Release versions the chosen software supports, newest first. */
    suspend fun versions(sw: Software): List<String> = withContext(Dispatchers.IO) {
        val all: List<String> = when (sw) {
            Software.PAPER -> {
                val groups = JSONObject(Http.getString("https://fill.papermc.io/v3/projects/paper")).getJSONObject("versions")
                val out = ArrayList<String>()
                for (k in groups.keys()) out.addAll(groups.getJSONArray(k).strings())
                out
            }
            Software.PURPUR -> JSONObject(Http.getString("https://api.purpurmc.org/v2/purpur")).getJSONArray("versions").strings()
            Software.FABRIC -> JSONArray(Http.getString("https://meta.fabricmc.net/v2/versions/game")).objs()
                .filter { it.optBoolean("stable") }.map { it.getString("version") }
            Software.VANILLA -> mojang().getJSONArray("versions").objs()
                .filter { it.getString("type") == "release" }.map { it.getString("id") }
            Software.CUSTOM -> emptyList()
        }
        all.filter { isRelease(it) }.distinct().sortedWith(Comparator { a, b -> VersionComparator.compare(b, a) })
    }

    /** Which Java major version this Minecraft version needs. */
    suspend fun requiredJava(mc: String): Int = withContext(Dispatchers.IO) {
        runCatching { versionInfo(mc).getJSONObject("javaVersion").getInt("majorVersion") }.getOrElse { guessJava(mc) }
    }

    private fun guessJava(mc: String): Int {
        val p = mc.split('.').map { it.toIntOrNull() ?: 0 }
        val a = p.getOrElse(0) { 0 }
        val b = p.getOrElse(1) { 0 }
        val c = p.getOrElse(2) { 0 }
        return when {
            a >= 26 -> 25
            a == 1 && (b > 20 || (b == 20 && c >= 5)) -> 21
            else -> 17
        }
    }

    /** Downloads the server into server/server.jar and records the choice. */
    suspend fun install(sw: Software, mc: String, log: (String) -> Unit): Unit = withContext(Dispatchers.IO) {
        val dest = File(Host.serverDir, "server.jar")
        log("Downloading ${sw.label} $mc…")
        when (sw) {
            Software.PAPER -> {
                val all = JSONArray(Http.getString("https://fill.papermc.io/v3/projects/paper/versions/$mc/builds")).objs()
                val build = all.firstOrNull { it.optString("channel") == "STABLE" } ?: all.firstOrNull()
                    ?: throw IOException("Paper has no build for $mc")
                val dl = build.getJSONObject("downloads").getJSONObject("server:default")
                val sha = dl.optJSONObject("checksums")?.optString("sha256")?.ifEmpty { null }
                Http.download(dl.getString("url"), dest, sha256 = sha)
                // Pre-load Mojang's server file so Paper doesn't have to fetch it over Java's HTTPS.
                runCatching {
                    val s = versionInfo(mc).getJSONObject("downloads").getJSONObject("server")
                    val cache = File(Host.serverDir, "cache/mojang_$mc.jar")
                    if (!cache.exists()) {
                        log("Downloading Minecraft server files…")
                        Http.download(s.getString("url"), cache, sha1 = s.optString("sha1").ifEmpty { null })
                    }
                }
            }
            Software.PURPUR -> Http.download("https://api.purpurmc.org/v2/purpur/$mc/latest/download", dest)
            Software.FABRIC -> {
                val loader = JSONArray(Http.getString("https://meta.fabricmc.net/v2/versions/loader")).objs()
                    .first { it.optBoolean("stable") }.getString("version")
                val installer = JSONArray(Http.getString("https://meta.fabricmc.net/v2/versions/installer")).objs()
                    .first { it.optBoolean("stable") }.getString("version")
                Http.download("https://meta.fabricmc.net/v2/versions/loader/$mc/$loader/$installer/server/jar", dest)
            }
            Software.VANILLA -> {
                val s = versionInfo(mc).getJSONObject("downloads").getJSONObject("server")
                Http.download(s.getString("url"), dest, sha1 = s.optString("sha1").ifEmpty { null })
            }
            Software.CUSTOM -> throw IOException("Pick a JAR file instead")
        }
        Cfg.softwareName = sw.name
        Cfg.mcVersion = mc
        Cfg.javaMajor = requiredJava(mc)
        log("Server files are ready (needs Java ${Cfg.javaMajor}).")
    }
}
