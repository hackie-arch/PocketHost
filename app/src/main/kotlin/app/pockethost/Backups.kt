package app.pockethost

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** Zips the server folder (worlds, plugins, settings) - safe to run while the server is up. */
object Backups {
    // Re-created automatically or just big: skipped at the top level of the server folder.
    private val SKIP = setOf("logs", "cache", "libraries", "versions", "crash-reports", ".paper-remapped")

    fun list(): List<File> =
        (Host.backupDir.listFiles { f -> f.extension == "zip" } ?: emptyArray()).sortedByDescending { it.lastModified() }

    fun lastTime(): Long = list().firstOrNull()?.lastModified() ?: 0L

    suspend fun create(label: String = "manual"): File = withContext(Dispatchers.IO) {
        val running = Host.state.value == RunState.RUNNING
        if (running) {
            // Flush the world to disk and pause autosave while we copy it.
            coroutineScope {
                val saved = async(start = CoroutineStart.UNDISPATCHED) {
                    withTimeoutOrNull(30_000) {
                        Host.lines.first { it.contains("Saved the game") || it.contains("Saved the world") }
                    }
                }
                Server.send("save-off")
                Server.send("save-all flush")
                saved.await()
            }
        }
        try {
            val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
            val out = File(Host.backupDir, "backup-$stamp-$label.zip")
            val tmp = File(out.path + ".part")
            try {
                ZipOutputStream(tmp.outputStream().buffered()).use { z -> zipDir(Host.serverDir, "", z, true) }
                if (!tmp.renameTo(out)) throw IOException("Could not save the backup")
            } finally {
                tmp.delete() // no-op after a successful rename
            }
            prune()
            out
        } finally {
            if (running) Server.send("save-on")
        }
    }

    private fun zipDir(dir: File, prefix: String, z: ZipOutputStream, top: Boolean) {
        val files = dir.listFiles() ?: return
        for (f in files) {
            if (top && (f.name in SKIP || (f.isFile && f.extension == "jar"))) continue
            val entry = prefix + f.name
            if (f.isDirectory) {
                zipDir(f, "$entry/", z, false)
            } else {
                try {
                    z.putNextEntry(ZipEntry(entry).also { it.time = f.lastModified() })
                    f.inputStream().use { it.copyTo(z) }
                    z.closeEntry()
                } catch (_: IOException) {
                    // a file that vanished or is locked: skip it, keep the rest
                }
            }
        }
    }

    private fun prune() {
        val keep = Cfg.backupKeep.coerceAtLeast(1)
        list().drop(keep).forEach { it.delete() }
    }

    /** Replaces the worlds with the ones in [file]. The server must be stopped. */
    suspend fun restore(file: File) = withContext(Dispatchers.IO) {
        if (Host.state.value != RunState.STOPPED) throw IOException("Stop the server first")
        val dir = Host.serverDir
        val base = dir.canonicalPath + File.separator
        val level = Props.get("level-name", "world")
        listOf(level, "${level}_nether", "${level}_the_end").forEach { File(dir, it).deleteRecursively() }
        ZipInputStream(file.inputStream().buffered()).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                val target = File(dir, e.name)
                if (!target.canonicalPath.startsWith(base)) continue // ignore paths that escape the folder
                if (e.isDirectory) {
                    target.mkdirs()
                } else {
                    target.parentFile?.mkdirs()
                    target.outputStream().use { z.copyTo(it) }
                }
            }
        }
    }
}
