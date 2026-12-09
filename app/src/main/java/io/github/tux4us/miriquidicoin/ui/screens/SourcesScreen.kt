package io.github.tux4us.miriquidicoin.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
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
import io.github.tux4us.miriquidicoin.core.bitcoin.ExtendedPublicKey
import io.github.tux4us.miriquidicoin.core.bitcoin.ScriptType
import io.github.tux4us.miriquidicoin.data.repo.TrackerRepository
import io.github.tux4us.miriquidicoin.data.repo.isPlausibleXpub
import androidx.compose.material3.TextButton
import androidx.compose.material3.RadioButton
import androidx.compose.ui.text.input.PasswordVisualTransformation
import io.github.tux4us.miriquidicoin.ui.AppViewModel
import io.github.tux4us.miriquidicoin.ui.CsvSource
import io.github.tux4us.miriquidicoin.ui.LoadedState
import io.github.tux4us.miriquidicoin.ui.components.Fmt
import io.github.tux4us.miriquidicoin.ui.components.GlassCard
import io.github.tux4us.miriquidicoin.ui.components.Pill
import io.github.tux4us.miriquidicoin.ui.components.ScreenHeader
import io.github.tux4us.miriquidicoin.ui.components.SectionTitle
import io.github.tux4us.miriquidicoin.ui.theme.MqColors
import io.github.tux4us.miriquidicoin.ui.theme.NumberStyle

/** Zentrale Stelle zum Einbinden von Wallets, Exchanges und CSV-Dateien. Erreichbar über Portfolio und Mehr. */
@Composable
fun SourcesScreen(data: LoadedState, vm: AppViewModel, onBack: () -> Unit) {
    var csvSource by remember { mutableStateOf(CsvSource.WALLET_OF_SATOSHI) }
    val csvLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.importCsv(uri, csvSource)
    }
    fun pickCsv(source: CsvSource) {
        csvSource = source
        csvLauncher.launch(arrayOf("text/*", "application/octet-stream"))
    }

    var walletName by remember { mutableStateOf("BitBox") }
    var xpub by remember { mutableStateOf("") }
    val xpubValid = isPlausibleXpub(xpub.trim())
    val detected = remember(xpub) { runCatching { ExtendedPublicKey.parse(xpub.trim()).defaultScriptType }.getOrNull() }
    var taproot by remember { mutableStateOf(false) }
    var esplora by remember(data.esploraUrl) { mutableStateOf(data.esploraUrl) }
    var fallback by remember(data.esploraFallbackUrl) { mutableStateOf(data.esploraFallbackUrl.orEmpty()) }
    var cbKeyName by remember { mutableStateOf("") }
    var cbPem by remember { mutableStateOf("") }
    var deleteAcc by remember { mutableStateOf<io.github.tux4us.miriquidicoin.core.model.Account?>(null) }

    LazyColumn(contentPadding = screenPadding, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    painterResource(R.drawable.ic_back), contentDescription = "Zurück", tint = MqColors.TextPrimary,
                    modifier = Modifier.size(28.dp).clickable(onClick = onBack).padding(2.dp),
                )
                ScreenHeader("Quellen", "Wallets, Exchanges und CSV-Importe (nur Bitcoin)")
            }
        }

        item { SectionTitle("Eingebunden (${data.accounts.size})") }
        items(data.accounts, key = { it.id }) { acc ->
            val sats = data.result.holdingSats(acc.id)
            GlassCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(acc.label, style = MaterialTheme.typography.titleMedium)
                        Text(sourceLabel(acc.source), style = MaterialTheme.typography.bodySmall, color = MqColors.TextTertiary)
                    }
                    Text(Fmt.btc(sats), style = MaterialTheme.typography.bodySmall.merge(NumberStyle), color = MqColors.TextSecondary)
                }
                val xp = acc.xpub
                if (xp != null && isPlausibleXpub(xp)) {
                    TextButton(onClick = { vm.syncWallet(acc.id) }) { Text("Synchronisieren (Esplora)", color = MqColors.Accent) }
                } else if (acc.id == "coinbase" && data.coinbaseKeyName != null) {
                    TextButton(onClick = { vm.syncCoinbase() }) { Text("Synchronisieren (API)", color = MqColors.Accent) }
                }
                TextButton(onClick = { deleteAcc = acc }) { Text("Quelle löschen", color = MqColors.TextSecondary) }
            }
        }

        item {
            GlassCard {
                Text("BTC/EUR-Kurse", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Tageskurse (Schlusskurs) von Bitstamp ab 2023 bzw. ab deiner ersten Transaktion. Die Abfrage enthält keine Adressen. " +
                        "Aktueller Kurs: ${Fmt.eur(data.priceEur)}",
                    style = MaterialTheme.typography.bodySmall, color = MqColors.TextSecondary,
                )
                TextButton(onClick = { vm.syncPrices() }) { Text("Kurse aktualisieren", color = MqColors.Accent) }
            }
        }

        item { SectionTitle("Hinzufügen") }

        item {
            GlassCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("BitBox (watch-only)", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    Pill("bereit", MqColors.Gain)
                }
                Text(
                    "zpub aus der BitBoxApp: Konto öffnen → Kontoinformationen → erweiterter öffentlicher Schlüssel. " +
                        "Damit kann die App nur lesen, nie Geld bewegen. Die zpub bleibt auf dem Gerät; der Esplora-Server sieht nur einzelne Adressen. " +
                        "Für Taproot-Konten den xpub eingeben und Taproot wählen.",
                    style = MaterialTheme.typography.bodySmall, color = MqColors.TextSecondary,
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(walletName, { walletName = it }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(
                    xpub, { xpub = it }, label = { Text("zpub / xpub") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    isError = xpub.isNotBlank() && !xpubValid,
                    supportingText = { if (xpub.isNotBlank() && !xpubValid) Text("Ungültiges Format") },
                )
                if (detected != null) {
                    Text("Erkannt: ${detected.label}", style = MaterialTheme.typography.bodySmall, color = MqColors.TextSecondary)
                    if (detected == ScriptType.P2PKH) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = !taproot, onClick = { taproot = false }); Text("Legacy (1…)")
                            RadioButton(selected = taproot, onClick = { taproot = true }); Text("Taproot (bc1p…)")
                        }
                    }
                }
                Spacer(Modifier.height(4.dp))
                Button(
                    enabled = xpubValid,
                    onClick = {
                        vm.addXpubWallet(walletName, xpub, if (detected == ScriptType.P2PKH && taproot) ScriptType.P2TR else null)
                        xpub = ""
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MqColors.Accent, contentColor = MqColors.Background),
                ) { Text("Wallet anlegen") }
            }
        }

        item {
            GlassCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Wallet of Satoshi (CSV)", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    Pill("bereit", MqColors.Gain)
                }
                Text(
                    "In Wallet of Satoshi: Einstellungen → Verlauf als CSV exportieren. Datei aufs Handy laden und hier auswählen. " +
                        "On-chain und Lightning, Zahlungen und Eingänge. Doppelte Zeilen werden übersprungen.",
                    style = MaterialTheme.typography.bodySmall, color = MqColors.TextSecondary,
                )
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = { pickCsv(CsvSource.WALLET_OF_SATOSHI) }) { Text("CSV auswählen", color = MqColors.TextPrimary) }
            }
        }

        item {
            GlassCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Pocket (CSV)", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    Pill("Format vorläufig", MqColors.Taxable)
                }
                Text(
                    "In Pocket: Account → Transactions → Export. Käufe werden mit den Eingängen auf der BitBox verknüpft. " +
                        "Das Spaltenformat ist noch angenommen und wird mit einer echten Datei angepasst.",
                    style = MaterialTheme.typography.bodySmall, color = MqColors.TextSecondary,
                )
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = { pickCsv(CsvSource.POCKET) }) { Text("CSV auswählen", color = MqColors.TextPrimary) }
            }
        }

        item {
            GlassCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Coinbase", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    Pill(if (data.coinbaseKeyName != null) "Schlüssel gespeichert" else "API oder CSV", if (data.coinbaseKeyName != null) MqColors.Gain else MqColors.TextTertiary)
                }
                Text(
                    "API: Im Coinbase-Developer-Portal einen API-Schlüssel mit Algorithmus ECDSA und NUR Leserechten (View) anlegen. " +
                        "Schlüsselname (organizations/…/apiKeys/…) und privaten Schlüssel (BEGIN EC PRIVATE KEY) hier einfügen. " +
                        "Der Schlüssel wird mit dem Android Keystore verschlüsselt und nicht ins Backup übernommen.",
                    style = MaterialTheme.typography.bodySmall, color = MqColors.TextSecondary,
                )
                if (data.coinbaseKeyName == null) {
                    OutlinedTextField(cbKeyName, { cbKeyName = it }, label = { Text("Schlüsselname") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(
                        cbPem, { cbPem = it }, label = { Text("Privater Schlüssel (PEM)") }, modifier = Modifier.fillMaxWidth(),
                        visualTransformation = PasswordVisualTransformation(), maxLines = 3,
                    )
                    Button(
                        enabled = cbKeyName.isNotBlank() && cbPem.contains("PRIVATE KEY"),
                        onClick = { vm.saveCoinbaseKey(cbKeyName, cbPem); cbPem = "" },
                        colors = ButtonDefaults.buttonColors(containerColor = MqColors.Accent, contentColor = MqColors.Background),
                    ) { Text("Schlüssel speichern") }
                } else {
                    Text("Schlüssel: ${data.coinbaseKeyName}", style = MaterialTheme.typography.bodySmall, color = MqColors.TextSecondary)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { vm.syncCoinbase() },
                            colors = ButtonDefaults.buttonColors(containerColor = MqColors.Accent, contentColor = MqColors.Background),
                        ) { Text("Synchronisieren") }
                        OutlinedButton(onClick = { vm.deleteCoinbaseKey() }) { Text("Schlüssel löschen", color = MqColors.TextPrimary) }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text("Alternativ: Coinbase → Berichte → Transaktionsverlauf als CSV.", style = MaterialTheme.typography.bodySmall, color = MqColors.TextSecondary)
                OutlinedButton(onClick = { pickCsv(CsvSource.COINBASE) }) { Text("Coinbase-CSV auswählen", color = MqColors.TextPrimary) }
            }
        }

        item { SectionTitle("Einstellungen") }
        item {
            GlassCard {
                Text("Esplora-Server für den Wallet-Abgleich", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Standard ist mempool.space. Für mehr Privatsphäre kannst du einen eigenen Server (z. B. mempool auf Umbrel/Start9) eintragen.",
                    style = MaterialTheme.typography.bodySmall, color = MqColors.TextSecondary,
                )
                OutlinedTextField(esplora, { esplora = it }, label = { Text("URL") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Row {
                    TextButton(onClick = { vm.setEsploraUrl(esplora) }) { Text("Speichern", color = MqColors.Accent) }
                    TextButton(onClick = { esplora = io.github.tux4us.miriquidicoin.core.sync.EsploraWalletSync.DEFAULT_ESPLORA; vm.setEsploraUrl(esplora) }) { Text("Standard", color = MqColors.TextSecondary) }
                }
                Spacer(Modifier.height(8.dp))
                Text("Ausweichserver", style = MaterialTheme.typography.titleSmall)
                Text(
                    "Wird nur genutzt, wenn der Server oben nicht erreichbar ist oder drosselt (z. B. „Unable to resolve host“ oder HTTP 429). " +
                        "Er sieht dann ebenfalls einzelne Adressen. Leer lassen = aus.",
                    style = MaterialTheme.typography.bodySmall, color = MqColors.TextSecondary,
                )
                OutlinedTextField(fallback, { fallback = it }, label = { Text("URL (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Row {
                    TextButton(onClick = { vm.setEsploraFallback(fallback) }) { Text("Speichern", color = MqColors.Accent) }
                    TextButton(onClick = { fallback = io.github.tux4us.miriquidicoin.core.sync.EsploraWalletSync.FALLBACK_ESPLORA; vm.setEsploraFallback(fallback) }) { Text("blockstream.info", color = MqColors.TextSecondary) }
                    if (data.esploraFallbackUrl != null) TextButton(onClick = { fallback = ""; vm.setEsploraFallback(null) }) { Text("Aus", color = MqColors.TextSecondary) }
                }
            }
        }
    }

    deleteAcc?.let { acc ->
        val count = data.events.count { it.accountId == acc.id }
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { deleteAcc = null },
            title = { Text("Quelle „${acc.label}“ löschen?") },
            text = {
                Text(
                    "Gelöscht werden die Quelle und ihre $count Transaktionen samt Rohdaten, Korrekturen und Transfer-Verknüpfungen. " +
                        "Gewinne, Verluste und Steuerreport werden danach neu berechnet. Ist das Profil mit der Nextcloud verbunden, " +
                        "wird die Löschung beim nächsten Sync auf die anderen Geräte übertragen." +
                        (if (acc.id == "coinbase") " Der Coinbase-API-Schlüssel wird ebenfalls gelöscht." else ""),
                    style = MaterialTheme.typography.bodySmall, color = MqColors.TextSecondary,
                )
            },
            confirmButton = { TextButton(onClick = { vm.deleteAccount(acc.id); deleteAcc = null }) { Text("Löschen") } },
            dismissButton = { TextButton(onClick = { deleteAcc = null }) { Text("Abbrechen") } },
        )
    }
}
