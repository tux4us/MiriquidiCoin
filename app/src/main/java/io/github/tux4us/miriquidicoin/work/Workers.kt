package io.github.tux4us.miriquidicoin.work

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import io.github.tux4us.miriquidicoin.MiriquidiApp
import io.github.tux4us.miriquidicoin.core.backup.BackupArchive
import io.github.tux4us.miriquidicoin.core.net.isNetworkProblem
import io.github.tux4us.miriquidicoin.data.repo.TrackerRepository
import io.github.tux4us.miriquidicoin.data.repo.isPlausibleXpub
import io.github.tux4us.miriquidicoin.data.settings.Settings
import java.time.LocalDate
import java.util.concurrent.TimeUnit

/**
 * Hintergrund-Sync aller Profile: Kurse, xpub-Wallets (Esplora) und Coinbase (falls Schlüssel hinterlegt).
 * Läuft nur, wenn in den Einstellungen aktiviert; optional nur im WLAN.
 */
class SyncWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { run() }

    private suspend fun run(): Result {
        val c = (applicationContext as MiriquidiApp).container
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
        if (c.settings.current.cloudAutoEnabled && c.cloud.isConfigured()) Scheduler.cloudSyncNow(applicationContext)
        // Netzprobleme: WorkManager versucht es mit Backoff später erneut (bis zu 3 Versuche je Lauf)
        return if (failed && runAttemptCount < 3) Result.retry() else Result.success()
    }
}

/**
 * Automatisches Backup aller Profile als .mqcbak in einen vom Nutzer gewählten Ordner (Storage Access Framework),
 * z. B. einen Ordner, den die Nextcloud-App synchronisiert. Behält die letzten N Dateien je Profil.
 */
class BackupWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val c = (applicationContext as MiriquidiApp).container
        c.settings.refresh()
        val s = c.settings.current
        val tree = s.autoBackupTreeUri?.let { DocumentFile.fromTreeUri(applicationContext, Uri.parse(it)) }
        val password = c.keys.getSecret(AUTO_BACKUP_PASSWORD)
        if (tree == null || !tree.canWrite() || password == null) {
            c.settings.update { it.copy(lastAutoBackupMs = System.currentTimeMillis(), lastAutoBackupResult = "Ordner nicht beschreibbar oder Passwort fehlt") }
            return Result.failure()
        }
        val log = mutableListOf<String>()
        for (profile in c.profiles.all()) {
            val prefix = "MiriquidiCoin_${safe(profile.name)}_"
            val db = c.openStandalone(profile)
            try {
                val file = tree.createFile(BackupArchive.MIME_TYPE, "$prefix${LocalDate.now()}_${System.currentTimeMillis() % 100000}.${BackupArchive.FILE_EXTENSION}")
                    ?: error("Datei konnte nicht angelegt werden")
                c.backup.export(db.dao(), profile.name, c.appVersion, file.uri, password.toCharArray())
                // Aufräumen: nur die neuesten N behalten
                tree.listFiles().filter { it.name?.startsWith(prefix) == true && it.name?.endsWith(BackupArchive.FILE_EXTENSION) == true }
                    .sortedByDescending { it.lastModified() }.drop(s.autoBackupKeep).forEach { it.delete() }
                log += "${profile.name}: ok"
            } catch (e: Exception) {
                log += "${profile.name}: ${e.message}"
            } finally {
                db.close()
            }
        }
        c.settings.update { it.copy(lastAutoBackupMs = System.currentTimeMillis(), lastAutoBackupResult = log.joinToString("; ").take(500)) }
        return Result.success()
    }

    private fun safe(name: String) = name.replace(Regex("[^A-Za-z0-9äöüÄÖÜß_-]"), "_")

    companion object {
        const val AUTO_BACKUP_PASSWORD = "auto_backup_password"
    }
}

/**
 * Nextcloud-Synchronisation aller verbundenen Profile (Ende-zu-Ende-verschlüsselt).
 * Läuft periodisch, wenn eingeschaltet, und auf Anforderung.
 */
class CloudSyncWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val c = (applicationContext as MiriquidiApp).container
        c.settings.refresh()
        if (!c.cloud.isConfigured()) return Result.success()
        val (log, failed) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { c.cloud.syncAll() }
        c.settings.update {
            it.copy(lastCloudSyncMs = System.currentTimeMillis(), lastCloudSyncResult = log.joinToString("; ").ifBlank { "kein Profil verbunden" }.take(500))
        }
        return if (failed && runAttemptCount < 2) Result.retry() else Result.success()
    }
}

/** Plant oder entfernt die periodischen Jobs entsprechend der Einstellungen. */
object Scheduler {
    private const val SYNC = "mq-sync"
    private const val BACKUP = "mq-backup"
    private const val CLOUD = "mq-cloud"

    fun apply(context: Context, s: Settings) {
        val wm = WorkManager.getInstance(context)
        if (s.bgSyncEnabled) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(if (s.bgSyncWifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
                .setRequiresBatteryNotLow(true)
                .build()
            wm.enqueueUniquePeriodicWork(
                SYNC, ExistingPeriodicWorkPolicy.UPDATE,
                PeriodicWorkRequestBuilder<SyncWorker>(s.bgSyncIntervalHours.toLong(), TimeUnit.HOURS).setConstraints(constraints)
                    .setBackoffCriteria(androidx.work.BackoffPolicy.EXPONENTIAL, 5, TimeUnit.MINUTES).build(),
            )
        } else wm.cancelUniqueWork(SYNC)

        if (s.autoBackupEnabled && s.autoBackupTreeUri != null) {
            wm.enqueueUniquePeriodicWork(
                BACKUP, ExistingPeriodicWorkPolicy.UPDATE,
                PeriodicWorkRequestBuilder<BackupWorker>(s.autoBackupIntervalDays.toLong(), TimeUnit.DAYS)
                    .setConstraints(Constraints.Builder().setRequiresBatteryNotLow(true).build()).build(),
            )
        } else wm.cancelUniqueWork(BACKUP)

        if (s.cloudAutoEnabled && s.cloudServer != null) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(if (s.cloudWifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
                .setRequiresBatteryNotLow(true)
                .build()
            wm.enqueueUniquePeriodicWork(
                CLOUD, ExistingPeriodicWorkPolicy.UPDATE,
                PeriodicWorkRequestBuilder<CloudSyncWorker>(s.cloudIntervalHours.toLong(), TimeUnit.HOURS).setConstraints(constraints).build(),
            )
        } else wm.cancelUniqueWork(CLOUD)
    }

    fun cloudSyncNow(context: Context) = WorkManager.getInstance(context)
        .enqueueUniqueWork("$CLOUD-now", ExistingWorkPolicy.KEEP, OneTimeWorkRequestBuilder<CloudSyncWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build())

    fun syncNow(context: Context) = WorkManager.getInstance(context)
        .enqueueUniqueWork("$SYNC-now", ExistingWorkPolicy.KEEP, OneTimeWorkRequestBuilder<SyncWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build())

    fun backupNow(context: Context) = WorkManager.getInstance(context)
        .enqueueUniqueWork("$BACKUP-now", ExistingWorkPolicy.KEEP, OneTimeWorkRequestBuilder<BackupWorker>().build())
}
