package ai.ebbflow.baseline.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import com.asystemofcells.hyle.RadiantHues
import com.asystemofcells.hyle.theme.LocalHyleColors
import com.asystemofcells.hyle.theme.LocalHyleRoles
import com.asystemofcells.hyle.theme.darkHyleColors
import com.asystemofcells.hyle.theme.darkHyleRoles
import com.asystemofcells.hyle.theme.lightHyleColors
import com.asystemofcells.hyle.theme.lightHyleRoles

/** Radium: Hyle's glow for what is of-here, computed on this phone. Ebbflow computes everything here. */
val Radium = Color(RadiantHues.RADIUM)

/**
 * Ebbflow wears Hyle: Hyle's colours and roles are provided to every Hyle component, and Material 3
 * (used only for text styles and the odd platform widget) is mapped onto the same palette.
 */
@Composable
fun EbbflowTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val hyle = if (darkTheme) darkHyleColors() else lightHyleColors()
    val roles = if (darkTheme) darkHyleRoles() else lightHyleRoles()
    val scheme = if (darkTheme) {
        darkColorScheme(
            primary = hyle.violet, onPrimary = hyle.onViolet, background = hyle.ink, onBackground = hyle.textHigh,
            surface = hyle.ink, onSurface = hyle.textHigh, surfaceVariant = hyle.raised, onSurfaceVariant = hyle.textMid,
            outline = hyle.outline, error = hyle.error,
        )
    } else {
        lightColorScheme(
            primary = hyle.violet, onPrimary = hyle.onViolet, background = hyle.ink, onBackground = hyle.textHigh,
            surface = hyle.ink, onSurface = hyle.textHigh, surfaceVariant = hyle.raised, onSurfaceVariant = hyle.textMid,
            outline = hyle.outline, error = hyle.error,
        )
    }
    CompositionLocalProvider(LocalHyleColors provides hyle, LocalHyleRoles provides roles) {
        MaterialTheme(colorScheme = scheme, content = content)
    }
}
