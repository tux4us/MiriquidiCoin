package io.github.tux4us.miriquidicoin.core.net

import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URL

/** Minimaler HTTP-Client, austauschbar für Tests. Alle Netzwerkzugriffe der App laufen hierüber. */
fun interface Http {
    fun get(url: String, headers: Map<String, String>): String
}

/** @property retryAfterSec Wartezeit aus dem Retry-After-Header (z. B. bei HTTP 429), falls angegeben. */
class HttpException(val code: Int, message: String, val retryAfterSec: Long? = null) : IOException(message)

/**
 * Standard-Implementierung mit HttpURLConnection (JVM und Android). Kein Cookie, kein Tracking, neutraler User-Agent.
 * Mit [proxy] (z. B. SOCKS 127.0.0.1:9050 von Orbot) läuft der gesamte Verkehr über Tor; Hostnamen werden vom Proxy
 * aufgelöst, dadurch funktionieren auch .onion-Adressen.
 */
class UrlConnectionHttp(private val proxy: Proxy? = null, private val timeoutMs: Int = if (proxy != null) 60_000 else 20_000) : Http {
    override fun get(url: String, headers: Map<String, String>): String {
        val conn = (if (proxy != null) URL(url).openConnection(proxy) else URL(url).openConnection()) as HttpURLConnection
        try {
            conn.connectTimeout = timeoutMs
            conn.readTimeout = timeoutMs
            conn.setRequestProperty("User-Agent", "MiriquidiCoin")
            conn.setRequestProperty("Accept", "application/json")
            headers.forEach { (k, v) -> conn.setRequestProperty(k, v) }
            val code = conn.responseCode
            if (code !in 200..299) {
                val body = runCatching { conn.errorStream?.bufferedReader()?.use { it.readText() } }.getOrNull().orEmpty()
                val host = runCatching { URL(url).host }.getOrDefault("Server")
                // Kurze Meldung: HTML-Fehlerseiten nicht anzeigen, nur kurze Text-/JSON-Antworten
                val detail = body.trim().takeIf { it.isNotEmpty() && !it.startsWith("<") }?.lineSequence()?.first()?.take(120)
                val reason = when (code) { 429 -> "zu viele Anfragen"; 401, 403 -> "Zugriff verweigert"; 404 -> "nicht gefunden"; in 500..599 -> "Serverfehler"; else -> null }
                throw HttpException(
                    code, listOfNotNull("HTTP $code von $host", reason, detail).joinToString(": "),
                    conn.getHeaderField("Retry-After")?.trim()?.toLongOrNull(),
                )
            }
            return conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }
}

/**
 * Server nicht erreichbar: Name nicht auflösbar (DNS), keine Verbindung oder Zeitüberschreitung.
 * Typische Ursachen: kein Internet, Private DNS / Werbeblocker blockiert den Namen, Tor/Orbot läuft nicht.
 */
class NetworkUnavailableException(val host: String, message: String, cause: Throwable? = null) : IOException(message, cause)

/** Ist das ein Netz-/DNS-Problem (statt einer Antwort des Servers)? */
fun Throwable.isNetworkProblem(): Boolean = generateSequence(this) { it.cause }.any {
    it is NetworkUnavailableException || it is java.net.UnknownHostException || it is java.net.ConnectException ||
        it is java.net.NoRouteToHostException || it is java.net.SocketTimeoutException
}

/** Kurze, verständliche Meldung für Netzprobleme. */
fun networkProblemMessage(host: String, e: Throwable): String = when (generateSequence(e) { it.cause }.firstOrNull { it !is NetworkUnavailableException }) {
    is java.net.UnknownHostException -> "$host nicht erreichbar: Name nicht auflösbar. Sperrt ein DNS-Blocker (Pi-hole, Blockliste, Private DNS) $host? Sonst kein Internet."
    is java.net.SocketTimeoutException -> "$host antwortet nicht (Zeitüberschreitung)"
    else -> "$host nicht erreichbar (keine Verbindung)"
}

/** SOCKS-Proxy von Orbot auf diesem Gerät (Standardport 9050). */
fun torSocksProxy(port: Int = 9050): Proxy = Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", port))
