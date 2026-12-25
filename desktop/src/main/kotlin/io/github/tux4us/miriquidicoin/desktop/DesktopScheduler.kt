package io.github.tux4us.miriquidicoin.desktop

import io.github.tux4us.miriquidicoin.AppContainer
import io.github.tux4us.miriquidicoin.data.settings.Settings
import io.github.tux4us.miriquidicoin.platform.JobScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Hintergrundaufgaben auf dem Desktop. Solange das Fenster offen ist, prüft [start] jede Minute, was fällig ist.
 * Bei geschlossenem Fenster startet ein systemd-Benutzer-Timer stündlich "miriquidicoin --background" (siehe [SystemdTimer]),
 * das über [runDue] dieselbe Prüfung einmal ausführt.
 */
class DesktopScheduler(private val timer: SystemdTimer, private val now: () -> Long = System::currentTimeMillis) : JobScheduler {
    enum class Task { SYNC, BACKUP, CLOUD }

    lateinit var container: AppContainer
    /** Wird nach jedem Lauf aufgerufen, damit die Oberfläche neue Daten lädt. */
    var onFinished: () -> Unit = {}

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val oneAtATime = Mutex()
    private val retryAt = mutableMapOf<Task, Long>()
    private val failures = mutableMapOf<Task, Int>()

    fun start(): Job = scope.launch { while (isActive) { runDue(); delay(60_000) } }

    suspend fun runDue(): Boolean {
        var ok = true
        for (t in Task.entries) if (isDue(t, container.settings.current)) ok = run(t) && ok
        return ok
    }

    fun isDue(t: Task, s: Settings): Boolean {
        retryAt[t]?.let { return now() >= it }
        val (enabled, last, interval) = when (t) {
            Task.SYNC -> Triple(s.bgSyncEnabled, s.lastBgSyncMs, s.bgSyncIntervalHours * HOUR)
            Task.BACKUP -> Triple(s.autoBackupEnabled && s.autoBackupTreeUri != null, s.lastAutoBackupMs, s.autoBackupIntervalDays * 24 * HOUR)
            Task.CLOUD -> Triple(s.cloudAutoEnabled && s.cloudServer != null, s.lastCloudSyncMs, s.cloudIntervalHours * HOUR)
        }
        // Eine Minute Spielraum, damit der stündliche Timer einen Lauf nicht knapp verpasst
        return enabled && now() - last >= interval - 60_000
    }

    private suspend fun run(t: Task): Boolean = oneAtATime.withLock {
        val ok = runCatching {
            when (t) {
                Task.SYNC -> container.jobs.sync()
                Task.BACKUP -> container.jobs.backup()
                Task.CLOUD -> container.jobs.cloudSync()
            }
        }.getOrDefault(false)
        // Nach Netzproblemen bis zu drei weitere Versuche (5, 10, 20 Minuten), danach wieder im normalen Takt
        val n = if (ok) 0 else failures.getOrDefault(t, 0) + 1
        if (n in 1..3 && t != Task.BACKUP) { failures[t] = n; retryAt[t] = now() + (5 * 60_000L shl (n - 1)) }
        else { failures.remove(t); retryAt.remove(t) }
        onFinished()
        ok
    }

    override fun apply(settings: Settings) {
        if (!settings.bgSyncEnabled) forget(Task.SYNC)
        if (!settings.cloudAutoEnabled) forget(Task.CLOUD)
        val any = settings.bgSyncEnabled || settings.cloudAutoEnabled || (settings.autoBackupEnabled && settings.autoBackupTreeUri != null)
        // Ohne KWallet bräuchte der Hintergrundlauf das App-Passwort; dann laufen die Aufgaben nur bei offenem Fenster
        val headless = any && !container.platform.lock.mandatory
        scope.launch { timer.set(headless) }
    }

    private fun forget(t: Task) { retryAt.remove(t); failures.remove(t) }

    override fun syncNow() { scope.launch { run(Task.SYNC) } }
    override fun backupNow() { scope.launch { run(Task.BACKUP) } }
    override fun cloudSyncNow() { scope.launch { run(Task.CLOUD) } }

    private companion object { const val HOUR = 3_600_000L }
}
