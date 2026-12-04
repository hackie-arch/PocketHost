package app.pockethost

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.URL
import java.security.MessageDigest

fun InputStream.readFully(buf: ByteArray, len: Int = buf.size): Int {
    var off = 0
    while (off < len) {
        val n = read(buf, off, len - off)
        if (n < 0) break
        off += n
    }
    return off
}

fun InputStream.skipFully(count: Long) {
    val tmp = ByteArray(8192)
    var left = count
    while (left > 0) {
        val n = read(tmp, 0, minOf(left, tmp.size.toLong()).toInt())
        if (n < 0) break
        left -= n
    }
}

/** Reads at most [left] bytes from [src] and then reports end-of-stream. */
class LimitedInputStream(private val src: InputStream, private var left: Long) : InputStream() {
    override fun read(): Int {
        if (left <= 0) return -1
        val b = src.read()
        if (b >= 0) left--
        return b
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (left <= 0) return -1
        val n = src.read(b, off, minOf(len.toLong(), left).toInt())
        if (n > 0) left -= n
        return n
    }
}

fun JSONArray.strings(): List<String> = List(length()) { getString(it) }
fun JSONArray.objs(): List<JSONObject> = List(length()) { getJSONObject(it) }

val VersionComparator = Comparator<String> { a, b ->
    val x = a.split('.', '-').map { it.toIntOrNull() ?: 0 }
    val y = b.split('.', '-').map { it.toIntOrNull() ?: 0 }
    var result = 0
    for (i in 0 until maxOf(x.size, y.size)) {
        val c = x.getOrElse(i) { 0 }.compareTo(y.getOrElse(i) { 0 })
        if (c != 0) {
            result = c
            break
        }
    }
    result
}

fun fmtSize(b: Long): String = when {
    b >= (1L shl 30) -> "%.1f GB".format(b / 1073741824.0)
    b >= (1L shl 20) -> "%.1f MB".format(b / 1048576.0)
    else -> "${b / 1024} KB"
}

fun fmtUptime(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return "%d:%02d:%02d".format(s / 3600, s % 3600 / 60, s % 60)
}

/** The phone's Wi-Fi/LAN IPv4 address, if connected. */
fun lanAddress(): String? = runCatching {
    NetworkInterface.getNetworkInterfaces().toList()
        .filter { it.isUp && !it.isLoopback }
        .flatMap { it.inetAddresses.toList() }
        .firstOrNull { it is Inet4Address && it.isSiteLocalAddress }
        ?.hostAddress
}.getOrNull()

object Http {
    // Replace the URL with your own project page: PaperMC's download service requires a
    // User-Agent that identifies the app and a way to contact its author.
    const val UA = "PocketHost/1.0 (https://github.com/your-name/PocketHost)"

    fun open(url: String, headers: Map<String, String> = emptyMap()): HttpURLConnection {
        var u = url
        repeat(6) {
            val c = URL(u).openConnection() as HttpURLConnection
            c.connectTimeout = 15_000
            c.readTimeout = 30_000
            c.instanceFollowRedirects = false
            c.setRequestProperty("User-Agent", UA)
            headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
            val code = c.responseCode
            if (code in 300..399) {
                val loc = c.getHeaderField("Location") ?: throw IOException("Redirect without location")
                u = URL(URL(u), loc).toString()
                c.disconnect()
            } else if (code in 200..299) {
                return c
            } else {
                val msg = runCatching { c.errorStream?.bufferedReader()?.readText()?.take(160) }.getOrNull()
                c.disconnect()
                throw IOException("HTTP $code for $url ${msg ?: ""}".trim())
            }
        }
        throw IOException("Too many redirects for $url")
    }

    fun getString(url: String, headers: Map<String, String> = emptyMap()): String {
        val c = open(url, headers)
        try {
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally {
            c.disconnect()
        }
    }

    fun download(
        url: String,
        dest: File,
        sha256: String? = null,
        sha1: String? = null,
        onProgress: ((Long, Long) -> Unit)? = null,
    ) {
        dest.parentFile?.mkdirs()
        val part = File(dest.path + ".part")
        val c = open(url)
        try {
            val total = c.contentLengthLong
            val algo = when {
                sha256 != null -> "SHA-256"
                sha1 != null -> "SHA-1"
                else -> null
            }
            val md = algo?.let { MessageDigest.getInstance(it) }
            c.inputStream.use { input ->
                part.outputStream().buffered().use { out ->
                    val buf = ByteArray(64 * 1024)
                    var done = 0L
                    var reported = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        md?.update(buf, 0, n)
                        done += n
                        if (onProgress != null && done - reported > 512 * 1024) {
                            onProgress(done, total)
                            reported = done
                        }
                    }
                }
            }
            if (md != null) {
                val got = md.digest().joinToString("") { "%02x".format(it) }
                val want = (sha256 ?: sha1)!!.lowercase()
                if (got != want) {
                    part.delete()
                    throw IOException("Checksum mismatch for ${dest.name}")
                }
            }
            dest.delete()
            if (!part.renameTo(dest)) throw IOException("Could not save ${dest.name}")
        } finally {
            c.disconnect()
        }
    }
}

/** Helpers for files picked with the system file picker. */
object Fs {
    fun displayName(ctx: Context, uri: Uri): String {
        ctx.contentResolver.query(uri, null, null, null, null)?.use { c ->
            val i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (i >= 0 && c.moveToFirst()) return safeName(c.getString(i))
        }
        return safeName(uri.lastPathSegment?.substringAfterLast('/') ?: "file")
    }

    fun safeName(n: String): String {
        val s = n.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim()
        return if (s.isEmpty() || s == "." || s == "..") "file" else s
    }

    fun copyUri(ctx: Context, uri: Uri, dest: File) {
        dest.parentFile?.mkdirs()
        val input = ctx.contentResolver.openInputStream(uri) ?: throw IOException("Cannot read that file")
        input.use { i -> dest.outputStream().use { o -> i.copyTo(o) } }
    }

    fun copyTo(ctx: Context, src: File, uri: Uri) {
        val out = ctx.contentResolver.openOutputStream(uri) ?: throw IOException("Cannot write that file")
        out.use { o -> src.inputStream().use { it.copyTo(o) } }
    }
}
