package app.pockethost

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import app.pockethost.ui.BackupsScreen
import app.pockethost.ui.ConsoleScreen
import app.pockethost.ui.HomeScreen
import app.pockethost.ui.PluginsScreen
import app.pockethost.ui.PocketTheme
import app.pockethost.ui.SetupScreen

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { PocketTheme { AppRoot() } }
    }
}

@Composable
private fun AppRoot() {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val keyboardOpen = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    val tabs = listOf(
        "Home" to Icons.Filled.Home,
        "Console" to Icons.Filled.Edit,
        "Plugins" to Icons.Filled.Build,
        "Backups" to Icons.Filled.DateRange,
        "Setup" to Icons.Filled.Settings,
    )
    Scaffold(
        bottomBar = {
            if (!keyboardOpen) {
                NavigationBar {
                    tabs.forEachIndexed { i, (label, icon) ->
                        NavigationBarItem(
                            selected = tab == i,
                            onClick = { tab = i },
                            icon = { Icon(icon, contentDescription = label) },
                            label = { Text(label, maxLines = 1) },
                        )
                    }
                }
            }
        },
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            when (tab) {
                0 -> HomeScreen(goSetup = { tab = 4 })
                1 -> ConsoleScreen()
                2 -> PluginsScreen()
                3 -> BackupsScreen()
                else -> SetupScreen()
            }
        }
    }
}
