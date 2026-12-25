package io.github.tux4us.miriquidicoin.work

import android.content.Context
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
import io.github.tux4us.miriquidicoin.data.settings.Settings
import java.util.concurrent.TimeUnit

// Der Ablauf der Aufgaben steht in BackgroundJobs (:shared). Klassennamen nicht ändern: WorkManager speichert sie.

private val CoroutineWorker.jobs get() = (applicationContext as MiriquidiApp).container.jobs

/** Hintergrund-Sync. Netzprobleme: WorkManager versucht es mit Backoff später erneut (bis zu 3 Versuche je Lauf). */
class SyncWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result = if (!jobs.sync() && runAttemptCount < 3) Result.retry() else Result.success()
}

/** Automatisches Backup in einen gewählten Ordner (Storage Access Framework). */
class BackupWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result = if (jobs.backup()) Result.success() else Result.failure()
}

/** Nextcloud-Synchronisation, periodisch und auf Anforderung. */
class CloudSyncWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result = if (!jobs.cloudSync() && runAttemptCount < 2) Result.retry() else Result.success()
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
