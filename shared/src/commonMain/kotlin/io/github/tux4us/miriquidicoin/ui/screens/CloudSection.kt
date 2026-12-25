package io.github.tux4us.miriquidicoin.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.tux4us.miriquidicoin.data.cloud.DiscoveredProfile
import io.github.tux4us.miriquidicoin.data.settings.Settings
import io.github.tux4us.miriquidicoin.platform.isDesktop
import io.github.tux4us.miriquidicoin.ui.AppViewModel
import io.github.tux4us.miriquidicoin.ui.LoadedState
import io.github.tux4us.miriquidicoin.ui.components.Fmt
import io.github.tux4us.miriquidicoin.ui.components.GlassCard
import io.github.tux4us.miriquidicoin.ui.theme.MqColors
import java.time.Instant

private val pwOptions = KeyboardOptions(keyboardType = KeyboardType.Password)

@Composable
private fun Hint(text: String) = Text(text, style = MaterialTheme.typography.bodySmall, color = MqColors.TextSecondary)

@Composable
private fun PrimaryButton(text: String, enabled: Boolean = true, onClick: () -> Unit) = Button(
    onClick = onClick, enabled = enabled,
    colors = ButtonDefaults.buttonColors(containerColor = MqColors.Accent, contentColor = MqColors.Background),
) { Text(text) }

/** Nextcloud-Synchronisation: Zugang, Profil hochladen/verbinden, Automatik. */
@Composable
fun NextcloudCard(data: LoadedState, s: Settings, vm: AppViewModel) {
    var showEnable by remember { mutableStateOf(false) }
    var showDiscover by remember { mutableStateOf(false) }
    var confirmDisconnect by remember { mutableStateOf(false) }
    var confirmForget by remember { mutableStateOf(false) }
    val discovered by vm.discovered.collectAsStateWithLifecycle()

    GlassCard {
        Text("Nextcloud-Synchronisation", style = MaterialTheme.typography.titleMedium)
        Hint(
            "Profile zwischen Geräten abgleichen, z. B. im Haushalt. Ende-zu-Ende-verschlüsselt mit einem Sync-Passwort je Profil: " +
                "Die Nextcloud sieht nur Chiffrat und zufällige IDs, keine Namen, Beträge oder Adressen.",
        )
        Spacer(Modifier.height(10.dp))
        if (!data.cloudConfigured) {
            LoginForm(s, vm)
        } else {
            Text("Angemeldet als ${s.cloudUserId ?: s.cloudLogin} · Ordner „${s.cloudFolder}“", style = MaterialTheme.typography.bodyMedium)
            Text(s.cloudServer.orEmpty(), style = MaterialTheme.typography.bodySmall, color = MqColors.TextTertiary)
            HorizontalDivider(color = MqColors.GlassBorder, modifier = Modifier.padding(vertical = 10.dp))

            Text("Aktuelles Profil: ${data.profile.name}", style = MaterialTheme.typography.titleSmall)
            if (data.profile.syncId != null) {
                Hint("Wird synchronisiert (ID ${data.profile.syncId.take(8)}…).")
                TextButton(onClick = { confirmDisconnect = true }) { Text("Auf diesem Gerät trennen", color = MqColors.Accent) }
            } else {
                Hint("Noch nicht verbunden.")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { showEnable = true }) { Text("Profil hochladen", color = MqColors.Accent) }
                }
            }
            TextButton(onClick = { showDiscover = true }) { Text("Profil von der Nextcloud holen", color = MqColors.Accent) }

            HorizontalDivider(color = MqColors.GlassBorder, modifier = Modifier.padding(vertical = 10.dp))
            SwitchRow("Automatisch synchronisieren", "Alle verbundenen Profile im Hintergrund abgleichen", s.cloudAutoEnabled) {
                vm.setCloudAuto(it, s.cloudWifiOnly, s.cloudIntervalHours)
            }
            if (s.cloudAutoEnabled) {
                Spacer(Modifier.height(8.dp))
                if (!isDesktop) {
                    SwitchRow("Nur im WLAN", null, s.cloudWifiOnly) { vm.setCloudAuto(true, it, s.cloudIntervalHours) }
                    Spacer(Modifier.height(8.dp))
                }
                Choice(listOf(1 to "stündlich", 6 to "alle 6 Stunden", 24 to "täglich"), s.cloudIntervalHours) { vm.setCloudAuto(true, s.cloudWifiOnly, it) }
            }
            HorizontalDivider(color = MqColors.GlassBorder, modifier = Modifier.padding(top = 10.dp, bottom = 6.dp))
            Text(lastRun(s.lastCloudSyncMs, s.lastCloudSyncResult), style = MaterialTheme.typography.bodySmall, color = MqColors.TextSecondary)
            Row {
                TextButton(onClick = vm::cloudSyncNow) { Text("Jetzt synchronisieren", color = MqColors.Accent) }
                TextButton(onClick = { confirmForget = true }) { Text("Zugang entfernen", color = MqColors.TextSecondary) }
            }
        }
    }

    if (showEnable) EnableDialog(data, onDismiss = { showEnable = false }) { name, pw -> vm.enableCloud(name, pw); showEnable = false }
    if (showDiscover || discovered != null) {
        DiscoverDialog(data, discovered, vm, onDismiss = { showDiscover = false; vm.clearDiscovered() })
    }
    if (confirmDisconnect) ConfirmDialog(
        "Profil trennen?",
        "„${data.profile.name}“ wird auf diesem Gerät nicht mehr synchronisiert. Die lokalen Daten bleiben, ebenso die Daten auf der Nextcloud und auf anderen Geräten.",
        "Trennen", onDismiss = { confirmDisconnect = false },
    ) { vm.disconnectCloud(); confirmDisconnect = false }
    if (confirmForget) ConfirmDialog(
        "Nextcloud-Zugang entfernen?",
        "Alle Profile werden auf diesem Gerät getrennt und App-Passwort sowie Sync-Schlüssel gelöscht. Lokale Daten und die Daten auf der Nextcloud bleiben erhalten.",
        "Entfernen", onDismiss = { confirmForget = false },
    ) { vm.forgetCloud(); confirmForget = false }
}

@Composable
private fun LoginForm(s: Settings, vm: AppViewModel) {
    var server by remember { mutableStateOf(s.cloudServer ?: "https://") }
    var login by remember { mutableStateOf(s.cloudLogin.orEmpty()) }
    var pw by remember { mutableStateOf("") }
    var folder by remember { mutableStateOf(s.cloudFolder) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(server, { server = it.trim() }, label = { Text("Server-Adresse") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
        OutlinedTextField(login, { login = it }, label = { Text("Benutzername") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(pw, { pw = it }, label = { Text("App-Passwort") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
            visualTransformation = PasswordVisualTransformation(), keyboardOptions = pwOptions)
        OutlinedTextField(folder, { folder = it }, label = { Text("Ordner") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Hint(
            "App-Passwort anlegen: Nextcloud im Browser → Persönliche Einstellungen → Sicherheit → „Neues App-Passwort erstellen“. " +
                "Nicht das normale Login-Passwort verwenden. Es wird verschlüsselt auf diesem Gerät gespeichert.",
        )
        Hint(
            "Haushalt: Eine Person legt den Ordner an und teilt ihn in Nextcloud mit der anderen (mit Bearbeitungsrecht). " +
                "Jede Person trägt hier ihr eigenes Konto und den geteilten Ordner ein, so wie er in ihrer Nextcloud heißt.",
        )
        PrimaryButton("Verbinden", enabled = server.startsWith("https://") && server.length > 9 && login.isNotBlank() && pw.isNotBlank()) {
            vm.configureCloud(server, login, pw, folder); pw = ""
        }
    }
}

@Composable
private fun EnableDialog(data: LoadedState, onDismiss: () -> Unit, onConfirm: (String, CharArray) -> Unit) {
    val suggested = data.profile.name.takeUnless { it.equals("Ich", ignoreCase = true) }.orEmpty()
    var name by remember { mutableStateOf(suggested) }
    var pw by remember { mutableStateOf("") }
    var pw2 by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Profil hochladen") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("Name der Person") }, singleLine = true)
                Hint("Unter diesem Namen erscheint das Profil auf anderen Geräten, z. B. „Anna“. Bitte nicht „Ich“: Wer „Ich“ ist, legt jedes Gerät selbst fest.")
                OutlinedTextField(pw, { pw = it }, label = { Text("Sync-Passwort") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), keyboardOptions = pwOptions)
                OutlinedTextField(pw2, { pw2 = it }, label = { Text("Wiederholen") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), keyboardOptions = pwOptions)
                Hint(
                    "Mindestens 10 Zeichen. Wer dieses Passwort kennt, kann das Profil auf einem anderen Gerät öffnen und ändern. " +
                        "Für beide Profile eines Haushalts dasselbe Passwort zu nehmen ist bequem; getrennte Passwörter halten die Profile getrennt. " +
                        "Notiere es dir: Ohne Passwort ist kein Verbinden möglich.",
                )
            }
        },
        confirmButton = {
            TextButton(enabled = name.isNotBlank() && !name.trim().equals("Ich", true) && pw.length >= 10 && pw == pw2, onClick = { onConfirm(name.trim(), pw.toCharArray()) }) { Text("Hochladen") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Abbrechen") } },
    )
}

@Composable
private fun DiscoverDialog(data: LoadedState, found: List<DiscoveredProfile>?, vm: AppViewModel, onDismiss: () -> Unit) {
    var pw by remember { mutableStateOf("") }
    var selected by remember(found) { mutableStateOf(found?.singleOrNull()?.syncId) }
    /** null = neues Profil anlegen */
    var target by remember { mutableStateOf<String?>(null) }
    val mergeCandidates = data.profiles.filter { it.syncId == null && !it.withSampleData }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Profil von der Nextcloud holen") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(pw, { pw = it }, label = { Text("Sync-Passwort") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), keyboardOptions = pwOptions)
                if (found == null) {
                    Hint("Die Namen der Profile sind verschlüsselt. Die App probiert das Passwort an allen Profilen im Ordner aus.")
                } else if (found.isEmpty()) {
                    Hint("Kein Profil ließ sich mit diesem Passwort öffnen.")
                } else {
                    Text("Gefunden", style = MaterialTheme.typography.titleSmall)
                    for (p in found) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = selected == p.syncId, onClick = { selected = p.syncId })
                            Column {
                                Text(p.displayName, style = MaterialTheme.typography.bodyLarge)
                                Text("angelegt ${Fmt.dateTime(Instant.ofEpochMilli(p.createdAtMs))}", style = MaterialTheme.typography.bodySmall, color = MqColors.TextTertiary)
                            }
                        }
                    }
                    Text("Auf diesem Gerät", style = MaterialTheme.typography.titleSmall)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = target == null, onClick = { target = null }); Text("als neues Profil anlegen")
                    }
                    for (p in mergeCandidates) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = target == p.id, onClick = { target = p.id }); Text("mit „${p.name}“ zusammenführen")
                        }
                    }
                    if (target != null) Hint("Gleiche Einträge übernimmt die App von der Nextcloud; Einträge, die nur hier vorhanden sind, bleiben und werden hochgeladen.")
                }
            }
        },
        confirmButton = {
            if (found.isNullOrEmpty()) {
                TextButton(enabled = pw.isNotEmpty(), onClick = { vm.discoverCloud(pw.toCharArray()) }) { Text("Suchen") }
            } else {
                TextButton(enabled = selected != null && pw.isNotEmpty(), onClick = { vm.joinCloud(selected!!, pw.toCharArray(), target); onDismiss() }) { Text("Verbinden") }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Abbrechen") } },
    )
}

@Composable
private fun ConfirmDialog(title: String, text: String, confirm: String, onDismiss: () -> Unit, onConfirm: () -> Unit) = AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(title) },
    text = { Hint(text) },
    confirmButton = { TextButton(onClick = onConfirm) { Text(confirm) } },
    dismissButton = { TextButton(onClick = onDismiss) { Text("Abbrechen") } },
)
