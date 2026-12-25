package io.github.tux4us.miriquidicoin.desktop

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import io.github.tux4us.miriquidicoin.ui.components.GlassBackground
import io.github.tux4us.miriquidicoin.ui.components.GlassCard
import io.github.tux4us.miriquidicoin.ui.theme.MqColors

@Composable
private fun Centered(content: @Composable () -> Unit) = GlassBackground {
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Column(Modifier.widthIn(max = 460.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text("MiriquidiCoin", style = MaterialTheme.typography.displaySmall)
            content()
        }
    }
}

@Composable
private fun Body(text: String) = Text(text, style = MaterialTheme.typography.bodyMedium, color = MqColors.TextSecondary)

@Composable
private fun Primary(text: String, enabled: Boolean = true, onClick: () -> Unit) = Button(
    onClick, enabled = enabled, colors = ButtonDefaults.buttonColors(containerColor = MqColors.Accent, contentColor = MqColors.Background),
) { Text(text) }

@Composable
private fun PasswordField(value: String, label: String, modifier: Modifier = Modifier, onDone: () -> Unit, onChange: (String) -> Unit) = OutlinedTextField(
    value, onChange, label = { Text(label) }, singleLine = true, modifier = modifier.fillMaxWidth(),
    visualTransformation = PasswordVisualTransformation(),
    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { onDone() }),
)

@Composable
internal fun OpeningScreen() = Centered { CircularProgressIndicator(color = MqColors.Accent) }

@Composable
internal fun MessageScreen(message: String, actions: List<Pair<String, () -> Unit>>) = Centered {
    GlassCard {
        Body(message)
        Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) { for ((label, run) in actions) Primary(label, onClick = run) }
    }
}

@Composable
internal fun PasswordScreen(title: String, hint: String?, wrong: Boolean, onUnlock: (CharArray) -> Unit) = Centered {
    var pw by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    fun submit() { if (pw.isNotEmpty()) onUnlock(pw.toCharArray()) }
    LaunchedEffect(Unit) { focus.requestFocus() }
    GlassCard {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            hint?.let { Body(it) }
            PasswordField(pw, "App-Passwort", Modifier.focusRequester(focus), ::submit) { pw = it }
            if (wrong) Text("Falsches Passwort", style = MaterialTheme.typography.bodySmall, color = MqColors.Loss)
            Primary("Entsperren", pw.isNotEmpty(), ::submit)
        }
    }
}

@Composable
internal fun NewVaultScreen(reason: String, onRetry: () -> Unit, onPassword: (CharArray) -> Unit) = Centered {
    var pw by remember { mutableStateOf("") }
    var pw2 by remember { mutableStateOf("") }
    val valid = pw.length >= 8 && pw == pw2
    fun submit() { if (valid) onPassword(pw.toCharArray()) }
    GlassCard {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("KWallet ist nicht verfügbar", style = MaterialTheme.typography.titleMedium)
            Body("Normalerweise liegt der Schlüssel für deine Daten in der KDE-Brieftasche. Du kannst KWallet in den Systemeinstellungen einschalten und es noch einmal versuchen, oder stattdessen ein App-Passwort festlegen.")
            Text(reason, style = MaterialTheme.typography.bodySmall, color = MqColors.TextTertiary)
            TextButton(onRetry) { Text("KWallet erneut versuchen", color = MqColors.Accent) }
            PasswordField(pw, "App-Passwort (mindestens 8 Zeichen)", onDone = ::submit) { pw = it }
            PasswordField(pw2, "Wiederholen", onDone = ::submit) { pw2 = it }
            Body("Das Passwort wird bei jedem Start abgefragt. Ohne das Passwort sind die Daten auf diesem Rechner nicht mehr lesbar.")
            Primary("Mit App-Passwort starten", valid, ::submit)
        }
    }
}

@Composable
internal fun WalletProblemScreen(reason: String, onRetry: () -> Unit, onStartOver: () -> Unit) = Centered {
    var confirm by remember { mutableStateOf(false) }
    GlassCard {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Schlüssel nicht erreichbar", style = MaterialTheme.typography.titleMedium)
            Body("Der Schlüssel für deine Daten liegt in der KDE-Brieftasche, ließ sich aber nicht lesen. Deine Daten sind unverändert vorhanden. Öffne die Brieftasche und versuche es noch einmal.")
            Text(reason, style = MaterialTheme.typography.bodySmall, color = MqColors.TextTertiary)
            Primary("Erneut versuchen", onClick = onRetry)
            if (!confirm) TextButton({ confirm = true }) { Text("Neu einrichten …", color = MqColors.TextSecondary) }
            else {
                Body("Neu einrichten beginnt mit leeren Profilen. Der bisherige Datenordner wird nicht gelöscht, sondern nur umbenannt. Deine Profile holst du danach über die Nextcloud-Synchronisation oder ein Backup zurück.")
                TextButton(onStartOver) { Text("Datenordner umbenennen und neu beginnen", color = MqColors.Loss) }
            }
        }
    }
}
