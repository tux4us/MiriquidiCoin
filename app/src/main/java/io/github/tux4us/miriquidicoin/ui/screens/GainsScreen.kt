package io.github.tux4us.miriquidicoin.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.tux4us.miriquidicoin.core.engine.Disposal
import io.github.tux4us.miriquidicoin.core.tax.TaxBucket
import io.github.tux4us.miriquidicoin.ui.LoadedState
import io.github.tux4us.miriquidicoin.ui.components.Fmt
import io.github.tux4us.miriquidicoin.ui.components.GlassCard
import io.github.tux4us.miriquidicoin.ui.components.LabelValue
import io.github.tux4us.miriquidicoin.ui.components.Pill
import io.github.tux4us.miriquidicoin.ui.components.ScreenHeader
import io.github.tux4us.miriquidicoin.ui.components.SectionTitle
import io.github.tux4us.miriquidicoin.ui.components.YearChips
import io.github.tux4us.miriquidicoin.ui.theme.MqColors
import io.github.tux4us.miriquidicoin.ui.theme.NumberStyle

@Composable
fun GainsScreen(data: LoadedState, year: Int, onSelectYear: (Int) -> Unit) {
    val report = data.reports[year]
    LazyColumn(contentPadding = screenPadding, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { ScreenHeader("Gewinne und Verluste", "Realisiert nach FIFO je Wallet") }
        item { Row(Modifier.horizontalScroll(rememberScrollState())) { YearChips(data.years, year, onSelectYear) } }
        item {
            GlassCard {
                Text("Realisiert $year", style = MaterialTheme.typography.titleMedium)
                if (report != null) {
                    val ps = report.privateSales
                    LabelValue("Steuerpflichtig (≤ 1 Jahr)", Fmt.eurSigned(ps.taxableNetEur), Fmt.gainColor(ps.taxableNetEur))
                    LabelValue("Steuerfrei (> 1 Jahr)", Fmt.eurSigned(ps.exemptNetEur), Fmt.gainColor(ps.exemptNetEur))
                    if (report.capitalIncomeNetEur.signum() != 0) LabelValue("Kapitalerträge (Entwurf 2027)", Fmt.eurSigned(report.capitalIncomeNetEur), MqColors.OtherIncome)
                    LabelValue("Veräußerungserlöse", Fmt.eur(ps.proceedsEur))
                    LabelValue("Anschaffungskosten", Fmt.eur(ps.costEur))
                }
            }
        }
        item {
            GlassCard {
                Text("Unrealisiert (heute)", style = MaterialTheme.typography.titleMedium)
                LabelValue("Buchgewinn/-verlust", Fmt.eurSigned(data.portfolio.unrealizedEur), Fmt.gainColor(data.portfolio.unrealizedEur))
                LabelValue("Davon Bestand steuerfrei", Fmt.btc(data.portfolio.taxFreeSats))
            }
        }
        if (report != null && report.disposals.isNotEmpty()) {
            item { SectionTitle("Veräußerungen $year (${report.disposals.size})") }
            items(report.disposals.sortedByDescending { it.disposedAt }) { d -> DisposalRow(d, data) }
        }
    }
}

@Composable
private fun DisposalRow(d: Disposal, data: LoadedState) {
    GlassCard(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    (if (d.isFee) "Gebühr" else typeLabel(d.eventType)) + " · " + data.accountLabel(d.accountId),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text("${Fmt.date(d.acquiredAt)} → ${Fmt.date(d.disposedAt)} · ${d.holdingDays} Tage", style = MaterialTheme.typography.bodySmall, color = MqColors.TextTertiary)
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(Fmt.eurSigned(d.gainEur), style = MaterialTheme.typography.bodyMedium.merge(NumberStyle), color = Fmt.gainColor(d.gainEur))
                Text(Fmt.btc(d.sats), style = MaterialTheme.typography.bodySmall.merge(NumberStyle), color = MqColors.TextSecondary)
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            when (d.bucket) {
                TaxBucket.PRIVATE_SALE_TAXABLE -> Pill("§ 23 steuerpflichtig", MqColors.Taxable)
                TaxBucket.PRIVATE_SALE_EXEMPT -> Pill("§ 23 steuerfrei", MqColors.Gain)
                TaxBucket.CAPITAL_INCOME -> Pill("Kapitalertrag (Entwurf)", MqColors.OtherIncome)
            }
            if (d.uncovered) Pill("ungedeckt", MqColors.Loss)
        }
    }
}
