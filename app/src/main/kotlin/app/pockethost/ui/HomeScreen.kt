package app.pockethost.ui

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import app.pockethost.Cfg
import app.pockethost.Host
import app.pockethost.Monitor
import app.pockethost.Props
import app.pockethost.RunState
import app.pockethost.Server
import app.pockethost.ServerService
import app.pockethost.Tunnel
import app.pockethost.fmtUptime
import app.pockethost.lanAddress
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@Composable
fun HomeScreen(goSetup: () -> Unit) {
    val ctx = LocalContext.current
    val clip = LocalClipboardManager.current
    val state by Host.state.collectAsState()
    val stats by Host.stats.collectAsState()
    val players by Host.players.collectAsState()
    val pub by Host.publicAddr.collectAsState()
    val tunnelMsg by Host.tunnelStatus.collectAsState()
    val started by Host.startedAt.collectAsState()
    var tunnelOn by remember { mutableStateOf(Cfg.tunnelOn) }
    var askTunnel by remember { mutableStateOf(false) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val problem = remember(state) { if (state == RunState.STOPPED) Server.check() else null }
    val lan = remember(state) { lanAddress() }
    val port = remember(state) { Props.port }

    LaunchedEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis()
            delay(1000)
        }
    }
    // While the server is off the background service isn't sampling, so sample here.
    LaunchedEffect(state) {
        while (state == RunState.STOPPED) {
            Host.stats.value = withContext(Dispatchers.Default) { Monitor.read(null) }
            delay(5000)
        }
    }

    val setTunnel: (Boolean) -> Unit = { on ->
        tunnelOn = on
        Cfg.tunnelOn = on
        if (on && state == RunState.RUNNING) Tunnel.start(Props.port)
        if (!on) Tunnel.stop()
    }

    val label = when (state) {
        RunState.STOPPED -> "Stopped"
        RunState.STARTING -> "Starting…"
        RunState.RUNNING -> "Running"
        RunState.STOPPING -> "Stopping…"
    }
    val dot = when (state) {
        RunState.STOPPED -> MaterialTheme.colorScheme.outline
        RunState.RUNNING -> Color(0xFF2EAD6A)
        else -> MaterialTheme.colorScheme.tertiary
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(28.dp),
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(Modifier.size(12.dp).background(dot, CircleShape))
                    Text(label, style = MaterialTheme.typography.headlineMedium)
                }
                if (state == RunState.RUNNING) {
                    Text("Up ${fmtUptime(now - started)}", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (problem != null) {
                    Text(problem, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    TextButton(onClick = goSetup, contentPadding = PaddingValues(0.dp)) { Text("Open Setup") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    when (state) {
                        RunState.STOPPED -> Button(onClick = { startServer(ctx, goSetup) }) { Text("Start server") }
                        RunState.STARTING, RunState.RUNNING -> {
                            Button(
                                onClick = { Server.stop() },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.error,
                                    contentColor = MaterialTheme.colorScheme.onError,
                                ),
                            ) { Text("Stop") }
                            if (state == RunState.RUNNING) {
                                OutlinedButton(onClick = { Server.restart() }) { Text("Restart") }
                            }
                        }
                        RunState.STOPPING -> OutlinedButton(onClick = { Server.kill() }) { Text("Force stop") }
                    }
                }
            }
        }

        item {
            Section("Connect") {
                InfoRow("Same Wi-Fi", if (lan != null) "$lan:$port" else "not connected")
                SwitchRow(
                    label = "Public address",
                    checked = tunnelOn,
                    hint = "Friends can join from anywhere, no port forwarding",
                    onChange = { on -> if (on && !Cfg.tunnelAck) askTunnel = true else setTunnel(on) },
                )
                if (tunnelOn) {
                    val shown = pub
                    if (shown != null) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(shown, style = MaterialTheme.typography.titleMedium)
                            TextButton(onClick = {
                                clip.setText(AnnotatedString(shown))
                                toast(ctx, "Copied")
                            }) { Text("Copy") }
                        }
                    } else if (tunnelMsg.isNotEmpty()) {
                        Text(tunnelMsg, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else if (state != RunState.RUNNING) {
                        Text(
                            "The address appears once the server is running.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        item {
            Section("Players") {
                if (players.isEmpty()) {
                    Text(
                        if (state == RunState.RUNNING) "Nobody online" else "Server is off",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    Text(players.sorted().joinToString(", "))
                }
            }
        }

        item {
            Section("Phone") {
                InfoRow("Battery", "${stats.batteryPct}%" + (if (stats.charging) " (charging)" else ""))
                InfoRow(
                    "Temperature",
                    "%.1f °C".format(stats.batteryTemp) + (if (stats.thermal.isNotEmpty()) " · ${stats.thermal}" else ""),
                )
                InfoRow("Free memory", "${stats.ramFreeMb} of ${stats.ramTotalMb} MB")
                if (state != RunState.STOPPED) {
                    InfoRow("Server memory", stats.serverRssMb?.let { "$it MB" } ?: "–")
                    InfoRow("Server CPU", stats.serverCpuPct?.let { "$it%" } ?: "–")
                }
            }
        }
    }

    if (askTunnel) {
        AlertDialog(
            onDismissRequest = { askTunnel = false },
            title = { Text("Open your server to the internet?") },
            text = {
                Text(
                    "A public relay forwards players to your phone. Keep online-mode on and consider " +
                        "turning the whitelist on (Setup tab) so only people you trust can join.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    Cfg.tunnelAck = true
                    askTunnel = false
                    setTunnel(true)
                }) { Text("Turn on") }
            },
            dismissButton = { TextButton(onClick = { askTunnel = false }) { Text("Cancel") } },
        )
    }
}

private fun startServer(ctx: Context, goSetup: () -> Unit) {
    val err = Server.check()
    if (err != null) {
        toast(ctx, err)
        if (!Server.isActive()) goSetup()
        return
    }
    ServerService.start(ctx)
}
