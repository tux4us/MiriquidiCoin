package io.github.tux4us.miriquidicoin.jobs

import io.github.tux4us.miriquidicoin.AppContainer
import io.github.tux4us.miriquidicoin.core.backup.BackupArchive
import io.github.tux4us.miriquidicoin.core.net.isNetworkProblem
import io.github.tux4us.miriquidicoin.data.repo.TrackerRepository
import io.github.tux4us.miriquidicoin.data.repo.isPlausibleXpub
import io.github.tux4us.miriquidicoin.platform.FileRef
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate

/** Ablauf der Hintergrundaufgaben. Angestoßen von WorkManager (Android) bzw. DesktopScheduler. */
class BackgroundJobs(private val c: AppContainer) {

    /**
     * Sync aller Profile: Kurse, xpub-Wallets (Esplora) und Coinbase (falls Schlüssel hinterlegt).
     * @return true, wenn alles geklappt hat
     */
    suspend fun sync(): Boolean = withContext(Dispatchers.IO) {
        c.settings.refresh()
        val log = mutableListOf<String>()
        var failed = false
        /** Erstes Netz-/DNS-Problem dieses Laufs. Danach keine weiteren Wallets abfragen, nur zählen. */
        var networkProblem: String? = null
        var skippedWallets = 0
        var newEvents = 0
        for (profile in c.profiles.all()) {
            val db = c.openStandalone(profile)
            try {
                val repo = TrackerRepository(db.dao())
                val http = c.http
                runCatching { repo.syncPrices(http) }.onFailure {
                    failed = true
                    if (it.isNetworkProblem()) networkProblem = networkProblem ?: (it.message ?: "Kursserver nicht erreichbar")
                    else log += "${profile.name}: Kurse – ${it.message}"
                }
                for (acc in db.dao().accounts()) {
                    val xp = acc.xpub ?: continue
                    if (!isPlausibleXpub(xp)) continue
                    if (networkProblem != null) { skippedWallets++; continue }
                    runCatching { repo.syncWallet(acc.id, http) {} }
                        .onSuccess { newEvents += it.imported; if (it.imported > 0) log += "${profile.name}/${acc.label}: ${it.imported} neu" }
                        .onFailure {
                            failed = true
                            if (it.isNetworkProblem()) { networkProblem = it.message; skippedWallets++ }
                            else log += "${profile.name}/${acc.label}: ${it.message}"
                        }
                }
                val keyName = c.keys.getSecret("coinbase_key_${profile.id}")
                val pem = c.keys.getSecret("coinbase_pem_${profile.id}")
                if (keyName != null && pem != null) {
                    runCatching { repo.syncCoinbase(keyName, pem, http) }
                        .onSuccess { newEvents += it.imported; if (it.imported > 0) log += "${profile.name}/Coinbase: ${it.imported} neu" }
                        .onFailure { failed = true; log += "${profile.name}/Coinbase: ${it.message}" }
                }
            } finally {
                db.close()
            }
        }
        // Eine kurze Meldung statt einer Zeile je Quelle
        networkProblem?.let { log.add(0, "$it · $skippedWallets Wallets übersprungen, neuer Versuch folgt automatisch") }
        if (log.isEmpty()) log += if (newEvents == 0) "alles aktuell" else "$newEvents neue Transaktionen"
        c.settings.update { it.copy(lastBgSyncMs = System.currentTimeMillis(), lastBgSyncResult = log.joinToString("; ").take(500)) }
        // Neu geholte Daten gleich an die anderen Geräte weitergeben
        if (c.settings.current.cloudAutoEnabled && c.cloud.isConfigured()) c.platform.scheduler.cloudSyncNow()
        !failed
    }

    /**
     * Backup aller Profile als .mqcbak in den gewählten Ordner, z. B. einen von Nextcloud synchronisierten.
     * Behält die letzten N Dateien je Profil. @return false, wenn Ordner oder Passwort fehlen
     */
    suspend fun backup(): Boolean = withContext(Dispatchers.IO) {
        c.settings.refresh()
        val s = c.settings.current
        val folder = s.autoBackupTreeUri?.let { c.platform.backupFolder(FileRef(it)) }
        val password = c.keys.getSecret(AUTO_BACKUP_PASSWORD)
        if (folder == null || password == null) {
            c.settings.update { it.copy(lastAutoBackupMs = System.currentTimeMillis(), lastAutoBackupResult = "Ordner nicht beschreibbar oder Passwort fehlt") }
            return@withContext false
        }
        val log = mutableListOf<String>()
        for (profile in c.profiles.all()) {
            val prefix = "MiriquidiCoin_${safe(profile.name)}_"
            val db = c.openStandalone(profile)
            try {
                val file = folder.create("$prefix${LocalDate.now()}_${System.currentTimeMillis() % 100000}.${BackupArchive.FILE_EXTENSION}")
                c.backup.export(db.dao(), profile.name, c.appVersion, file, password.toCharArray())
                // Aufräumen: nur die neuesten N behalten
                folder.list().filter { it.name.startsWith(prefix) && it.name.endsWith(BackupArchive.FILE_EXTENSION) }
                    .sortedByDescending { it.lastModifiedMs }.drop(s.autoBackupKeep).forEach { it.delete() }
                log += "${profile.name}: ok"
            } catch (e: Exception) {
                log += "${profile.name}: ${e.message}"
            } finally {
                db.close()
            }
        }
        c.settings.update { it.copy(lastAutoBackupMs = System.currentTimeMillis(), lastAutoBackupResult = log.joinToString("; ").take(500)) }
        true
    }

    /** Nextcloud-Synchronisation aller verbundenen Profile (Ende-zu-Ende-verschlüsselt). */
    suspend fun cloudSync(): Boolean = withContext(Dispatchers.IO) {
        c.settings.refresh()
        if (!c.cloud.isConfigured()) return@withContext true
        val (log, failed) = c.cloud.syncAll()
        c.settings.update {
            it.copy(lastCloudSyncMs = System.currentTimeMillis(), lastCloudSyncResult = log.joinToString("; ").ifBlank { "kein Profil verbunden" }.take(500))
        }
        !failed
    }

    private fun safe(name: String) = name.replace(Regex("[^A-Za-z0-9äöüÄÖÜß_-]"), "_")

    companion object {
        const val AUTO_BACKUP_PASSWORD = "auto_backup_password"
    }
}
