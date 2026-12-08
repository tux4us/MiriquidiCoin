package io.github.tux4us.miriquidicoin.core.cloud

/**
 * Hybrid Logical Clock: Versionsstempel für Zeilen, die zwischen Geräten synchronisiert werden.
 *
 * Format (feste Breite, daher lexikografisch vergleichbar): `mmmmmmmmmmmmmmm.cccccc.<deviceId>`
 *  - 15 Stellen Millisekunden seit 1970 (Wanduhr, aber nie rückwärts),
 *  - 6 Stellen Zähler für mehrere Änderungen in derselben Millisekunde,
 *  - Geräte-ID als eindeutiger Tie-Breaker.
 *
 * Eine Änderung gewinnt gegen eine andere, wenn ihr Stempel größer ist ("last writer wins").
 * Geht die Uhr eines Geräts nach, sorgt [observe] dafür, dass seine nächsten Änderungen trotzdem
 * nach allem liegen, was es schon gesehen hat.
 */
class Hlc(private val deviceId: String, private val clock: () -> Long = System::currentTimeMillis) {
    private var lastMs = 0L
    private var counter = 0

    init {
        require(deviceId.isNotBlank() && '.' !in deviceId) { "Ungültige Geräte-ID" }
    }

    /** Neuer, streng monoton steigender Stempel. */
    @Synchronized
    fun next(): String {
        val now = clock()
        if (now > lastMs) {
            lastMs = now; counter = 0
        } else {
            counter++
            if (counter > MAX_COUNTER) { lastMs++; counter = 0 }
        }
        return format(lastMs, counter, deviceId)
    }

    /** Fremden oder gespeicherten Stempel berücksichtigen, damit [next] danach liegt. */
    @Synchronized
    fun observe(stamp: String) {
        val (ms, c) = parse(stamp) ?: return
        if (ms > lastMs || (ms == lastMs && c > counter)) { lastMs = ms; counter = c }
    }

    companion object {
        private const val MAX_COUNTER = 999_999

        fun format(ms: Long, counter: Int, deviceId: String) = "%015d.%06d.%s".format(ms, counter, deviceId)

        fun parse(stamp: String): Pair<Long, Int>? {
            val parts = stamp.split('.', limit = 3)
            if (parts.size != 3 || parts[0].length != 15 || parts[1].length != 6) return null
            val ms = parts[0].toLongOrNull() ?: return null
            val c = parts[1].toIntOrNull() ?: return null
            return ms to c
        }

        fun isValid(stamp: String) = parse(stamp) != null

        fun millisOf(stamp: String): Long? = parse(stamp)?.first
    }
}
