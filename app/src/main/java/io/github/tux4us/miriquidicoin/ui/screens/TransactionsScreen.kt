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
import io.github.tux4us.miriquidicoin.core.engine.EngineWarning
import io.github.tux4us.miriquidicoin.core.engine.WarningCode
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

/** Aktionen der Transaktions-/Prüflisten-Ansicht. */
data class TransactionActions(
    val confirmLink: (TransferLink) -> Unit,
    val confirmAll: () -> Unit,
    val rejectLink: (TransferLink) -> Unit,
    val override: (String, EventType?) -> Unit,
    val bulkOverride: (List<String>, EventType?) -> Unit,
    val rematch: () -> Unit,
    /** Hinweis als geprüft markieren (true) oder zurücknehmen (false). */
    val acknowledge: (EngineWarning, Boolean) -> Unit,
)

@Composable
fun TransactionsScreen(data: LoadedState, actions: TransactionActions) {
    var showChecklist by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<TxEvent?>(null) }
    var bulk by remember { mutableStateOf<Pair<String, List<String>>?>(null) }
    var expandedGroups by remember { mutableStateOf(setOf<String>()) }
    var showAllSuggestions by remember { mutableStateOf(false) }
    var showAcknowledged by remember { mutableStateOf(false) }
    val warnings = data.result.warnings
    val events = remember(data.events) { data.events.sortedByDescending { it.timestamp } }
    val byId = remember(data.events) { data.events.associateBy { it.id } }
    // Eingänge ohne Gegenstück je Konto bündeln (typisch: viele BitBox-Eingänge aus Käufen)
    val unmatchedIn = remember(warnings) {
        warnings.filter { it.code == WarningCode.UNMATCHED_TRANSFER_IN && it.eventId != null }
            .groupBy { byId[it.eventId]?.accountId ?: "?" }
    }
    val otherWarnings = remember(warnings) { warnings.filterNot { it.code == WarningCode.UNMATCHED_TRANSFER_IN && it.eventId != null } }

    LazyColumn(contentPadding = screenPadding, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item { ScreenHeader("Transaktionen", "${data.events.size} Ereignisse · nur Bitcoin") }

        val openPoints = warnings.size + data.suggestedLinks.size
        val ackCount = data.acknowledgedWarnings.size
        if (openPoints > 0 || ackCount > 0) item {
            GlassCard(onClick = { showChecklist = !showChecklist }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(painterResource(R.drawable.ic_warning), contentDescription = null, tint = MqColors.Taxable, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Prüfliste: $openPoints offene Punkte", style = MaterialTheme.typography.titleMedium)
                        if (ackCount > 0) Text("$ackCount als geprüft markiert", style = MaterialTheme.typography.bodySmall, color = MqColors.TextTertiary)
                    }
                    Text(if (showChecklist) "weniger" else "anzeigen", style = MaterialTheme.typography.labelMedium, color = MqColors.Accent)
                }
                if (showChecklist) {
                    TextButton(onClick = actions.rematch) { Text("Transfers neu zuordnen", color = MqColors.Accent) }

                    // ---- Transfer-Vorschläge ----
                    if (data.suggestedLinks.isNotEmpty()) {
                        Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("${data.suggestedLinks.size} Transfer-Vorschläge", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                            TextButton(onClick = actions.confirmAll) { Text("Alle bestätigen", color = MqColors.Accent) }
                        }
                        Text(
                            "Ausgang und Eingang passen nach Betrag und Zeit, aber nicht eindeutig. Bestätigen übernimmt Kaufdatum und Kaufpreis.",
                            style = MaterialTheme.typography.bodySmall, color = MqColors.TextTertiary,
                        )
                        val shown = if (showAllSuggestions) data.suggestedLinks else data.suggestedLinks.take(5)
                        for (link in shown) {
                            val out = byId[link.outEventId]; val inn = byId[link.inEventId]
                            Column(Modifier.padding(top = 10.dp)) {
                                Text(
                                    "${out?.let { data.accountLabel(it.accountId) }} → ${inn?.let { data.accountLabel(it.accountId) }}",
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                                Text(
                                    "Aus: ${out?.let { Fmt.btc(it.amountSats) }} am ${out?.let { Fmt.dateTime(it.timestamp) }}\n" +
                                        "Ein: ${inn?.let { Fmt.btc(it.amountSats) }} am ${inn?.let { Fmt.dateTime(it.timestamp) }} · ${(link.confidence * 100).toInt()} %",
                                    style = MaterialTheme.typography.bodySmall, color = MqColors.TextTertiary,
                                )
                                Row {
                                    TextButton(onClick = { actions.confirmLink(link) }) { Text("Bestätigen", color = MqColors.Accent) }
                                    TextButton(onClick = { actions.rejectLink(link) }) { Text("Ablehnen", color = MqColors.TextSecondary) }
                                }
                            }
                        }
                        if (data.suggestedLinks.size > 5) {
                            TextButton(onClick = { showAllSuggestions = !showAllSuggestions }) {
                                Text(if (showAllSuggestions) "weniger" else "alle ${data.suggestedLinks.size} anzeigen", color = MqColors.Accent)
                            }
                        }
                    }

                    // ---- Eingänge ohne Gegenstück, je Konto gebündelt ----
                    for ((accountId, list) in unmatchedIn) {
                        val label = data.accountLabel(accountId)
                        Column(Modifier.padding(top = 12.dp)) {
                            Text("$label: ${list.size} Eingänge ohne Gegenstück", style = MaterialTheme.typography.titleSmall)
                            Text(
                                "Vorläufig als Anschaffung zum Marktwert am Eingangstag gerechnet. Stammen sie aus Käufen bei Pocket oder Coinbase, " +
                                    "dort die Daten importieren bzw. abgleichen: dann werden sie automatisch verknüpft und übernehmen Kaufdatum und Kaufpreis. " +
                                    "Den Rest kannst du hier gesammelt einstufen.",
                                style = MaterialTheme.typography.bodySmall, color = MqColors.TextTertiary,
                            )
                            Row {
                                TextButton(onClick = { bulk = label to list.mapNotNull { it.eventId } }) { Text("Alle einstufen …", color = MqColors.Accent) }
                                TextButton(onClick = { expandedGroups = if (accountId in expandedGroups) expandedGroups - accountId else expandedGroups + accountId }) {
                                    Text(if (accountId in expandedGroups) "einzeln ausblenden" else "einzeln anzeigen", color = MqColors.Accent)
                                }
                            }
                            if (accountId in expandedGroups) for (w in list) WarningRow(w, data, byId, onAcknowledge = { actions.acknowledge(w, true) }) { editing = it }
                        }
                    }

                    // ---- übrige Punkte ----
                    for (w in otherWarnings) WarningRow(w, data, byId, onAcknowledge = { actions.acknowledge(w, true) }) { editing = it }

                    // ---- als geprüft markierte Hinweise (zurücknehmbar) ----
                    if (ackCount > 0) {
                        TextButton(onClick = { showAcknowledged = !showAcknowledged }, modifier = Modifier.padding(top = 6.dp)) {
                            Text(if (showAcknowledged) "Geprüfte ausblenden" else "$ackCount geprüfte Hinweise anzeigen", color = MqColors.Accent)
                        }
                        if (showAcknowledged) for (w in data.acknowledgedWarnings) {
                            WarningRow(w, data, byId, acknowledged = true, onAcknowledge = { actions.acknowledge(w, false) }) { editing = it }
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
        val activeLink = data.links.firstOrNull { it.outEventId == e.id || it.inEventId == e.id }
        ReclassifyDialog(
            event = e,
            overridden = e.id in data.typeOverrides,
            linkedWith = activeLink?.let { l -> byId[if (l.outEventId == e.id) l.inEventId else l.outEventId] }?.let { data.accountLabel(it.accountId) },
            onDismiss = { editing = null },
            onSelect = { t -> actions.override(e.id, t); editing = null },
            onUnlink = activeLink?.let { l -> { actions.rejectLink(l); editing = null } },
        )
    }

    bulk?.let { (label, ids) ->
        BulkClassifyDialog(
            title = "$label: ${ids.size} Eingänge einstufen",
            onDismiss = { bulk = null },
            onSelect = { t -> actions.bulkOverride(ids, t); bulk = null },
        )
    }
}

@Composable
private fun WarningRow(
    w: EngineWarning,
    data: LoadedState,
    byId: Map<String, TxEvent>,
    acknowledged: Boolean = false,
    onAcknowledge: (() -> Unit)? = null,
    onEdit: (TxEvent) -> Unit,
) {
    val target = w.eventId?.let { byId[it] }
    Column(Modifier.padding(top = 10.dp).then(if (target != null) Modifier.clickable { onEdit(target) } else Modifier)) {
        Text(w.message, style = MaterialTheme.typography.bodyMedium)
        Text(
            listOfNotNull(
                w.timestamp?.let(Fmt::dateTime),
                target?.let { data.accountLabel(it.accountId) },
                target?.let { Fmt.btc(it.amountSats) },
            ).joinToString(" · "),
            style = MaterialTheme.typography.bodySmall, color = MqColors.TextTertiary,
        )
        if (onAcknowledge != null && w.eventId != null) {
            TextButton(onClick = onAcknowledge) {
                Text(if (acknowledged) "Zurücknehmen" else "Als geprüft markieren", color = MqColors.Accent)
            }
        }
    }
}

@Composable
private fun BulkClassifyDialog(title: String, onDismiss: () -> Unit, onSelect: (EventType?) -> Unit) {
    val options = listOf(EventType.BUY, EventType.INCOME, EventType.GIFT_IN, EventType.UNKNOWN_IN)
    var choice by remember { mutableStateOf(EventType.BUY) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                Text(
                    "Gilt für alle Eingänge dieser Gruppe. Einzelne kannst du danach weiter korrigieren. " +
                        "Kauf: Kaufpreis = Kurs am Eingangstag, Haltefrist ab Eingang. Besser vorher Pocket/Coinbase importieren.",
                    style = MaterialTheme.typography.bodySmall, color = MqColors.TextSecondary,
                )
                Spacer(Modifier.height(6.dp))
                for (t in options) {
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
        confirmButton = { TextButton(onClick = { onSelect(choice) }) { Text("Alle einstufen") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Abbrechen") } },
    )
}

@Composable
private fun ReclassifyDialog(
    event: TxEvent,
    overridden: Boolean,
    linkedWith: String?,
    onDismiss: () -> Unit,
    onSelect: (EventType?) -> Unit,
    onUnlink: (() -> Unit)?,
) {
    var choice by remember(event.id) { mutableStateOf(event.type) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Ereignis einordnen") },
        text = {
            Column {
                Text("${Fmt.btc(event.amountSats)} · ${Fmt.dateTime(event.timestamp)}", style = MaterialTheme.typography.bodySmall, color = MqColors.TextSecondary)
                if (linkedWith != null && onUnlink != null) {
                    Text("Verknüpft mit $linkedWith", style = MaterialTheme.typography.bodySmall, color = MqColors.Accent)
                    TextButton(onClick = onUnlink) { Text("Verknüpfung lösen", color = MqColors.Accent) }
                }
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
