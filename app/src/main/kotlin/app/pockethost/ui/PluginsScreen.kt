package app.pockethost.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.pockethost.Cfg
import app.pockethost.Fs
import app.pockethost.Hit
import app.pockethost.Host
import app.pockethost.Modrinth
import app.pockethost.Software
import app.pockethost.fmtSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

@Composable
fun PluginsScreen() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val sw = remember { runCatching { Software.valueOf(Cfg.softwareName) }.getOrDefault(Software.PAPER) }
    val supported = Modrinth.loaders(sw).isNotEmpty()
    val kind = if (sw == Software.FABRIC) "mod" else "plugin"
    val dir = remember { File(Host.serverDir, if (sw == Software.FABRIC) "mods" else "plugins") }
    var tick by remember { mutableIntStateOf(0) }
    val files = remember(tick) {
        (dir.listFiles { f -> f.name.endsWith(".jar") || f.name.endsWith(".jar.disabled") } ?: emptyArray())
            .sortedBy { it.name.lowercase() }
    }
    var query by remember { mutableStateOf("") }
    var hits by remember { mutableStateOf<List<Hit>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }
    var searched by remember { mutableStateOf(false) }
    var toDelete by remember { mutableStateOf<File?>(null) }

    fun search() {
        scope.launch {
            busy = true
            try {
                hits = Modrinth.search(query, sw, Cfg.mcVersion)
                searched = true
            } catch (e: Exception) {
                toast(ctx, "Search failed: ${e.message}")
            } finally {
                busy = false
            }
        }
    }

    fun install(h: Hit) {
        scope.launch {
            busy = true
            try {
                val name = Modrinth.install(h, sw, Cfg.mcVersion, dir)
                tick++
                toast(ctx, "Installed $name. Restart the server to load it.")
            } catch (e: Exception) {
                toast(ctx, e.message ?: "Install failed")
            } finally {
                busy = false
            }
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        val name = Fs.displayName(ctx, uri)
                        if (!name.endsWith(".jar")) throw IOException("Pick a .jar file")
                        Fs.copyUri(ctx, uri, File(dir, name))
                    }
                    tick++
                    toast(ctx, "Added. Restart the server to load it.")
                } catch (e: Exception) {
                    toast(ctx, "Could not add file: ${e.message}")
                }
            }
        }
    }

    LaunchedEffect(Unit) { if (supported) search() }

    if (!supported) {
        Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Plugins and mods", style = MaterialTheme.typography.titleMedium)
            Text(
                "${sw.label} servers can't load plugins or mods. Pick Paper, Purpur or Fabric in the Setup tab.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        return
    }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Section("Installed ${kind}s") {
                if (files.isEmpty()) {
                    Text("Nothing installed yet.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                OutlinedButton(onClick = { picker.launch(arrayOf("*/*")) }) { Text("Add a .jar from this phone…") }
                Text(
                    "Restart the server after adding, removing or switching ${kind}s.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        items(files) { f ->
            val on = f.name.endsWith(".jar")
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(f.name.removeSuffix(".disabled"), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        fmtSize(f.length()) + (if (on) "" else " · off"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(checked = on, onCheckedChange = { want ->
                    val target = if (want) f.name.removeSuffix(".disabled") else f.name + ".disabled"
                    f.renameTo(File(dir, target))
                    tick++
                })
                IconButton(onClick = { toDelete = f }) { Icon(Icons.Filled.Delete, contentDescription = "Delete") }
            }
        }
        item { HorizontalDivider() }
        item {
            Section("Find ${kind}s on Modrinth") {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        placeholder = { Text("Search") },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { search() }),
                    )
                    Button(onClick = { search() }, enabled = !busy) { Text("Go") }
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(
                    "Showing ${kind}s for ${Cfg.mcVersion.ifEmpty { "any version" }}. " +
                        "Libraries a ${kind} depends on are not installed automatically.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        items(hits) { h ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(end = 8.dp)) {
                    Text(h.title, style = MaterialTheme.typography.titleSmall)
                    Text(
                        h.description,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Button(onClick = { install(h) }, enabled = !busy) { Text("Install") }
            }
        }
        if (searched && hits.isEmpty()) {
            item { Text("No results.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }

    toDelete?.let { f ->
        AlertDialog(
            onDismissRequest = { toDelete = null },
            title = { Text("Delete ${f.name.removeSuffix(".disabled")}?") },
            confirmButton = {
                TextButton(onClick = {
                    f.delete()
                    toDelete = null
                    tick++
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { toDelete = null }) { Text("Cancel") } },
        )
    }
}
