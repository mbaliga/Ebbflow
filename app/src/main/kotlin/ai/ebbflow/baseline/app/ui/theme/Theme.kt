package ai.ebbflow.baseline.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import com.asystemofcells.hyle.theme.LocalHyleColors
import com.asystemofcells.hyle.theme.darkHyleColors
import com.asystemofcells.hyle.theme.lightHyleColors

/** Hyle's colours, for the kit and for what little Material draws: ripples and text selection. */
@Composable
fun EbbflowTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val c = if (dark) darkHyleColors() else lightHyleColors()
    val scheme = (if (dark) darkColorScheme() else lightColorScheme()).copy(primary = c.textHigh, onPrimary = c.ink, background = c.ink, onBackground = c.textHigh, surface = c.ink, onSurface = c.textHigh, outline = c.outline, error = c.error)
    CompositionLocalProvider(LocalHyleColors provides c) { MaterialTheme(colorScheme = scheme, content = content) }
}
