package io.github.tux4us.miriquidicoin.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp
import io.github.tux4us.miriquidicoin.ui.theme.MqColors

/**
 * Hintergrund mit weichen Farbflecken (Teal, Violett, Blau), damit der Glaseffekt sichtbar wird.
 * Radiale Verläufe funktionieren ab Android 10 ohne RenderEffect.
 */
@Composable
fun GlassBackground(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    Box(
        modifier
            .fillMaxSize()
            .background(MqColors.Background)
            .background(
                Brush.radialGradient(
                    listOf(MqColors.BlobTeal.copy(alpha = 0.22f), Color.Transparent),
                    center = androidx.compose.ui.geometry.Offset(0f, 0f), radius = 900f,
                ),
            )
            .background(
                Brush.radialGradient(
                    listOf(MqColors.BlobViolet.copy(alpha = 0.18f), Color.Transparent),
                    center = androidx.compose.ui.geometry.Offset(1200f, 700f), radius = 900f,
                ),
            )
            .background(
                Brush.radialGradient(
                    listOf(MqColors.BlobBlue.copy(alpha = 0.14f), Color.Transparent),
                    center = androidx.compose.ui.geometry.Offset(200f, 2200f), radius = 1000f,
                ),
            ),
        content = content,
    )
}

/**
 * Glas-Karte: weiß 6 % + 1 px Rand 11 %.
 * TODO Echter Hintergrund-Blur ab Android 12 z. B. mit der Bibliothek Haze; Android 10/11 bleibt bei dieser Variante.
 */
@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(22.dp),
    contentPadding: PaddingValues = PaddingValues(18.dp),
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(MqColors.GlassFill)
            .border(1.dp, MqColors.GlassBorder, shape)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(contentPadding),
        content = content,
    )
}

@Composable
fun Pill(text: String, color: Color, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.labelSmall,
        color = color,
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(color.copy(alpha = 0.14f))
            .padding(horizontal = 8.dp, vertical = 3.dp),
    )
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text.uppercase(),
        style = MaterialTheme.typography.labelMedium,
        color = MqColors.TextTertiary,
        modifier = modifier.padding(start = 4.dp, top = 8.dp, bottom = 2.dp),
    )
}

@Composable
fun LabelValue(label: String, value: String, valueColor: Color = MqColors.TextPrimary, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().padding(vertical = 5.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MqColors.TextSecondary, modifier = Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.bodyLarge.merge(io.github.tux4us.miriquidicoin.ui.theme.NumberStyle), color = valueColor)
    }
}

@Composable
fun ScreenHeader(title: String, subtitle: String? = null, trailing: @Composable (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.headlineSmall, color = MqColors.TextPrimary)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MqColors.TextSecondary)
        }
        trailing?.invoke()
    }
}

@Composable
fun YearChips(years: List<Int>, selected: Int, onSelect: (Int) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (y in years) {
            val active = y == selected
            Box(
                Modifier
                    .clip(RoundedCornerShape(50))
                    .background(if (active) MqColors.Accent.copy(alpha = 0.18f) else MqColors.GlassFill)
                    .border(1.dp, if (active) MqColors.Accent.copy(alpha = 0.6f) else MqColors.GlassBorder, RoundedCornerShape(50))
                    .clickable { onSelect(y) }
                    .padding(horizontal = 14.dp, vertical = 7.dp),
            ) {
                Text(y.toString(), style = MaterialTheme.typography.labelLarge, color = if (active) MqColors.Accent else MqColors.TextSecondary)
            }
        }
    }
}
