package io.github.tux4us.miriquidicoin.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.tux4us.miriquidicoin.ui.IntradayState
import io.github.tux4us.miriquidicoin.ui.LoadedState
import io.github.tux4us.miriquidicoin.ui.priceSourceLabel
import io.github.tux4us.miriquidicoin.ui.components.Fmt
import io.github.tux4us.miriquidicoin.ui.components.GlassCard
import io.github.tux4us.miriquidicoin.ui.components.Pill
import io.github.tux4us.miriquidicoin.ui.components.PortfolioChartCard
import io.github.tux4us.miriquidicoin.ui.components.ScreenHeader
import io.github.tux4us.miriquidicoin.ui.components.SectionTitle
import io.github.tux4us.miriquidicoin.ui.theme.MqColors
import io.github.tux4us.miriquidicoin.ui.theme.NumberStyle

/** Übersicht, vorerst nur Bitcoin (Vorgabe Nutzer). */
@Composable
fun PortfolioScreen(
    data: LoadedState,
    intraday: IntradayState,
    onNeedIntraday: (force: Boolean) -> Unit,
    onRefreshPrices: () -> Unit,
    onOpenBtc: () -> Unit,
    onAddSource: () -> Unit,
) {
    val p = data.portfolio
    LazyColumn(contentPadding = screenPadding, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            ScreenHeader("Portfolio", "Profil: ${data.profile.name}") {
                if (data.containsSampleData) Pill("Beispieldaten", MqColors.Taxable)
                TextButton(onClick = onAddSource) { Text("+ Quelle", color = MqColors.Accent) }
            }
        }
        item {
            GlassCard(onClick = onOpenBtc) {
                Text("Gesamtwert", style = MaterialTheme.typography.labelMedium, color = MqColors.TextSecondary)
                Text(Fmt.eur(p.totalValueEur), style = MaterialTheme.typography.displaySmall, color = MqColors.TextPrimary)
                Text(Fmt.btc(p.totalSats), style = MaterialTheme.typography.bodyMedium.merge(NumberStyle), color = MqColors.TextSecondary)
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "${Fmt.eurSigned(p.unrealizedEur)}  (${Fmt.percent(p.unrealizedEur, p.totalCostEur)})",
                        style = MaterialTheme.typography.bodyLarge.merge(NumberStyle),
                        color = Fmt.gainColor(p.unrealizedEur),
                    )
                    Spacer(Modifier.weight(1f))
                    Text("unrealisiert", style = MaterialTheme.typography.bodySmall, color = MqColors.TextTertiary)
                }
                PriceStatusLine(data, onRefreshPrices)
            }
        }
        item {
            PortfolioChartCard(
                history = data.history,
                accounts = data.portfolio.holdings.map { it.account },
                intraday = intraday,
                onNeedIntraday = onNeedIntraday,
            )
        }
        item {
            GlassCard {
                val share = if (p.totalSats == 0L) 0f else p.taxFreeSats.toFloat() / p.totalSats
                Row(Modifier.fillMaxWidth()) {
                    Text("Steuerfrei verfügbar (> 1 Jahr)", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    Text("${(share * 100).toInt()} %", style = MaterialTheme.typography.titleMedium.merge(NumberStyle), color = MqColors.Gain)
                }
                Spacer(Modifier.height(8.dp))
                LinearProgressIndicator(progress = { share }, modifier = Modifier.fillMaxWidth(), color = MqColors.Gain, trackColor = MqColors.GlassFillStrong)
                Spacer(Modifier.height(6.dp))
                Text(Fmt.btc(p.taxFreeSats), style = MaterialTheme.typography.bodySmall.merge(NumberStyle), color = MqColors.TextSecondary)
                if (p.soonTaxFree.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    Text("Bald steuerfrei", style = MaterialTheme.typography.labelMedium, color = MqColors.TextTertiary)
                    for (lot in p.soonTaxFree.take(3)) {
                        Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
                            Text("${data.accountLabel(lot.accountId)} · ab ${Fmt.date(lot.taxFreeFrom)}", style = MaterialTheme.typography.bodySmall, color = MqColors.TextSecondary, modifier = Modifier.weight(1f))
                            Text(Fmt.btc(lot.remainingSats), style = MaterialTheme.typography.bodySmall.merge(NumberStyle))
                        }
                    }
                }
            }
        }
        item { SectionTitle("Wallets und Konten") }
        items(p.holdings, key = { it.account.id }) { h ->
            GlassCard(onClick = onOpenBtc) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(h.account.label, style = MaterialTheme.typography.titleMedium)
                        Text(sourceLabel(h.account.source), style = MaterialTheme.typography.bodySmall, color = MqColors.TextTertiary)
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(Fmt.eur(h.valueEur), style = MaterialTheme.typography.titleMedium.merge(NumberStyle))
                        Text(Fmt.btc(h.sats), style = MaterialTheme.typography.bodySmall.merge(NumberStyle), color = MqColors.TextSecondary)
                    }
                }
            }
        }
        item {
            GlassCard(onClick = onAddSource) {
                Text("+ Quelle hinzufügen", style = MaterialTheme.typography.titleMedium, color = MqColors.Accent)
                Text("BitBox per zpub, Coinbase, Wallet of Satoshi oder Pocket per CSV, Kurse", style = MaterialTheme.typography.bodySmall, color = MqColors.TextSecondary)
            }
        }
        item { Spacer(Modifier.height(8.dp)) }
    }
}

/** Kurs mit Stand und Quelle; veraltet oder fehlgeschlagen in Orange, Tippen aktualisiert. */
@Composable
private fun PriceStatusLine(data: LoadedState, onRefresh: () -> Unit) {
    val age = System.currentTimeMillis() - data.priceUpdatedMs
    val stale = data.priceUpdatedMs == 0L || age > 60 * 60_000L || data.priceProblem != null
    val stand = if (data.priceUpdatedMs == 0L) "noch nicht aktualisiert"
    else "Stand ${Fmt.dateTime(java.time.Instant.ofEpochMilli(data.priceUpdatedMs))} · ${priceSourceLabel(data.priceSource)}"
    Column(Modifier.fillMaxWidth().clickable(onClick = onRefresh).padding(top = 2.dp)) {
        Text(
            "Kurs: ${Fmt.eur(data.portfolio.priceEur)} / BTC · $stand  ↻",
            style = MaterialTheme.typography.bodySmall, color = if (stale) MqColors.Taxable else MqColors.TextTertiary,
        )
        data.priceProblem?.let {
            Text("Aktualisierung fehlgeschlagen: $it", style = MaterialTheme.typography.bodySmall, color = MqColors.Taxable)
        }
    }
}

internal val screenPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 16.dp)

internal fun sourceLabel(source: String) = when {
    source.startsWith("xpub:") -> "Watch-only · " + (io.github.tux4us.miriquidicoin.data.repo.TrackerRepository.scriptTypeOf(source)?.label ?: "xpub")
    else -> sourceLabelSimple(source)
}

private fun sourceLabelSimple(source: String) = when (source) {
    "bitbox-zpub" -> "BitBox · watch-only (zpub)"
    "pocket-csv" -> "Pocket · CSV-Import"
    "coinbase-api" -> "Coinbase · API oder CSV"
    "wos-csv" -> "Wallet of Satoshi · CSV (On-chain + Lightning)"
    else -> source
}
