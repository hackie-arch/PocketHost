package app.pockethost.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.pockethost.Backups
import app.pockethost.Cfg
import app.pockethost.Fs
import app.pockethost.Host
import app.pockethost.RunState
import app.pockethost.fmtSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val INTERVALS = listOf(0 to "Off", 1 to "Every hour", 3 to "Every 3 hours", 6 to "Every 6 hours", 12 to "Every 12 hours", 24 to "Every day")
private val KEEP = listOf(3, 5, 10, 20)

@Composable
fun BackupsScreen() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by Host.state.collectAsState()
    var tick by remember { mutableIntStateOf(0) }
    val files = remember(tick) { Backups.list() }
    var busy by remember { mutableStateOf(false) }
    var hours by remember { mutableIntStateOf(Cfg.backupHours) }
    var keep by remember { mutableIntStateOf(Cfg.backupKeep) }
    var restoreTarget by remember { mutableStateOf<File?>(null) }
    var deleteTarget by remember { mutableStateOf<File?>(null) }
    var exportTarget by remember { mutableStateOf<File?>(null) }
    val fmt = remember { SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()) }

    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        val f = exportTarget
        if (uri != null && f != null) {
            scope.launch {
                try {
                    withContext(Dispatchers.IO) { Fs.copyTo(ctx, f, uri) }
                    toast(ctx, "Exported")
                } catch (e: Exception) {
                    toast(ctx, "Export failed: ${e.message}")
                }
            }
        }
    }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        Fs.copyUri(ctx, uri, File(Host.backupDir, "imported-" + System.currentTimeMillis() + ".zip"))
                    }
                    tick++
                    toast(ctx, "Imported")
                } catch (e: Exception) {
                    toast(ctx, "Import failed: ${e.message}")
                }
            }
        }
    }

    fun backupNow() {
        scope.launch {
            busy = true
            try {
                Backups.create("manual")
                tick++
                toast(ctx, "Backup saved")
            } catch (e: Exception) {
                toast(ctx, "Backup failed: ${e.message}")
            } finally {
                busy = false
            }
        }
    }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        item {
            Section("Back up") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { backupNow() }, enabled = !busy) { Text("Back up now") }
                    OutlinedButton(onClick = { importer.launch(arrayOf("*/*")) }) { Text("Import…") }
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(
                    "Includes worlds, plugins and settings. Safe to run while the server is on.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        item {
            Section("Automatic backups") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Picker("Schedule", INTERVALS.firstOrNull { it.first == hours }?.second ?: "Off", INTERVALS.map { it.second }) { picked ->
                        hours = INTERVALS.first { it.second == picked }.first
                        Cfg.backupHours = hours
                    }
                    Picker("Keep", "last $keep", KEEP.map { "last $it" }) { picked ->
                        keep = picked.removePrefix("last ").toInt()
                        Cfg.backupKeep = keep
                    }
                }
                Text(
                    "Scheduled backups run while the server is running.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        item { Text("Saved backups", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary) }
        if (files.isEmpty()) {
            item { Text("No backups yet.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        items(files) { f ->
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(f.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    "${fmt.format(Date(f.lastModified()))} · ${fmtSize(f.length())}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = { restoreTarget = f }, enabled = state == RunState.STOPPED && !busy) { Text("Restore") }
                    TextButton(onClick = {
                        exportTarget = f
                        exporter.launch(f.name)
                    }) { Text("Export") }
                    TextButton(onClick = { deleteTarget = f }) { Text("Delete") }
                }
            }
        }
    }

    restoreTarget?.let { f ->
        AlertDialog(
            onDismissRequest = { restoreTarget = null },
            title = { Text("Restore this backup?") },
            text = { Text("This replaces the current world with the one in ${f.name}. Back up first if you want to keep it.") },
            confirmButton = {
                TextButton(onClick = {
                    restoreTarget = null
                    scope.launch {
                        busy = true
                        try {
                            Backups.restore(f)
                            toast(ctx, "Restored")
                        } catch (e: Exception) {
                            toast(ctx, "Restore failed: ${e.message}")
                        } finally {
                            busy = false
                        }
                    }
                }) { Text("Restore") }
            },
            dismissButton = { TextButton(onClick = { restoreTarget = null }) { Text("Cancel") } },
        )
    }

    deleteTarget?.let { f ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("Delete this backup?") },
            text = { Text(f.name) },
            confirmButton = {
                TextButton(onClick = {
                    f.delete()
                    deleteTarget = null
                    tick++
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { deleteTarget = null }) { Text("Cancel") } },
        )
    }
}
