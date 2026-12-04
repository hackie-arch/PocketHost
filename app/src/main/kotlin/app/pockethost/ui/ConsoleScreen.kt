package app.pockethost.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.pockethost.Host
import app.pockethost.RunState
import app.pockethost.Server

private val QUICK = listOf("list", "save-all", "time set day", "weather clear", "whitelist list")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConsoleScreen() {
    val lines by Host.log.collectAsState()
    val state by Host.state.collectAsState()
    var cmd by remember { mutableStateOf("") }
    val list = rememberLazyListState()
    var follow by remember { mutableStateOf(true) }
    val on = state != RunState.STOPPED

    // Keep following new output, unless the user scrolled up to read.
    LaunchedEffect(list) {
        snapshotFlow { list.isScrollInProgress }.collect { moving ->
            if (!moving) follow = !list.canScrollForward
        }
    }
    LaunchedEffect(lines) {
        if (follow && lines.isNotEmpty()) list.scrollToItem(lines.lastIndex)
    }

    fun send() {
        val c = cmd.trim().removePrefix("/")
        if (c.isNotEmpty()) {
            Server.send(c)
            cmd = ""
        }
    }

    Column(Modifier.fillMaxSize().imePadding()) {
        LazyColumn(
            state = list,
            modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp),
        ) {
            items(lines.size) { i ->
                val l = lines[i]
                Text(
                    l,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                    color = lineColor(l),
                )
            }
        }
        LazyRow(
            contentPadding = PaddingValues(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(QUICK) { c ->
                AssistChip(onClick = { Server.send(c) }, label = { Text(c) }, enabled = on)
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = cmd,
                onValueChange = { cmd = it },
                modifier = Modifier.weight(1f),
                singleLine = true,
                enabled = on,
                placeholder = { Text(if (on) "Type a command" else "Server is off") },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { send() }),
            )
            Button(onClick = { send() }, enabled = on) { Text("Send") }
        }
    }
}

@Composable
private fun lineColor(l: String): Color {
    val cs = MaterialTheme.colorScheme
    return when {
        l.startsWith("[PocketHost]") -> cs.primary
        l.startsWith("> ") -> cs.secondary
        l.contains("ERROR") || l.contains("Exception") || l.contains("FATAL") -> cs.error
        l.contains("WARN") -> cs.tertiary
        else -> cs.onSurface
    }
}
