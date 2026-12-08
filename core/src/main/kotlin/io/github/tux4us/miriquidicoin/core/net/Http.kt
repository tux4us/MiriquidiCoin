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

class HttpException(val code: Int, message: String) : IOException(message)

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
                val body = conn.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
                throw HttpException(code, "HTTP $code für ${url.substringBefore('?')}: ${body.take(200)}")
            }
            return conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }
}

/** SOCKS-Proxy von Orbot auf diesem Gerät (Standardport 9050). */
fun torSocksProxy(port: Int = 9050): Proxy = Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", port))
