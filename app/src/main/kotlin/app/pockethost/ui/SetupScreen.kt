package app.pockethost.ui

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.pockethost.Catalog
import app.pockethost.Cfg
import app.pockethost.Fs
import app.pockethost.Host
import app.pockethost.JavaRuntime
import app.pockethost.Props
import app.pockethost.RunState
import app.pockethost.Server
import app.pockethost.Setup
import app.pockethost.Software
import app.pockethost.fmtSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

private val TEXT_OPTIONS = listOf(
    "motd" to "Server name (MOTD)",
    "max-players" to "Max players",
    "view-distance" to "View distance (chunks)",
    "simulation-distance" to "Simulation distance (chunks)",
    "difficulty" to "Difficulty (peaceful, easy, normal, hard)",
    "gamemode" to "Game mode (survival, creative, adventure)",
)
private val SWITCH_OPTIONS = listOf(
    "online-mode" to "Verify players with Mojang (online-mode)",
    "white-list" to "Whitelist: only listed players can join",
    "pvp" to "Player vs player",
)
private val DEFAULTS = listOf(
    "motd" to "PocketHost server",
    "max-players" to "10",
    "view-distance" to "6",
    "simulation-distance" to "4",
    "difficulty" to "easy",
    "gamemode" to "survival",
    "online-mode" to "true",
    "white-list" to "false",
    "pvp" to "true",
)

@Composable
fun SetupScreen() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val uriHandler = LocalUriHandler.current
    val busy by Setup.busy.collectAsState()
    val output by Setup.output.collectAsState()
    val runState by Host.state.collectAsState()
    val idle = busy == null && runState == RunState.STOPPED

    var tick by remember { mutableIntStateOf(0) }
    var sw by remember { mutableStateOf(runCatching { Software.valueOf(Cfg.softwareName) }.getOrDefault(Software.PAPER)) }
    var versions by remember { mutableStateOf<List<String>>(emptyList()) }
    var version by remember { mutableStateOf(Cfg.mcVersion) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var javaMajor by remember { mutableIntStateOf(Cfg.javaMajor) }
    var eula by remember { mutableStateOf(Cfg.eula) }
    var autoRestart by remember { mutableStateOf(Cfg.autoRestart) }
    var maxTemp by remember { mutableIntStateOf(Cfg.maxTempC) }
    var minBattery by remember { mutableIntStateOf(Cfg.minBattery) }
    var relay by remember { mutableStateOf(Cfg.tunnelHost) }
    var relayPort by remember { mutableStateOf(Cfg.tunnelPort.toString()) }

    val totalMb = remember {
        val mi = ActivityManager.MemoryInfo()
        (ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(mi)
        (mi.totalMem / 1048576).toInt()
    }
    val maxRam = remember { ((totalMb * 0.75).toInt() / 256 * 256).coerceAtLeast(1024) }
    var ram by remember { mutableFloatStateOf(Cfg.ramMb.coerceIn(512, maxRam).toFloat()) }
    var props by remember(tick) { mutableStateOf(Props.getAll(*DEFAULTS.toTypedArray())) }

    // Refresh what's shown after an install job finishes.
    LaunchedEffect(busy) {
        tick++
        javaMajor = Cfg.javaMajor
        version = Cfg.mcVersion.ifEmpty { version }
    }
    LaunchedEffect(sw) {
        loadError = null
        versions = emptyList()
        if (sw == Software.CUSTOM) return@LaunchedEffect
        try {
            versions = Catalog.versions(sw)
            if (version !in versions && versions.isNotEmpty()) version = versions.first()
        } catch (e: Exception) {
            loadError = "Could not load versions: ${e.message}"
        }
    }

    val jarPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch {
                try {
                    withContext(Dispatchers.IO) { Fs.copyUri(ctx, uri, Server.jar()) }
                    Cfg.softwareName = Software.CUSTOM.name
                    Cfg.mcVersion = ""
                    if (Cfg.javaMajor == 0) Cfg.javaMajor = 21
                    javaMajor = Cfg.javaMajor
                    tick++
                    toast(ctx, "Server file added")
                } catch (e: Exception) {
                    toast(ctx, "Could not add file: ${e.message}")
                }
            }
        }
    }

    val serverInfo = remember(tick) {
        if (!Server.jar().exists()) {
            "No server installed yet"
        } else {
            val name = runCatching { Software.valueOf(Cfg.softwareName).label }.getOrDefault("Custom")
            "Installed: $name ${Cfg.mcVersion} (${fmtSize(Server.jar().length())})".replace("  ", " ")
        }
    }
    val installedJava = remember(tick) { JavaRuntime.installed() }
    val javaOk = remember(tick, javaMajor) { javaMajor > 0 && JavaRuntime.javaHome(javaMajor) != null }
    val javaSize = remember(tick) { fmtSize(JavaRuntime.size()) }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(28.dp),
    ) {
        Text(
            "New here? Do steps 1 to 3 in order, then tap Start on the Home tab. " +
                "Keep this screen open while downloading.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Section("1 · Server") {
            Picker("Software", sw.label, Software.entries.map { it.label }, enabled = idle) { picked ->
                sw = Software.entries.first { it.label == picked }
            }
            Text(sw.note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (sw == Software.CUSTOM) {
                OutlinedButton(onClick = { jarPicker.launch(arrayOf("*/*")) }, enabled = idle) { Text("Choose server .jar…") }
                Picker("Java", if (javaMajor > 0) javaMajor.toString() else "21", listOf("17", "21", "25"), enabled = idle) {
                    javaMajor = it.toInt()
                    Cfg.javaMajor = javaMajor
                }
            } else {
                val err = loadError
                if (err != null) {
                    Text(err, color = MaterialTheme.colorScheme.error)
                } else {
                    Picker("Minecraft", version.ifEmpty { "loading…" }, versions, enabled = idle && versions.isNotEmpty()) {
                        version = it
                    }
                }
                Button(
                    onClick = { Setup.installServer(sw, version) },
                    enabled = idle && version.isNotEmpty() && loadError == null,
                ) { Text(if (Server.jar().exists()) "Update / reinstall" else "Download and install") }
            }
            Text(serverInfo, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        Section("2 · Java") {
            InfoRow("Installed", if (installedJava.isEmpty()) "none" else installedJava.joinToString { "Java $it" })
            InfoRow("Needed", if (javaMajor > 0) "Java $javaMajor" else "choose a server first")
            InfoRow("Disk used", javaSize)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { Setup.installJava(javaMajor) }, enabled = idle && javaMajor > 0) {
                    Text(if (javaOk) "Reinstall Java" else "Install Java")
                }
                OutlinedButton(onClick = { Setup.testJava() }, enabled = idle && javaOk) { Text("Test") }
                TextButton(onClick = { Setup.removeJava() }, enabled = idle && installedJava.isNotEmpty()) { Text("Remove") }
            }
            Text(
                "Java comes from the Termux package repository (needs roughly 300 MB of free space).",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        val job = busy
        if (job != null || output.isNotEmpty()) {
            Section(job ?: "Last result") {
                if (job != null) LinearProgressIndicator(Modifier.fillMaxWidth())
                Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(8.dp)) {
                    Text(
                        output.ifEmpty { "…" },
                        Modifier.padding(10.dp).fillMaxWidth(),
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                    )
                }
            }
        }

        Section("3 · Minecraft EULA") {
            SwitchRow("I accept the Minecraft EULA", eula, onChange = {
                eula = it
                Cfg.eula = it
            })
            TextButton(onClick = { uriHandler.openUri("https://aka.ms/MinecraftEULA") }, contentPadding = PaddingValues(0.dp)) {
                Text("Read the EULA")
            }
        }

        Section("Performance") {
            Text("Memory for the server: ${ram.toInt()} MB (phone has $totalMb MB)")
            Slider(
                value = ram,
                onValueChange = { ram = (it / 256f).roundToInt() * 256f },
                onValueChangeFinished = { Cfg.ramMb = ram.toInt() },
                valueRange = 512f..maxRam.toFloat(),
            )
            Text(
                "Leave plenty free for Android. Lower the view distance below if the server lags.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        Section("Phone protection") {
            Text("Stop the server if the battery reaches $maxTemp °C")
            Slider(
                value = maxTemp.toFloat(),
                onValueChange = { maxTemp = it.roundToInt() },
                onValueChangeFinished = { Cfg.maxTempC = maxTemp },
                valueRange = 38f..55f,
            )
            Text("Stop when battery is below $minBattery% and not charging")
            Slider(
                value = minBattery.toFloat(),
                onValueChange = { minBattery = it.roundToInt() },
                onValueChangeFinished = { Cfg.minBattery = minBattery },
                valueRange = 5f..50f,
            )
            SwitchRow("Restart after a crash", autoRestart, hint = "Up to 3 times per 10 minutes", onChange = {
                autoRestart = it
                Cfg.autoRestart = it
            })
            OutlinedButton(onClick = {
                try {
                    ctx.startActivity(
                        Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${ctx.packageName}"))
                    )
                } catch (e: Exception) {
                    runCatching { ctx.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
                }
            }) { Text("Allow running in the background") }
        }

        Section("Server options") {
            TEXT_OPTIONS.forEach { (k, label) ->
                OutlinedTextField(
                    value = props[k] ?: "",
                    onValueChange = { props = props + (k to it) },
                    label = { Text(label) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            SWITCH_OPTIONS.forEach { (k, label) ->
                SwitchRow(label, props[k] == "true", onChange = { props = props + (k to it.toString()) })
            }
            Button(onClick = {
                Props.set(props)
                toast(ctx, "Saved. Restart the server to apply.")
            }) { Text("Save options") }
            Text(
                "With the whitelist on, add friends from the Console tab: whitelist add <name>",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        Section("Public address") {
            Text(
                "Switch it on from the Home tab. It uses a free open-source relay (bore), so friends can join without port forwarding.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedTextField(
                value = relay,
                onValueChange = {
                    relay = it
                    Cfg.tunnelHost = it
                },
                label = { Text("Relay server") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = relayPort,
                onValueChange = { v ->
                    relayPort = v.filter { it.isDigit() }.take(5)
                    Cfg.tunnelPort = relayPort.toIntOrNull() ?: 0
                },
                label = { Text("Preferred port (0 = random)") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}
