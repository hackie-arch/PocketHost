package app.pockethost

import android.os.Build
import android.system.Os
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.tukaani.xz.XZInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream
import kotlin.concurrent.thread

/**
 * Installs an Android-built OpenJDK without needing the Termux app: it reads the public
 * Termux package index, downloads the JDK package plus its dependencies, and unpacks them
 * into this app's private storage (filesDir/runtime/usr).
 */
object JavaRuntime {
    private val MIRRORS = listOf(
        "https://packages.termux.dev/apt/termux-main",
        "https://packages-cf.termux.dev/apt/termux-main",
        "https://grimler.se/termux/termux-main",
    )
    private const val TERMUX_FILES = "/data/data/com.termux/files"

    private class Pkg(val name: String, val file: String, val deps: List<String>)

    val root: File get() = Host.runtimeDir
    val prefix: File get() = File(root, "usr")

    private fun arch(): String? = when (Build.SUPPORTED_ABIS.firstOrNull()) {
        "arm64-v8a" -> "aarch64"
        "x86_64" -> "x86_64"
        "armeabi-v7a" -> "arm"
        "x86" -> "i686"
        else -> null
    }

    // ---- what is installed ---------------------------------------------------------------

    fun javaHome(major: Int): File? {
        val dirs = File(prefix, "lib/jvm").listFiles() ?: return null
        for (d in dirs) {
            if (!File(d, "bin/java").exists()) continue
            val ver = runCatching {
                Regex("JAVA_VERSION=\"(\\d+)").find(File(d, "release").readText())?.groupValues?.get(1)?.toInt()
            }.getOrNull()
            if (ver == major || d.name.contains("-$major-") || d.name.endsWith("-$major")) return d
        }
        return null
    }

    fun installed(): List<Int> = listOf(17, 21, 25).filter { javaHome(it) != null }

    fun size(): Long = root.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    fun remove() {
        root.deleteRecursively()
        Host.runtimeDir
    }

    private val installedFile get() = File(root, "installed.txt")

    private fun loadInstalled(): MutableSet<String> =
        installedFile.takeIf { it.exists() }?.readLines()?.filter { it.isNotBlank() }?.toMutableSet() ?: mutableSetOf()

    private fun saveInstalled(s: Set<String>) {
        installedFile.writeText(s.joinToString("\n"))
    }

    // ---- running Java ----------------------------------------------------------------------

    fun applyEnv(pb: ProcessBuilder, jh: File) {
        val env = pb.environment()
        env["JAVA_HOME"] = jh.path
        env["LD_LIBRARY_PATH"] = listOf(File(prefix, "lib"), File(jh, "lib"), File(jh, "lib/server"))
            .joinToString(":") { it.path }
        env["HOME"] = Host.homeDir.path
        env["TMPDIR"] = Host.tmpDir.path
        env["PATH"] = File(prefix, "bin").path + ":" + (env["PATH"] ?: "/system/bin")
        env["LANG"] = "en_US.UTF-8"
    }

    /** A CA trust store shipped with the runtime, so HTTPS (Mojang login) works inside Java. */
    fun trustStore(jh: File): File? {
        val direct = listOf(File(jh, "lib/security/jssecacerts"), File(jh, "lib/security/cacerts"))
        direct.firstOrNull { it.isFile && it.length() > 0 }?.let { return it }
        return prefix.walkTopDown().maxDepth(7)
            .firstOrNull { it.isFile && it.length() > 0 && (it.name == "jssecacerts" || it.name == "cacerts") }
    }

    fun test(major: Int): String {
        val jh = javaHome(major) ?: return "Java $major is not installed."
        return try {
            val pb = ProcessBuilder(File(jh, "bin/java").path, "-version").redirectErrorStream(true)
            applyEnv(pb, jh)
            val p = pb.start()
            val out = StringBuilder()
            val reader = thread(isDaemon = true) { out.append(p.inputStream.bufferedReader().readText()) }
            if (!p.waitFor(25, TimeUnit.SECONDS)) p.destroyForcibly()
            reader.join(3000)
            "Exit code ${p.exitValue()}\n$out"
        } catch (e: Exception) {
            "Could not run Java: ${e.message}"
        }
    }

    // ---- installing ------------------------------------------------------------------------

    /** Installs OpenJDK [major] (or the next newer one the repo has). Returns the major installed. */
    suspend fun install(major: Int, log: (String) -> Unit): Int = withContext(Dispatchers.IO) {
        val cpu = arch() ?: throw IOException("Unsupported CPU: ${Build.SUPPORTED_ABIS.joinToString()}")
        log("Reading the package list…")
        val (mirror, index) = loadIndex(cpu)
        val candidates = (listOf(major) + listOf(17, 21, 25).filter { it >= major }).distinct()
        val chosen = candidates.firstOrNull { index.containsKey("openjdk-$it") }
            ?: throw IOException("The repository has no openjdk-$major (or newer) package.")
        log("Using openjdk-$chosen")

        val order = LinkedHashSet<String>()
        fun visit(n: String) {
            val p = index[n] ?: return
            if (!order.add(n)) return
            p.deps.forEach { visit(it) }
        }
        visit("openjdk-$chosen")
        visit("ca-certificates-java")

        val done = loadInstalled()
        val todo = order.filter { it == "openjdk-$chosen" || it !in done }
        todo.forEachIndexed { i, name ->
            log("(${i + 1}/${todo.size}) $name")
            val pkg = index.getValue(name)
            val deb = File(Host.tmpDir, "$name.deb")
            fetch(mirror, pkg.file, deb)
            extractDeb(deb)
            deb.delete()
            done.add(name)
            saveInstalled(done)
        }
        val jh = javaHome(chosen) ?: throw IOException("Install finished but no Java was found in ${prefix.path}/lib/jvm")
        log("Java $chosen is ready (${jh.name}).")
        chosen
    }

    private fun parseDeps(s: String): List<String> =
        s.split(',')
            .map { it.trim().substringBefore('|').trim().substringBefore(' ').substringBefore('(').trim() }
            .filter { it.isNotEmpty() }

    private fun loadIndex(cpu: String): Pair<String, Map<String, Pkg>> {
        var last: Exception? = null
        for (m in MIRRORS) {
            try {
                val c = Http.open("$m/dists/stable/main/binary-$cpu/Packages")
                val map = HashMap<String, Pkg>()
                c.inputStream.bufferedReader().use { r ->
                    var name = ""
                    var file = ""
                    var deps = emptyList<String>()
                    fun flush() {
                        if (name.isNotEmpty() && file.isNotEmpty()) map[name] = Pkg(name, file, deps)
                        name = ""
                        file = ""
                        deps = emptyList()
                    }
                    r.forEachLine { line ->
                        when {
                            line.isEmpty() -> flush()
                            line.startsWith("Package: ") -> name = line.substring(9).trim()
                            line.startsWith("Filename: ") -> file = line.substring(10).trim()
                            line.startsWith("Depends: ") -> deps = parseDeps(line.substring(9))
                        }
                    }
                    flush()
                }
                c.disconnect()
                if (map.isNotEmpty()) return m to map
            } catch (e: Exception) {
                last = e
            }
        }
        throw IOException("Could not reach the Termux package repository (${last?.message}).")
    }

    private fun fetch(first: String, file: String, dest: File) {
        var last: Exception? = null
        for (m in listOf(first) + MIRRORS.filter { it != first }) {
            try {
                Http.download("$m/$file", dest)
                return
            } catch (e: Exception) {
                last = e
            }
        }
        throw IOException("Download failed for $file (${last?.message}).")
    }

    // ---- .deb / tar extraction (no external tools needed) ----------------------------------

    private fun extractDeb(deb: File) {
        deb.inputStream().buffered().use { inp ->
            val magic = ByteArray(8)
            if (inp.readFully(magic) < 8 || String(magic) != "!<arch>\n") throw IOException("${deb.name} is not a .deb file")
            val hdr = ByteArray(60)
            while (inp.readFully(hdr) == 60) {
                val name = String(hdr, 0, 16).trim().removeSuffix("/")
                val size = String(hdr, 48, 10).trim().toLong()
                if (name.startsWith("data.tar")) {
                    val body = LimitedInputStream(inp, size)
                    val tar: InputStream = when {
                        name.endsWith(".xz") -> XZInputStream(body)
                        name.endsWith(".gz") -> GZIPInputStream(body)
                        name == "data.tar" -> body
                        else -> throw IOException("Unsupported package compression: $name")
                    }
                    untar(tar)
                    return
                }
                inp.skipFully(size + size % 2)
            }
        }
        throw IOException("No data archive inside ${deb.name}")
    }

    private fun cstr(b: ByteArray, off: Int, len: Int): String {
        var end = off
        while (end < off + len && b[end] != 0.toByte()) end++
        return String(b, off, end - off)
    }

    private fun octal(b: ByteArray, off: Int, len: Int): Long = cstr(b, off, len).trim().ifEmpty { "0" }.toLong(8)

    private fun readText(inp: InputStream, size: Long): String {
        val buf = ByteArray(size.toInt())
        inp.readFully(buf)
        return String(buf).trimEnd('\u0000')
    }

    private fun copyN(inp: InputStream, out: OutputStream, n: Long) {
        val buf = ByteArray(64 * 1024)
        var left = n
        while (left > 0) {
            val r = inp.read(buf, 0, minOf(left, buf.size.toLong()).toInt())
            if (r < 0) throw IOException("Unexpected end of package archive")
            out.write(buf, 0, r)
            left -= r
        }
    }

    /** "./data/data/com.termux/files/usr/bin/java" -> "usr/bin/java"; anything else -> null. */
    private fun mapPath(n: String): String? {
        val p = n.removePrefix("./").removePrefix("/")
        val key = "data/data/com.termux/files/"
        if (!p.startsWith(key)) return null
        return p.removePrefix(key).trimEnd('/').ifEmpty { null }
    }

    private fun chmod(f: File, mode: Int) {
        try {
            Os.chmod(f.path, (mode and 0x1FF) or 0x180)
        } catch (_: Exception) {
        }
    }

    private fun untar(inp: InputStream) {
        val hdr = ByteArray(512)
        var longName: String? = null
        var longLink: String? = null
        val rootPath = root.canonicalPath
        while (inp.readFully(hdr) == 512) {
            if (hdr.all { it == 0.toByte() }) break
            var name = cstr(hdr, 0, 100)
            val mode = octal(hdr, 100, 8).toInt()
            val size = octal(hdr, 124, 12)
            val type = hdr[156].toInt().toChar()
            var link = cstr(hdr, 157, 100)
            if (String(hdr, 257, 5) == "ustar") {
                val pre = cstr(hdr, 345, 155)
                if (pre.isNotEmpty()) name = "$pre/$name"
            }
            val pad = (512 - size % 512) % 512
            when (type) {
                'L' -> {
                    longName = readText(inp, size)
                    inp.skipFully(pad)
                    continue
                }
                'K' -> {
                    longLink = readText(inp, size)
                    inp.skipFully(pad)
                    continue
                }
                'x' -> {
                    val txt = readText(inp, size)
                    inp.skipFully(pad)
                    Regex("(?m)^\\d+ (path|linkpath)=(.*)$").findAll(txt).forEach {
                        if (it.groupValues[1] == "path") longName = it.groupValues[2] else longLink = it.groupValues[2]
                    }
                    continue
                }
                'g' -> {
                    inp.skipFully(size + pad)
                    continue
                }
                else -> {}
            }
            if (longName != null) {
                name = longName!!
                longName = null
            }
            if (longLink != null) {
                link = longLink!!
                longLink = null
            }
            val rel = mapPath(name)
            val target = rel?.let { File(root, it) }
            if (target == null || !target.canonicalPath.startsWith(rootPath)) {
                inp.skipFully(size + pad)
                continue
            }
            when (type) {
                '5' -> target.mkdirs()
                '2' -> {
                    target.parentFile?.mkdirs()
                    target.delete()
                    val dest = if (link.startsWith(TERMUX_FILES)) root.path + link.removePrefix(TERMUX_FILES) else link
                    try {
                        Os.symlink(dest, target.path)
                    } catch (_: Exception) {
                    }
                }
                '1' -> {
                    val src = mapPath(link)?.let { File(root, it) }
                    target.parentFile?.mkdirs()
                    target.delete()
                    if (src != null && src.exists()) {
                        src.copyTo(target, true)
                        chmod(target, mode)
                    }
                }
                '0', '\u0000' -> {
                    target.parentFile?.mkdirs()
                    target.delete()
                    target.outputStream().use { out -> copyN(inp, out, size) }
                    chmod(target, mode)
                    inp.skipFully(pad)
                    continue
                }
                else -> {}
            }
            inp.skipFully(size + pad)
        }
    }
}
