package io.github.tux4us.miriquidicoin.ui.theme

import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable

private val MqColorScheme = darkColorScheme(
    primary = MqColors.Accent,
    onPrimary = MqColors.Background,
    secondary = MqColors.Gain,
    tertiary = MqColors.OtherIncome,
    error = MqColors.Loss,
    background = MqColors.Background,
    onBackground = MqColors.TextPrimary,
    surface = MqColors.Background,
    onSurface = MqColors.TextPrimary,
    surfaceVariant = MqColors.GlassFillStrong,
    onSurfaceVariant = MqColors.TextSecondary,
    outline = MqColors.GlassBorder,
    surfaceContainerHigh = androidx.compose.ui.graphics.Color(0xFF151925),
    surfaceContainerHighest = androidx.compose.ui.graphics.Color(0xFF1B2030),
)

/** App ist immer dunkel (Designvorgabe "dark und Glasdesign"). */
@Composable
fun MiriquidiTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = MqColorScheme, typography = MqTypography) {
        // Standard-Textfarbe hell: Ohne das fällt Text ohne explizite Farbe auf transparentem Grund auf Schwarz zurück.
        CompositionLocalProvider(LocalContentColor provides MqColors.TextPrimary, content = content)
    }
}
