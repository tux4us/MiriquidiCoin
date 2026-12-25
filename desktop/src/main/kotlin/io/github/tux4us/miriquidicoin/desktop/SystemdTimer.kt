package io.github.tux4us.miriquidicoin.desktop

import java.io.File
import java.util.concurrent.TimeUnit

/** Richtet den stündlichen Hintergrundlauf als systemd-Timer des Benutzers ein (keine Root-Rechte, nur wenn Automatik eingeschaltet ist). */
class SystemdTimer(
    /** Pfad des installierten Programms; null beim Start aus Gradle, dann passiert nichts. */
    private val executable: String?,
    private val unitDir: File = File(System.getenv("XDG_CONFIG_HOME")?.takeIf { it.startsWith("/") } ?: "${System.getProperty("user.home")}/.config", "systemd/user"),
    private val systemctl: (List<String>) -> Unit = ::runSystemctl,
) {
    @Synchronized
    fun set(enabled: Boolean) {
        if (executable == null) return
        val service = File(unitDir, "$NAME.service")
        val timer = File(unitDir, "$NAME.timer")
        if (!enabled) {
            if (!timer.exists() && !service.exists()) return
            systemctl(listOf("disable", "--now", "$NAME.timer"))
            timer.delete(); service.delete()
            systemctl(listOf("daemon-reload"))
            return
        }
        val serviceText = """
            [Unit]
            Description=MiriquidiCoin: Sync und Backup im Hintergrund
            ConditionPathExists=$executable

            [Service]
            Type=oneshot
            ExecStart="$executable" --background
            TimeoutStartSec=30min
        """.trimIndent() + "\n"
        val timerText = """
            [Unit]
            Description=MiriquidiCoin: stündlich prüfen, ob Sync oder Backup fällig ist

            [Timer]
            OnCalendar=hourly
            RandomizedDelaySec=5min
            Persistent=true

            [Install]
            WantedBy=timers.target
        """.trimIndent() + "\n"
        if (service.exists() && service.readText() == serviceText && timer.exists() && timer.readText() == timerText) return
        unitDir.mkdirs()
        service.writeText(serviceText); timer.writeText(timerText)
        systemctl(listOf("daemon-reload"))
        systemctl(listOf("enable", "--now", "$NAME.timer"))
    }

    private companion object {
        const val NAME = "miriquidicoin"
        fun runSystemctl(args: List<String>) {
            runCatching {
                ProcessBuilder(listOf("systemctl", "--user") + args)
                    .redirectError(ProcessBuilder.Redirect.DISCARD).redirectOutput(ProcessBuilder.Redirect.DISCARD).start().waitFor(20, TimeUnit.SECONDS)
            }
        }
    }
}
