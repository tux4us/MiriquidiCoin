package io.github.tux4us.miriquidicoin.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import io.github.tux4us.miriquidicoin.data.settings.Settings
import io.github.tux4us.miriquidicoin.platform.FileRef
import io.github.tux4us.miriquidicoin.platform.isDesktop
import io.github.tux4us.miriquidicoin.platform.rememberPickFolder
import io.github.tux4us.miriquidicoin.ui.AppViewModel
import io.github.tux4us.miriquidicoin.ui.components.Fmt
import io.github.tux4us.miriquidicoin.ui.components.GlassCard
import io.github.tux4us.miriquidicoin.ui.theme.MqColors
import java.time.Instant

@Composable
internal fun SwitchRow(title: String, subtitle: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MqColors.TextSecondary)
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = onChange, colors = SwitchDefaults.colors(checkedTrackColor = MqColors.Accent, checkedThumbColor = MqColors.Background))
    }
}

/** Auswahl als Glas-Chips mit Beschriftung. */
@Composable
internal fun Choice(options: List<Pair<Int, String>>, selected: Int, onSelect: (Int) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for ((value, label) in options) {
            val active = value == selected
            val shape = RoundedCornerShape(50)
            Text(
                label,
                style = MaterialTheme.typography.labelLarge,
                color = if (active) MqColors.Accent else MqColors.TextSecondary,
                modifier = Modifier
                    .clip(shape)
                    .background(if (active) MqColors.Accent.copy(alpha = 0.18f) else MqColors.GlassFill)
                    .border(1.dp, if (active) MqColors.Accent.copy(alpha = 0.6f) else MqColors.GlassBorder, shape)
                    .clickable { onSelect(value) }
                    .padding(horizontal = 12.dp, vertical = 7.dp),
            )
        }
    }
}

internal fun lastRun(ms: Long, result: String?) =
    if (ms == 0L) "Noch nicht gelaufen" else "Zuletzt ${Fmt.dateTime(Instant.ofEpochMilli(ms))}: ${result ?: ""}"

@Composable
fun SecurityCard(s: Settings, vm: AppViewModel) {
    var askPassword by remember { mutableStateOf(false) }
    GlassCard {
        if (!isDesktop) {
            SwitchRow("App-Sperre", "Fingerabdruck, Gesicht oder Geräte-PIN beim Öffnen und nach 60 s im Hintergrund", s.lockEnabled) { vm.setLock(it) }
            Spacer(Modifier.height(10.dp))
            SwitchRow("Bildschirmschutz", "Keine Screenshots, keine Vorschau in der App-Übersicht", s.secureScreen, vm::setSecureScreen)
        } else if (vm.lockMandatory) {
            Text("App-Passwort aktiv", style = MaterialTheme.typography.titleMedium)
            Text(
                "KWallet war beim Einrichten nicht verfügbar. Deshalb schützt dein App-Passwort den Datenbankschlüssel und wird bei jedem Start abgefragt.",
                style = MaterialTheme.typography.bodySmall, color = MqColors.TextSecondary,
            )
            TextButton(onClick = { askPassword = true }) { Text("Passwort ändern", color = MqColors.Accent) }
        } else {
            SwitchRow("App-Sperre", "Passwort beim Öffnen und nach 60 s minimiertem Fenster", s.lockEnabled) { on ->
                if (on) askPassword = true else vm.setLock(false)
            }
            Text(
                "Der Datenbankschlüssel liegt in deiner KWallet-Brieftasche.",
                style = MaterialTheme.typography.bodySmall, color = MqColors.TextSecondary, modifier = Modifier.padding(top = 8.dp),
            )
        }
    }
    if (askPassword) NewPasswordDialog(
        "App-Passwort festlegen",
        if (vm.lockMandatory) "Mindestens 8 Zeichen. Ohne dieses Passwort sind die Daten auf diesem Rechner nicht mehr lesbar. Halte ein Backup oder die Nextcloud-Synchronisation bereit."
        else "Mindestens 8 Zeichen. Das Passwort sperrt die Oberfläche.",
        minLength = 8, onDismiss = { askPassword = false },
    ) { vm.setLock(true, it); askPassword = false }
}

@Composable
fun BackgroundSyncCard(s: Settings, vm: AppViewModel) {
    GlassCard {
        SwitchRow("Hintergrund-Sync", "Kurse, Wallets (zpub) und Coinbase aller Profile automatisch abgleichen", s.bgSyncEnabled) {
            vm.setBgSync(it, s.bgSyncWifiOnly, s.bgSyncIntervalHours)
        }
        if (s.bgSyncEnabled) {
            Spacer(Modifier.height(10.dp))
            if (!isDesktop) {
                SwitchRow("Nur im WLAN", null, s.bgSyncWifiOnly) { vm.setBgSync(true, it, s.bgSyncIntervalHours) }
                Spacer(Modifier.height(8.dp))
            }
            Choice(listOf(6 to "alle 6 Stunden", 24 to "täglich", 168 to "wöchentlich"), s.bgSyncIntervalHours) { vm.setBgSync(true, s.bgSyncWifiOnly, it) }
        }
        HorizontalDivider(color = MqColors.GlassBorder, modifier = Modifier.padding(top = 10.dp, bottom = 6.dp))
        Text(lastRun(s.lastBgSyncMs, s.lastBgSyncResult), style = MaterialTheme.typography.bodySmall, color = MqColors.TextSecondary)
        TextButton(onClick = vm::syncAllNow) { Text("Jetzt synchronisieren", color = MqColors.Accent) }
    }
}

@Composable
fun AutoBackupCard(s: Settings, vm: AppViewModel) {
    var askPassword by remember { mutableStateOf(false) }
    val pickFolder = rememberPickFolder { vm.setAutoBackupFolder(it) }
    GlassCard {
        SwitchRow("Automatisches Backup", "Verschlüsselte .mqcbak-Datei je Profil in einen Ordner deiner Wahl, z. B. einen Nextcloud-Ordner", s.autoBackupEnabled) { on ->
            if (on) askPassword = true else vm.setAutoBackup(false, null, s.autoBackupIntervalDays)
        }
        Spacer(Modifier.height(8.dp))
        Text(
            "Ordner: " + (s.autoBackupTreeUri?.let { vm.folderLabel(FileRef(it)) } ?: "noch keiner"),
            style = MaterialTheme.typography.bodySmall, color = MqColors.TextSecondary,
        )
        TextButton(onClick = { pickFolder() }) { Text("Ordner wählen", color = MqColors.Accent) }
        if (s.autoBackupEnabled) {
            Choice(listOf(1 to "täglich", 7 to "wöchentlich", 30 to "monatlich"), s.autoBackupIntervalDays) { vm.setAutoBackup(true, null, it) }
            Text("Es bleiben die letzten ${s.autoBackupKeep} Sicherungen je Profil erhalten.", style = MaterialTheme.typography.bodySmall, color = MqColors.TextSecondary)
        }
        HorizontalDivider(color = MqColors.GlassBorder, modifier = Modifier.padding(top = 10.dp, bottom = 6.dp))
        Text(lastRun(s.lastAutoBackupMs, s.lastAutoBackupResult), style = MaterialTheme.typography.bodySmall, color = MqColors.TextSecondary)
        if (s.autoBackupTreeUri != null && s.autoBackupEnabled) TextButton(onClick = vm::backupNow) { Text("Jetzt sichern", color = MqColors.Accent) }
    }

    if (askPassword) NewPasswordDialog(
        "Passwort für automatische Backups",
        "Mindestens 10 Zeichen. Das Passwort wird verschlüsselt auf diesem Gerät gespeichert, damit Backups ohne Eingabe laufen. Notiere es dir: Ohne Passwort ist kein Wiederherstellen möglich.",
        minLength = 10, onDismiss = { askPassword = false },
    ) { vm.setAutoBackup(true, it, s.autoBackupIntervalDays); askPassword = false }
}

@Composable
private fun NewPasswordDialog(title: String, hint: String, minLength: Int, onDismiss: () -> Unit, onConfirm: (CharArray) -> Unit) {
    var pw by remember { mutableStateOf("") }
    var pw2 by remember { mutableStateOf("") }
    val options = KeyboardOptions(keyboardType = KeyboardType.Password)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(pw, { pw = it }, label = { Text("Passwort") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), keyboardOptions = options)
                OutlinedTextField(pw2, { pw2 = it }, label = { Text("Wiederholen") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), keyboardOptions = options)
                Text(hint, style = MaterialTheme.typography.bodySmall, color = MqColors.TextSecondary)
            }
        },
        confirmButton = { TextButton(enabled = pw.length >= minLength && pw == pw2, onClick = { onConfirm(pw.toCharArray()) }) { Text("Aktivieren") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Abbrechen") } },
    )
}

@Composable
fun TorCard(s: Settings, vm: AppViewModel) {
    var port by remember(s.torSocksPort) { mutableStateOf(s.torSocksPort.toString()) }
    GlassCard {
        SwitchRow(if (isDesktop) "Tor" else "Tor über Orbot", "Alle Abfragen (Esplora, Kurse, Coinbase) laufen über Tor. " + if (isDesktop) "Der Dienst „tor“ (Port 9050) oder der Tor Browser (Port 9150) muss laufen." else "Orbot muss installiert sein und laufen.", s.torEnabled) {
            vm.setTor(it, port.toIntOrNull() ?: 9050)
        }
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                port, { port = it.filter(Char::isDigit).take(5) }, label = { Text("SOCKS-Port") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.width(140.dp),
            )
            Spacer(Modifier.width(8.dp))
            TextButton(onClick = { vm.setTor(s.torEnabled, port.toIntOrNull() ?: 9050) }) { Text("Speichern", color = MqColors.Accent) }
        }
        Text(
            "Mit Tor kannst du unter Quellen auch eine .onion-Adresse deines eigenen mempool-Servers eintragen. Coinbase kann Tor-Verbindungen ablehnen.",
            style = MaterialTheme.typography.bodySmall, color = MqColors.TextSecondary,
        )
        if (s.torEnabled) TextButton(onClick = { vm.testTor() }) { Text("Tor-Verbindung testen", color = MqColors.Accent) }
    }
}

