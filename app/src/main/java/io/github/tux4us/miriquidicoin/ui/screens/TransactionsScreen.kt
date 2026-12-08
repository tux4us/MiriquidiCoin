package io.github.tux4us.miriquidicoin.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.RadioButton
import io.github.tux4us.miriquidicoin.core.model.reclassifyOptions
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import io.github.tux4us.miriquidicoin.R
import io.github.tux4us.miriquidicoin.core.model.EventType
import io.github.tux4us.miriquidicoin.core.model.Network
import io.github.tux4us.miriquidicoin.core.model.TransferLink
import io.github.tux4us.miriquidicoin.core.model.TxEvent
import io.github.tux4us.miriquidicoin.ui.LoadedState
import io.github.tux4us.miriquidicoin.ui.components.Fmt
import io.github.tux4us.miriquidicoin.ui.components.GlassCard
import io.github.tux4us.miriquidicoin.ui.components.Pill
import io.github.tux4us.miriquidicoin.ui.components.ScreenHeader
import io.github.tux4us.miriquidicoin.ui.components.SectionTitle
import io.github.tux4us.miriquidicoin.ui.theme.MqColors
import io.github.tux4us.miriquidicoin.ui.theme.NumberStyle

@Composable
fun TransactionsScreen(data: LoadedState, onConfirmLink: (TransferLink) -> Unit, onOverride: (String, EventType?) -> Unit) {
    var showChecklist by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<TxEvent?>(null) }
    val warnings = data.result.warnings
    val events = remember(data.events) { data.events.sortedByDescending { it.timestamp } }
    val byId = remember(data.events) { data.events.associateBy { it.id } }

    LazyColumn(contentPadding = screenPadding, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item { ScreenHeader("Transaktionen", "${data.events.size} Ereignisse · nur Bitcoin") }

        val openPoints = warnings.size + data.suggestedLinks.size
        if (openPoints > 0) item {
            GlassCard(onClick = { showChecklist = !showChecklist }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(painterResource(R.drawable.ic_warning), contentDescription = null, tint = MqColors.Taxable, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(10.dp))
                    Text("Prüfliste: $openPoints offene Punkte", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    Text(if (showChecklist) "weniger" else "anzeigen", style = MaterialTheme.typography.labelMedium, color = MqColors.Accent)
                }
                if (showChecklist) {
                    for (link in data.suggestedLinks) {
                        val out = byId[link.outEventId]; val inn = byId[link.inEventId]
                        Column(Modifier.padding(top = 10.dp)) {
                            Text(
                                "Transfer-Vorschlag: ${out?.let { data.accountLabel(it.accountId) }} → ${inn?.let { data.accountLabel(it.accountId) }}",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Text(
                                "${out?.let { Fmt.btc(it.amountSats) }} am ${out?.let { Fmt.dateTime(it.timestamp) }} · Konfidenz ${(link.confidence * 100).toInt()} %",
                                style = MaterialTheme.typography.bodySmall, color = MqColors.TextTertiary,
                            )
                            TextButton(onClick = { onConfirmLink(link) }) { Text("Als eigenen Transfer bestätigen", color = MqColors.Accent) }
                        }
                    }
                    for (w in warnings) {
                        val target = w.eventId?.let { byId[it] }
                        Column(Modifier.padding(top = 10.dp).then(if (target != null) Modifier.clickable { editing = target } else Modifier)) {
                            Text(w.message, style = MaterialTheme.typography.bodyMedium)
                            Text(
                                listOfNotNull(w.timestamp?.let(Fmt::dateTime), w.eventId?.let { byId[it]?.let { e -> data.accountLabel(e.accountId) } }).joinToString(" · "),
                                style = MaterialTheme.typography.bodySmall, color = MqColors.TextTertiary,
                            )
                        }
                    }
                    Text("Tippe auf einen Punkt oder ein Ereignis, um es umzuklassifizieren.", style = MaterialTheme.typography.bodySmall, color = MqColors.TextTertiary, modifier = Modifier.padding(top = 10.dp))
                }
            }
        }

        item { SectionTitle("Alle Ereignisse") }
        items(events, key = { it.id }) { e -> EventRow(e, data, onClick = { editing = e }) }
    }

    editing?.let { e ->
        ReclassifyDialog(
            event = e,
            overridden = e.id in data.typeOverrides,
            onDismiss = { editing = null },
            onSelect = { t -> onOverride(e.id, t); editing = null },
        )
    }
}

@Composable
private fun ReclassifyDialog(event: TxEvent, overridden: Boolean, onDismiss: () -> Unit, onSelect: (EventType?) -> Unit) {
    var choice by remember(event.id) { mutableStateOf(event.type) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Ereignis einordnen") },
        text = {
            Column {
                Text("${Fmt.btc(event.amountSats)} · ${Fmt.dateTime(event.timestamp)}", style = MaterialTheme.typography.bodySmall, color = MqColors.TextSecondary)
                Spacer(Modifier.height(6.dp))
                for (t in event.type.reclassifyOptions()) {
                    Row(Modifier.fillMaxWidth().clickable { choice = t }, verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = choice == t, onClick = { choice = t })
                        Column {
                            Text(typeLabel(t), style = MaterialTheme.typography.bodyMedium)
                            Text(typeHint(t), style = MaterialTheme.typography.bodySmall, color = MqColors.TextTertiary)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onSelect(choice) }) { Text("Übernehmen") } },
        dismissButton = {
            Row {
                if (overridden) TextButton(onClick = { onSelect(null) }) { Text("Original") }
                TextButton(onClick = onDismiss) { Text("Abbrechen") }
            }
        },
    )
}

private fun typeHint(t: EventType) = when (t) {
    EventType.TRANSFER_IN, EventType.TRANSFER_OUT -> "Eigenes Konto, steuerneutral (Gegenstück verknüpfen)"
    EventType.UNKNOWN_IN -> "Herkunft unklar, vorläufig Marktwert"
    EventType.INCOME -> "Einkunft § 22 Nr. 3 (z. B. Bezahlung für Leistung)"
    EventType.GIFT_IN -> "Geschenk erhalten"
    EventType.BUY -> "Kauf (ohne EUR-Betrag: Tageskurs)"
    EventType.PAYMENT_OUT -> "Bezahlt für Waren/Leistungen: Veräußerung"
    EventType.SELL -> "Verkauf gegen Euro"
    EventType.GIFT_OUT -> "Verschenkt: keine Veräußerung"
    EventType.FEE -> "Nur Gebühr"
}

@Composable
private fun EventRow(e: TxEvent, data: LoadedState, onClick: () -> Unit) {
    val inflow = e.type.isInflow
    GlassCard(contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 12.dp), onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(typeLabel(e.type), style = MaterialTheme.typography.titleMedium)
                    if (e.network == Network.LIGHTNING) {
                        Spacer(Modifier.width(6.dp))
                        Icon(painterResource(R.drawable.ic_bolt), contentDescription = "Lightning", tint = MqColors.OtherIncome, modifier = Modifier.size(14.dp))
                    }
                    if (e.id in data.typeOverrides) {
                        Spacer(Modifier.width(6.dp))
                        Pill("korrigiert", MqColors.OtherIncome)
                    }
                    if (e.id in data.linkedEventIds) {
                        Spacer(Modifier.width(6.dp))
                        Icon(painterResource(R.drawable.ic_link), contentDescription = "Verknüpfter Transfer", tint = MqColors.Accent, modifier = Modifier.size(14.dp))
                    }
                }
                Text("${data.accountLabel(e.accountId)} · ${Fmt.dateTime(e.timestamp)}", style = MaterialTheme.typography.bodySmall, color = MqColors.TextTertiary)
                e.note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MqColors.TextSecondary) }
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    Fmt.btc(if (inflow) e.amountSats else -e.amountSats, signed = true),
                    style = MaterialTheme.typography.bodyMedium.merge(NumberStyle),
                    color = if (inflow) MqColors.Gain else MqColors.TextPrimary,
                )
                e.eurValue?.let { Text(Fmt.eur(it), style = MaterialTheme.typography.bodySmall.merge(NumberStyle), color = MqColors.TextSecondary) }
                if (e.eurValue == null && e.type != EventType.TRANSFER_IN && e.type != EventType.TRANSFER_OUT) {
                    Pill("Tageskurs", MqColors.TextTertiary, Modifier.padding(top = 2.dp))
                }
            }
        }
    }
}

internal fun typeLabel(t: EventType) = when (t) {
    EventType.BUY -> "Kauf"
    EventType.SELL -> "Verkauf"
    EventType.TRANSFER_IN -> "Eingang"
    EventType.TRANSFER_OUT -> "Ausgang"
    EventType.PAYMENT_OUT -> "Zahlung"
    EventType.UNKNOWN_IN -> "Eingang (unklar)"
    EventType.INCOME -> "Einkunft § 22"
    EventType.GIFT_IN -> "Schenkung erhalten"
    EventType.GIFT_OUT -> "Schenkung"
    EventType.FEE -> "Gebühr"
}
