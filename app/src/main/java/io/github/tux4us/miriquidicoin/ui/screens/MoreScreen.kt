package io.github.tux4us.miriquidicoin.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import android.net.Uri
import io.github.tux4us.miriquidicoin.BuildInfo
import io.github.tux4us.miriquidicoin.ui.components.CoffeeButton
import io.github.tux4us.miriquidicoin.ui.components.rememberOpenCoffee
import io.github.tux4us.miriquidicoin.core.backup.BackupArchive
import io.github.tux4us.miriquidicoin.data.backup.ImportMode
import io.github.tux4us.miriquidicoin.ui.AppViewModel
import io.github.tux4us.miriquidicoin.ui.LoadedState
import io.github.tux4us.miriquidicoin.ui.components.GlassCard
import io.github.tux4us.miriquidicoin.ui.components.Pill
import io.github.tux4us.miriquidicoin.ui.components.ScreenHeader
import io.github.tux4us.miriquidicoin.ui.components.SectionTitle
import io.github.tux4us.miriquidicoin.ui.theme.MqColors
import java.time.LocalDate

private sealed interface PendingBackup {
    data class Export(val uri: Uri) : PendingBackup
    data class Import(val uri: Uri) : PendingBackup
}

@Composable
fun MoreScreen(data: LoadedState, vm: AppViewModel, onOpenSources: () -> Unit) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    var pending by remember { mutableStateOf<PendingBackup?>(null) }
    var showAddProfile by remember { mutableStateOf(false) }
    var showRename by remember { mutableStateOf(false) }
    var showDelete by remember { mutableStateOf(false) }

    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(BackupArchive.MIME_TYPE)) { uri ->
        if (uri != null) pending = PendingBackup.Export(uri)
    }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) pending = PendingBackup.Import(uri)
    }

    LazyColumn(contentPadding = screenPadding, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { ScreenHeader("Mehr", "Profile, Quellen, Backup, Einstellungen") }

        item { SectionTitle("Profile") }
        item {
            GlassCard {
                for (p in data.profiles) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = p.id == data.profile.id, onClick = { vm.switchProfile(p.id) })
                        Text(p.name, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                        if (p.id == data.meProfileId) { Pill("Ich", MqColors.Accent); Spacer(Modifier.width(6.dp)) }
                        if (p.syncId != null) { Pill("Nextcloud", MqColors.TextSecondary); Spacer(Modifier.width(6.dp)) }
                        if (p.withSampleData) Pill("Beispiel", MqColors.Taxable)
                    }
                }
                Row {
                    TextButton(onClick = { showAddProfile = true }) { Text("Profil hinzufügen", color = MqColors.Accent) }
                    TextButton(onClick = { showRename = true }) { Text("Umbenennen", color = MqColors.Accent) }
                    if (data.profile.id != data.meProfileId) TextButton(onClick = { vm.setMe(data.profile.id) }) { Text("Das bin ich", color = MqColors.Accent) }
                }
                TextButton(onClick = { showDelete = true }) { Text("Profil „${data.profile.name}“ löschen", color = MqColors.TextSecondary) }
                Text(
                    "Jedes Profil hat eine eigene verschlüsselte Datenbank. „Ich“ gilt nur auf diesem Gerät: Auf dem Telefon der anderen Person ist ihr eigenes Profil „Ich“.",
                    style = MaterialTheme.typography.bodySmall, color = MqColors.TextTertiary,
                )
            }
        }

        item { SectionTitle("Quellen (nur Bitcoin)") }
        item {
            GlassCard(onClick = onOpenSources) {
                Text("Quellen verwalten", style = MaterialTheme.typography.titleMedium, color = MqColors.Accent)
                Text("${data.accounts.size} eingebunden · BitBox-zpub, CSV-Importe, Coinbase", style = MaterialTheme.typography.bodySmall, color = MqColors.TextSecondary)
            }
        }

        item { SectionTitle("Backup") }
        item {
            GlassCard {
                Text("Verschlüsselte Sicherung des aktuellen Profils", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Argon2id + AES-256-GCM. Speicherort frei wählbar, z. B. ein Ordner der Nextcloud-App. Die Datei ist bereits verschlüsselt, Nextcloud sieht keine Inhalte.",
                    style = MaterialTheme.typography.bodySmall, color = MqColors.TextSecondary,
                )
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { exportLauncher.launch("MiriquidiCoin_${data.profile.name}_${LocalDate.now()}.${BackupArchive.FILE_EXTENSION}") },
                        colors = ButtonDefaults.buttonColors(containerColor = MqColors.Accent, contentColor = MqColors.Background),
                    ) { Text("Exportieren") }
                    OutlinedButton(onClick = { importLauncher.launch(arrayOf("*/*")) }) { Text("Importieren", color = MqColors.TextPrimary) }
                }
            }
        }

        item { SectionTitle("Synchronisation") }
        item { NextcloudCard(data, settings, vm) }

        item { SectionTitle("Sicherheit") }
        item { SecurityCard(settings, vm) }
        item { SectionTitle("Automatik") }
        item { BackgroundSyncCard(settings, vm) }
        item { AutoBackupCard(settings, vm) }
        item { SectionTitle("Privatsphäre im Netz") }
        item { TorCard(settings, vm) }

        item { SectionTitle("Steuerregeln") }
        item {
            GlassCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Regelwerk 2027 (Entwurf)", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Abgeltungsteuer statt Haltefrist für Anschaffungen ab 2027 laut Referentenentwurf vom 30.09.2026. Nicht beschlossen.",
                            style = MaterialTheme.typography.bodySmall, color = MqColors.TextSecondary,
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Switch(
                        checked = data.reform2027, onCheckedChange = vm::setReform2027,
                        colors = SwitchDefaults.colors(checkedTrackColor = MqColors.Accent, checkedThumbColor = MqColors.Background),
                    )
                }
                Spacer(Modifier.height(6.dp))
                Text("Verbrauchsfolge: FIFO je Wallet · Kurse: Tageskurse BTC/EUR · Haltefrist kalendertäglich (Europe/Berlin)", style = MaterialTheme.typography.bodySmall, color = MqColors.TextTertiary)
            }
        }

        item { SectionTitle("Unterstützen") }
        item {
            val openCoffee = rememberOpenCoffee()
            GlassCard {
                Text("Buy Me a Coffee", style = MaterialTheme.typography.titleMedium)
                Text(
                    "MiriquidiCoin ist kostenlos und quelloffen. Wenn dir die App hilft, kannst du die Weiterentwicklung mit einem Kaffee unterstützen.",
                    style = MaterialTheme.typography.bodySmall, color = MqColors.TextSecondary,
                )
                Spacer(Modifier.height(12.dp))
                CoffeeButton(Modifier.fillMaxWidth()) { openCoffee() }
                Spacer(Modifier.height(6.dp))
                Text("buymeacoffee.com/tux4us · öffnet den Browser", style = MaterialTheme.typography.bodySmall, color = MqColors.TextTertiary)
            }
        }

        item { SectionTitle("Datenschutz") }
        item {
            GlassCard {
                Text("Wer sieht was", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Alle Daten bleiben verschlüsselt auf diesem Gerät, außer du schaltest die Nextcloud-Synchronisation ein (dann nur Ende-zu-Ende-verschlüsselt). Kein Konto, kein Tracking. Netzwerk nur für Syncs: der Esplora-Server sieht einzelne Adressen (nicht die zpub), Coinbase deinen Read-only-Schlüssel, Bitstamp nur Kursabfragen (ist Bitstamp nicht erreichbar, kommt der aktuelle Kurs ersatzweise von Kraken oder Coinbase, ebenfalls ohne Bezug zu dir). Mit Tor sieht keiner davon deine IP-Adresse.",
                    style = MaterialTheme.typography.bodySmall, color = MqColors.TextSecondary,
                )
                Spacer(Modifier.height(6.dp))
                Text("MiriquidiCoin ${BuildInfo.VERSION_NAME} · keine Steuerberatung", style = MaterialTheme.typography.bodySmall, color = MqColors.TextTertiary)
            }
        }
    }

    pending?.let { p ->
        PasswordDialog(
            isExport = p is PendingBackup.Export,
            onDismiss = { pending = null },
            onConfirm = { password, mode ->
                when (p) {
                    is PendingBackup.Export -> vm.exportBackup(p.uri, password)
                    is PendingBackup.Import -> vm.importBackup(p.uri, password, mode)
                }
                pending = null
            },
        )
    }

    if (showDelete) {
        val p = data.profile
        val last = data.profiles.size <= 1
        var removeRemote by remember { mutableStateOf(true) }
        AlertDialog(
            onDismissRequest = { showDelete = false },
            title = { Text(if (last) "Letztes Profil" else "Profil „${p.name}“ löschen?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        if (last) "Das letzte Profil kann nicht gelöscht werden. Lege zuerst mit „Profil hinzufügen“ ein neues Profil an, dann lässt sich dieses löschen."
                        else "Alle Quellen, Transaktionen, Korrekturen und Kurse dieses Profils werden auf diesem Gerät endgültig gelöscht, " +
                            "ebenso sein Datenbankschlüssel und ein gespeicherter Coinbase-Schlüssel. Backups (.mqcbak) bleiben erhalten.",
                        style = MaterialTheme.typography.bodySmall, color = MqColors.TextSecondary,
                    )
                    if (!last && p.syncId != null) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            androidx.compose.material3.Checkbox(checked = removeRemote, onCheckedChange = { removeRemote = it })
                            Text("Auch die Sync-Datei dieses Geräts auf der Nextcloud löschen", style = MaterialTheme.typography.bodyMedium)
                        }
                        Text(
                            "Das Profil bleibt auf der Nextcloud und auf den anderen Geräten erhalten; es lässt sich später mit dem Sync-Passwort wieder holen.",
                            style = MaterialTheme.typography.bodySmall, color = MqColors.TextTertiary,
                        )
                    }
                }
            },
            confirmButton = {
                if (!last) TextButton(onClick = { vm.deleteProfile(p.id, removeRemote); showDelete = false }) { Text("Endgültig löschen") }
            },
            dismissButton = { TextButton(onClick = { showDelete = false }) { Text(if (last) "OK" else "Abbrechen") } },
        )
    }

    if (showRename) {
        var name by remember { mutableStateOf(data.profile.name) }
        AlertDialog(
            onDismissRequest = { showRename = false },
            title = { Text("Profil umbenennen") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Name") }, singleLine = true)
                    Text("Der Name gilt nur auf diesem Gerät.", style = MaterialTheme.typography.bodySmall, color = MqColors.TextSecondary)
                }
            },
            confirmButton = { TextButton(enabled = name.isNotBlank(), onClick = { vm.renameProfile(data.profile.id, name); showRename = false }) { Text("Speichern") } },
            dismissButton = { TextButton(onClick = { showRename = false }) { Text("Abbrechen") } },
        )
    }

    if (showAddProfile) {
        var name by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showAddProfile = false },
            title = { Text("Neues Profil") },
            text = { OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Name") }, singleLine = true) },
            confirmButton = { TextButton(onClick = { vm.addProfile(name); showAddProfile = false }) { Text("Anlegen") } },
            dismissButton = { TextButton(onClick = { showAddProfile = false }) { Text("Abbrechen") } },
        )
    }
}

@Composable
private fun PasswordDialog(isExport: Boolean, onDismiss: () -> Unit, onConfirm: (CharArray, ImportMode) -> Unit) {
    var pw by remember { mutableStateOf("") }
    var pw2 by remember { mutableStateOf("") }
    var mode by remember { mutableStateOf(ImportMode.REPLACE) }
    val valid = if (isExport) pw.length >= 10 && pw == pw2 else pw.isNotEmpty()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (isExport) "Backup-Passwort festlegen" else "Backup entschlüsseln") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = pw, onValueChange = { pw = it }, label = { Text("Passwort") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                )
                if (isExport) {
                    OutlinedTextField(
                        value = pw2, onValueChange = { pw2 = it }, label = { Text("Wiederholen") }, singleLine = true,
                        visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    )
                    Text("Mindestens 10 Zeichen. Ohne Passwort ist das Backup nicht wiederherstellbar.", style = MaterialTheme.typography.bodySmall, color = MqColors.TextTertiary)
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = mode == ImportMode.REPLACE, onClick = { mode = ImportMode.REPLACE }); Text("Ersetzen")
                        Spacer(Modifier.width(8.dp))
                        RadioButton(selected = mode == ImportMode.MERGE, onClick = { mode = ImportMode.MERGE }); Text("Zusammenführen")
                    }
                }
            }
        },
        confirmButton = { TextButton(enabled = valid, onClick = { onConfirm(pw.toCharArray(), mode) }) { Text(if (isExport) "Speichern" else "Einspielen") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Abbrechen") } },
    )
}
