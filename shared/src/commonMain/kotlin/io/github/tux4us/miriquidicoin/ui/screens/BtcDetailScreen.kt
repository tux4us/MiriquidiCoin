package io.github.tux4us.miriquidicoin.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.tux4us.miriquidicoin.platform.AppIcon
import io.github.tux4us.miriquidicoin.platform.appIcon
import io.github.tux4us.miriquidicoin.ui.LoadedState
import io.github.tux4us.miriquidicoin.ui.components.Fmt
import io.github.tux4us.miriquidicoin.ui.components.GlassCard
import io.github.tux4us.miriquidicoin.ui.components.Pill
import io.github.tux4us.miriquidicoin.ui.components.ScreenHeader
import io.github.tux4us.miriquidicoin.ui.components.SectionTitle
import io.github.tux4us.miriquidicoin.ui.theme.MqColors
import io.github.tux4us.miriquidicoin.ui.theme.NumberStyle
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate

/** BTC-Detail: offene FIFO-Lots je Wallet mit Anschaffungsdatum, Kosten und Datum der Steuerfreiheit. */
@Composable
fun BtcDetailScreen(data: LoadedState, onBack: () -> Unit) {
    val today = LocalDate.now()
    LazyColumn(contentPadding = screenPadding, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    appIcon(AppIcon.BACK), contentDescription = "Zurück", tint = MqColors.TextPrimary,
                    modifier = Modifier.size(28.dp).clickable(onClick = onBack).padding(2.dp),
                )
                ScreenHeader("Bitcoin", "FIFO-Lots je Wallet")
            }
        }
        for (holding in data.portfolio.holdings.filter { it.sats > 0 }) {
            item(key = "h-${holding.account.id}") { SectionTitle("${holding.account.label} · ${Fmt.btc(holding.sats)}") }
            items(data.result.lotsOf(holding.account.id), key = { it.id }) { lot ->
                val value = data.priceEur.multiply(BigDecimal(lot.remainingSats)).divide(BigDecimal(100_000_000), 2, RoundingMode.HALF_EVEN)
                val gain = value - lot.costEur
                val free = !today.isBefore(lot.taxFreeFrom)
                GlassCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Angeschafft ${Fmt.date(lot.acquiredAt)}", style = MaterialTheme.typography.bodyMedium)
                            Text("Kosten ${Fmt.eur(lot.costEur)}", style = MaterialTheme.typography.bodySmall, color = MqColors.TextTertiary)
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text(Fmt.btc(lot.remainingSats), style = MaterialTheme.typography.bodyMedium.merge(NumberStyle))
                            Text(Fmt.eurSigned(gain), style = MaterialTheme.typography.bodySmall.merge(NumberStyle), color = Fmt.gainColor(gain))
                        }
                    }
                    Row(Modifier.fillMaxWidth().padding(top = 8.dp)) {
                        if (free) Pill("steuerfrei", MqColors.Gain) else Pill("steuerfrei ab ${Fmt.date(lot.taxFreeFrom)}", MqColors.Taxable)
                    }
                }
            }
        }
    }
}
