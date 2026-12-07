package com.devimpact.gamestudio.desktop

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * Shared desktop editor palette inspired by professional game-engine workspaces.
 * Keep the same colors in the main window and every detached editor window.
 */
private val DevImpactEditorColors = darkColorScheme(
    primary = Color(0xFF8FAEFF),
    onPrimary = Color(0xFF10182B),
    primaryContainer = Color(0xFF2D416F),
    onPrimaryContainer = Color(0xFFDCE6FF),
    secondary = Color(0xFFA9B9E5),
    onSecondary = Color(0xFF18213A),
    secondaryContainer = Color(0xFF29395F),
    onSecondaryContainer = Color(0xFFDCE5FF),
    tertiary = Color(0xFF86C8C2),
    onTertiary = Color(0xFF102523),
    tertiaryContainer = Color(0xFF234844),
    onTertiaryContainer = Color(0xFFC5F2EC),
    background = Color(0xFF3A3A3A),
    onBackground = Color(0xFFE5EAF5),
    surface = Color(0xFF303030),
    onSurface = Color(0xFFE5EAF5),
    surfaceVariant = Color(0xFF454545),
    onSurfaceVariant = Color(0xFFAAB6D0),
    surfaceTint = Color(0xFF8FAEFF),
    inverseSurface = Color(0xFFE5EAF5),
    inverseOnSurface = Color(0xFF20283A),
    inversePrimary = Color(0xFF405B91),
    error = Color(0xFFFF8E8E),
    onError = Color(0xFF3B1118),
    errorContainer = Color(0xFF5A252D),
    onErrorContainer = Color(0xFFFFDADB),
    outline = Color(0xFF777777),
    outlineVariant = Color(0xFF606060),
    scrim = Color(0x99060A14)
)

@Composable
internal fun DevImpactEditorTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = DevImpactEditorColors,
        shapes = androidx.compose.material3.Shapes(
            small = RoundedCornerShape(5.dp),
            medium = RoundedCornerShape(8.dp),
            large = RoundedCornerShape(11.dp)
        ),
        content = content
    )
}
