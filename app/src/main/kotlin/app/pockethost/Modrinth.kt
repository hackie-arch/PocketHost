package app.pockethost

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.URLEncoder

data class Hit(val id: String, val title: String, val description: String, val downloads: Long)

/** Search and one-tap install of plugins (Paper/Purpur) and mods (Fabric) from modrinth.com. */
object Modrinth {
    private const val API = "https://api.modrinth.com/v2"

    fun loaders(sw: Software): List<String> = when (sw) {
        Software.PAPER -> listOf("paper", "spigot", "bukkit")
        Software.PURPUR -> listOf("purpur", "paper", "spigot", "bukkit")
        Software.FABRIC -> listOf("fabric")
        else -> emptyList()
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    suspend fun search(query: String, sw: Software, mc: String): List<Hit> = withContext(Dispatchers.IO) {
        val ld = loaders(sw)
        if (ld.isEmpty()) return@withContext emptyList<Hit>()
        // facets: inner arrays are OR, outer array is AND
        val facets = JSONArray()
        facets.put(JSONArray(ld.map { "categories:$it" }))
        if (mc.isNotEmpty()) facets.put(JSONArray(listOf("versions:$mc")))
        val index = if (query.isBlank()) "downloads" else "relevance"
        val url = "$API/search?query=${enc(query)}&limit=20&index=$index&facets=${enc(facets.toString())}"
        JSONObject(Http.getString(url)).getJSONArray("hits").objs().map {
            Hit(it.getString("project_id"), it.getString("title"), it.optString("description"), it.optLong("downloads"))
        }
    }

    /** Downloads the newest compatible file into [dir] and returns its file name. */
    suspend fun install(hit: Hit, sw: Software, mc: String, dir: File): String = withContext(Dispatchers.IO) {
        var url = "$API/project/${hit.id}/version?loaders=${enc(JSONArray(loaders(sw)).toString())}"
        if (mc.isNotEmpty()) url += "&game_versions=${enc(JSONArray(listOf(mc)).toString())}"
        val v = JSONArray(Http.getString(url)).objs().firstOrNull()
            ?: throw IOException("No version of ${hit.title} supports ${mc.ifEmpty { "this server" }}")
        val files = v.getJSONArray("files").objs()
        val f = files.firstOrNull { it.optBoolean("primary") } ?: files.first()
        val name = Fs.safeName(f.getString("filename"))
        val sha = f.optJSONObject("hashes")?.optString("sha1")?.ifEmpty { null }
        dir.mkdirs()
        Http.download(f.getString("url"), File(dir, name), sha1 = sha)
        name
    }
}
