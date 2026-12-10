package com.devimpact.gamestudio.desktop

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.Color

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
    background = Color(0xFF0D1222),
    onBackground = Color(0xFFE5EAF5),
    surface = Color(0xFF151C30),
    onSurface = Color(0xFFE5EAF5),
    surfaceVariant = Color(0xFF202A43),
    onSurfaceVariant = Color(0xFFAAB6D0),
    surfaceTint = Color(0xFF8FAEFF),
    inverseSurface = Color(0xFFE5EAF5),
    inverseOnSurface = Color(0xFF20283A),
    inversePrimary = Color(0xFF405B91),
    error = Color(0xFFFF8E8E),
    onError = Color(0xFF3B1118),
    errorContainer = Color(0xFF5A252D),
    onErrorContainer = Color(0xFFFFDADB),
    outline = Color(0xFF435171),
    outlineVariant = Color(0xFF2B3651),
    scrim = Color(0x99060A14)
)

@Composable
internal fun DevImpactEditorTheme(content: @Composable () -> Unit) {
    val revision = DesktopPrivacyAccessibilitySettings.revision
    val preferences = DesktopPrivacyAccessibilitySettings.accessibility.preferences()
    val palette = com.devimpact.gamestudio.core.AccessibleColorPalette.forMode(preferences.colorVisionMode)
    val base = MaterialTheme.typography
    val scale = preferences.textScale
    fun androidx.compose.ui.text.TextStyle.scaled() = copy(fontSize = fontSize * scale, lineHeight = lineHeight * scale)
    val typography = base.copy(
        displayLarge = base.displayLarge.scaled(), displayMedium = base.displayMedium.scaled(), displaySmall = base.displaySmall.scaled(),
        headlineLarge = base.headlineLarge.scaled(), headlineMedium = base.headlineMedium.scaled(), headlineSmall = base.headlineSmall.scaled(),
        titleLarge = base.titleLarge.scaled(), titleMedium = base.titleMedium.scaled(), titleSmall = base.titleSmall.scaled(),
        bodyLarge = base.bodyLarge.scaled(), bodyMedium = base.bodyMedium.scaled(), bodySmall = base.bodySmall.scaled(),
        labelLarge = base.labelLarge.scaled(), labelMedium = base.labelMedium.scaled(), labelSmall = base.labelSmall.scaled()
    )
    val accessibleColors = DevImpactEditorColors.copy(
        primary = Color(palette.information), secondary = Color(palette.success),
        tertiary = Color(palette.warning), error = Color(palette.danger)
    )
    MaterialTheme(
        colorScheme = accessibleColors,
        typography = typography,
        shapes = androidx.compose.material3.Shapes(
            small = RoundedCornerShape(5.dp),
            medium = RoundedCornerShape(8.dp),
            large = RoundedCornerShape(11.dp)
        ),
        content = content
    )
}
