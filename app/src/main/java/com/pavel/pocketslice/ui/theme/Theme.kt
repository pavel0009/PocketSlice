package com.pavel.pocketslice.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.sp

/** Bambu Studio's dark theme colours. */
object BambuColors {
    val Green = Color(0xFF00AE42)
    val GreenDark = Color(0xFF008F36)
    val Background = Color(0xFF1E1F22)
    val Panel = Color(0xFF2B2D30)
    val PanelRaised = Color(0xFF34363A)
    val Divider = Color(0xFF3C3F44)
    val Text = Color(0xFFE6E6E6)
    val TextDim = Color(0xFF9DA0A6)
    val Warning = Color(0xFFFFA500)
    val Error = Color(0xFFE5484D)
}

private val scheme = darkColorScheme(
    primary = BambuColors.Green,
    onPrimary = Color.White,
    secondary = BambuColors.GreenDark,
    background = BambuColors.Background,
    onBackground = BambuColors.Text,
    surface = BambuColors.Panel,
    onSurface = BambuColors.Text,
    surfaceVariant = BambuColors.PanelRaised,
    onSurfaceVariant = BambuColors.TextDim,
    outline = BambuColors.Divider,
    error = BambuColors.Error,
)

/** Slightly denser than Material defaults, closer to Bambu Studio / Handy. */
private val compactTypography = Typography().let { t ->
    t.copy(
        bodyLarge = t.bodyLarge.copy(fontSize = 14.sp, lineHeight = 20.sp),
        bodyMedium = t.bodyMedium.copy(fontSize = 13.sp, lineHeight = 18.sp),
        bodySmall = t.bodySmall.copy(fontSize = 12.sp, lineHeight = 16.sp),
        labelLarge = t.labelLarge.copy(fontSize = 13.sp),
        titleMedium = t.titleMedium.copy(fontSize = 15.sp),
        titleLarge = t.titleLarge.copy(fontSize = 18.sp),
    )
}

@Composable
fun PocketSliceTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = scheme, typography = compactTypography) {
        // Without this, any Text without an explicit colour (and everything in dialogs) defaults to black.
        androidx.compose.runtime.CompositionLocalProvider(
            androidx.compose.material3.LocalContentColor provides BambuColors.Text, content = content)
    }
}
