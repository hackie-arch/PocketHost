package app.pockethost.ui

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

private val LightColors = lightColorScheme(
    primary = Color(0xFF00695F),
    onPrimary = Color.White,
    secondary = Color(0xFF8A5A00),
    tertiary = Color(0xFFB26A00),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF6FD3C8),
    onPrimary = Color(0xFF00201D),
    secondary = Color(0xFFE5B567),
    tertiary = Color(0xFFFFB74D),
)

@Composable
fun PocketTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val ctx = LocalContext.current
    val scheme = when {
        Build.VERSION.SDK_INT >= 31 -> if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
        dark -> DarkColors
        else -> LightColors
    }
    MaterialTheme(colorScheme = scheme, content = content)
}
