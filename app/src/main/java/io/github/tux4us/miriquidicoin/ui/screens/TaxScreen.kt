package io.github.tux4us.miriquidicoin.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.tux4us.miriquidicoin.ui.LoadedState
import io.github.tux4us.miriquidicoin.ui.components.Fmt
import io.github.tux4us.miriquidicoin.ui.components.GlassCard
import io.github.tux4us.miriquidicoin.ui.components.LabelValue
import io.github.tux4us.miriquidicoin.ui.components.Pill
import io.github.tux4us.miriquidicoin.ui.components.ScreenHeader
import io.github.tux4us.miriquidicoin.ui.components.YearChips
import io.github.tux4us.miriquidicoin.ui.theme.MqColors

@Composable
fun TaxScreen(data: LoadedState, year: Int, onSelectYear: (Int) -> Unit, onExportCsv: (Uri, Int) -> Unit, onExportPdf: (Uri, Int) -> Unit) {
    val report = data.reports[year]
    val csvLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) onExportCsv(uri, year)
    }
    val pdfLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        if (uri != null) onExportPdf(uri, year)
    }
    LazyColumn(contentPadding = screenPadding, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            ScreenHeader("Steuerreport", "Deutschland · Anlage SO") {
                if (report?.isDraft == true) Pill("Entwurf", MqColors.Taxable) else Pill("vollständig", MqColors.Gain)
            }
        }
        item { Row(Modifier.horizontalScroll(rememberScrollState())) { YearChips(data.years, year, onSelectYear) } }
        if (report == null) return@LazyColumn
        item {
            GlassCard {
                Text("Private Veräußerungsgeschäfte (§ 23 EStG)", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(6.dp))
                val ps = report.privateSales
                LabelValue("Veräußerungspreis", Fmt.eur(ps.proceedsEur))
                LabelValue("Anschaffungskosten", Fmt.eur(ps.costEur))
                LabelValue("Saldo ≤ 1 Jahr Haltedauer", Fmt.eurSigned(ps.taxableNetEur), Fmt.gainColor(ps.taxableNetEur))
                LabelValue("Saldo > 1 Jahr (steuerfrei)", Fmt.eurSigned(ps.exemptNetEur), MqColors.TextSecondary)
                LabelValue("Freigrenze $year", Fmt.eur(ps.freigrenzeEur))
                HorizontalDivider(color = MqColors.GlassBorder)
                LabelValue("Anzusetzen", Fmt.eur(ps.taxableAfterFreigrenzeEur), if (ps.taxableAfterFreigrenzeEur.signum() > 0) MqColors.Taxable else MqColors.Gain)
                if (ps.lossCarryForwardEur.signum() > 0) {
                    LabelValue("Verlust (Verlustvortrag prüfen)", Fmt.eur(ps.lossCarryForwardEur), MqColors.Loss)
                }
            }
        }
        item {
            GlassCard {
                Text("Sonstige Leistungen (§ 22 Nr. 3 EStG)", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(6.dp))
                LabelValue("Einkünfte", Fmt.eur(report.otherIncome.totalEur), MqColors.OtherIncome)
                LabelValue("Freigrenze", Fmt.eur(report.otherIncome.freigrenzeEur))
                LabelValue("Anzusetzen", Fmt.eur(report.otherIncome.taxableEur))
            }
        }
        if (data.reform2027) item {
            GlassCard {
                Text("Regelwerk 2027 (Entwurf) aktiv", style = MaterialTheme.typography.titleMedium, color = MqColors.OtherIncome)
                Text(
                    "Lots mit Anschaffung ab 01.01.2027 werden als Kapitalerträge gerechnet. Der Referentenentwurf ist nicht beschlossen.",
                    style = MaterialTheme.typography.bodySmall, color = MqColors.TextSecondary,
                )
                LabelValue("Kapitalerträge $year", Fmt.eurSigned(report.capitalIncomeNetEur))
            }
        }
        if (report.warnings.isNotEmpty()) item {
            GlassCard {
                Text("${report.warnings.size} offene Punkte", style = MaterialTheme.typography.titleMedium, color = MqColors.Taxable)
                Text("Solange die Prüfliste nicht leer ist, bleibt der Report ein Entwurf (siehe Transaktionen).", style = MaterialTheme.typography.bodySmall, color = MqColors.TextSecondary)
            }
        }
        item {
            GlassCard {
                Text("Export", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = { csvLauncher.launch("MiriquidiCoin_Veraeusserungen_$year.csv") },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = MqColors.Accent, contentColor = MqColors.Background),
                ) { Text("CSV je Veräußerung exportieren") }
                Spacer(Modifier.height(6.dp))
                androidx.compose.material3.OutlinedButton(
                    onClick = { pdfLauncher.launch("MiriquidiCoin_Steuerreport_$year.pdf") },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("PDF-Report exportieren", color = MqColors.TextPrimary) }
                Spacer(Modifier.height(6.dp))
                for (note in report.notes) Text("• $note", style = MaterialTheme.typography.bodySmall, color = MqColors.TextTertiary)
            }
        }
    }
}
