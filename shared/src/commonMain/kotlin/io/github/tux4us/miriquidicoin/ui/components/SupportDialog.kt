package io.github.tux4us.miriquidicoin.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import io.github.tux4us.miriquidicoin.BuildInfo
import io.github.tux4us.miriquidicoin.data.settings.SupportPrompt
import io.github.tux4us.miriquidicoin.ui.theme.MqColors

/** Kaffee-Gelb aus dem Buy-Me-a-Coffee-Auftritt, leicht gedämpft für das dunkle Glas. */
val CoffeeColor = Color(0xFFFFDD55)

/** Öffnet die Buy-Me-a-Coffee-Seite im Browser (nur auf Tippen, kein Tracking in der App). */
@Composable
fun rememberOpenCoffee(): () -> Unit {
    val uri = LocalUriHandler.current
    return { runCatching { uri.openUri(SupportPrompt.URL) } }
}

/** Dezenter Hinweis nach einem Update: einmalig, mit einem Tippen weg. */
@Composable
fun SupportDialog(onDismiss: () -> Unit) {
    val openCoffee = rememberOpenCoffee()
    val shape = RoundedCornerShape(26.dp)
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(Color(0xF2121624))
                .background(Brush.radialGradient(listOf(CoffeeColor.copy(alpha = 0.16f), Color.Transparent), radius = 700f))
                .border(1.dp, MqColors.GlassBorder, shape)
                .padding(22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("☕", style = MaterialTheme.typography.displaySmall)
            Spacer(Modifier.height(8.dp))
            Text("MiriquidiCoin ${BuildInfo.VERSION_NAME} ist da", style = MaterialTheme.typography.titleLarge, color = MqColors.TextPrimary, textAlign = TextAlign.Center)
            Spacer(Modifier.height(8.dp))
            Text(
                "Die App ist kostenlos, quelloffen und ohne Werbung oder Tracking. Wenn sie dir hilft, freue ich mich über einen Kaffee.",
                style = MaterialTheme.typography.bodyMedium, color = MqColors.TextSecondary, textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(18.dp))
            CoffeeButton(Modifier.fillMaxWidth()) { openCoffee(); onDismiss() }
            Spacer(Modifier.height(4.dp))
            TextButton(onClick = onDismiss) { Text("Jetzt nicht", color = MqColors.TextSecondary) }
        }
    }
}

@Composable
fun CoffeeButton(modifier: Modifier = Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(50)
    Box(
        modifier
            .clip(shape)
            .background(CoffeeColor.copy(alpha = 0.18f))
            .border(1.dp, CoffeeColor.copy(alpha = 0.6f), shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 11.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            Text("☕  Spendier mir einen Kaffee", style = MaterialTheme.typography.labelLarge, color = CoffeeColor)
        }
    }
}
