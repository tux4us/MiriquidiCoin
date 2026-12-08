package io.github.tux4us.miriquidicoin.core.cloud

import okhttp3.Credentials
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.w3c.dom.Element
import java.io.IOException
import java.net.Proxy
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit
import javax.xml.parsers.DocumentBuilderFactory

/** Eintrag eines WebDAV-Verzeichnisses. [name] ist der letzte Pfadteil (dekodiert). */
data class DavEntry(val name: String, val isDirectory: Boolean, val etag: String?, val lastModifiedMs: Long?, val size: Long?)

class DavException(val code: Int, message: String) : IOException(message)

/**
 * Minimale WebDAV-Schnittstelle. Pfade sind relativ zum Sync-Ordner und mit "/" getrennt (ohne führenden Slash).
 * Austauschbar für Tests ([InMemoryWebDav]).
 */
interface WebDav {
    /** Inhalt eines Verzeichnisses (ohne das Verzeichnis selbst), null wenn es nicht existiert. */
    fun list(path: String): List<DavEntry>?
    /** Dateiinhalt, null wenn die Datei nicht existiert. */
    fun get(path: String): ByteArray?
    /** Schreibt die Datei (überschreibt) und liefert das neue ETag, falls der Server eins nennt. */
    fun put(path: String, data: ByteArray): String?
    /** Legt ein Verzeichnis an; existiert es schon, passiert nichts. */
    fun mkdir(path: String)
    fun delete(path: String)
}

/** Zugangsdaten für Nextcloud. [appPassword] ist ein App-Passwort (Einstellungen → Sicherheit), nie das Login-Passwort. */
data class NextcloudConfig(
    /** z. B. https://cloud.example.org (ohne /remote.php/...) */
    val serverUrl: String,
    /** Anmeldename */
    val loginName: String,
    val appPassword: String,
    /** Nextcloud-Benutzer-ID für den WebDAV-Pfad; kann vom Anmeldenamen abweichen (z. B. Login per E-Mail). */
    val userId: String = loginName,
    /** Ordner in der Nextcloud, z. B. "MiriquidiCoin". Für den Haushalt: ein mit der anderen Person geteilter Ordner. */
    val folder: String = "MiriquidiCoin",
) {
    init {
        // http nur für lokale Tests; Android blockiert Klartext-Verbindungen ohnehin
        require(serverUrl.startsWith("https://") || serverUrl.startsWith("http://127.0.0.1")) { "Server-Adresse muss mit https:// beginnen" }
    }
    val base: String get() = serverUrl.trimEnd('/')
}

/** WebDAV-Client für Nextcloud über OkHttp (unterstützt PROPFIND/MKCOL, Tor-Proxy). */
class NextcloudWebDav(private val config: NextcloudConfig, proxy: Proxy? = null) : WebDav {
    private val client: OkHttpClient = OkHttpClient.Builder()
        .apply { if (proxy != null) proxy(proxy) }
        .connectTimeout(if (proxy != null) 60 else 20, TimeUnit.SECONDS)
        .readTimeout(if (proxy != null) 120 else 60, TimeUnit.SECONDS)
        .writeTimeout(if (proxy != null) 120 else 60, TimeUnit.SECONDS)
        .followRedirects(false)
        .build()
    private val auth = Credentials.basic(config.loginName, config.appPassword, Charsets.UTF_8)

    private val root: String get() = "${config.base}/remote.php/dav/files/${enc(config.userId)}/" +
        config.folder.split('/').filter { it.isNotBlank() }.joinToString("/") { enc(it) }

    private fun url(path: String) = root + path.split('/').filter { it.isNotBlank() }.joinToString("") { "/" + enc(it) }

    private fun request(url: String) = Request.Builder().url(url)
        .header("Authorization", auth)
        .header("User-Agent", "MiriquidiCoin")

    override fun list(path: String): List<DavEntry>? {
        val req = request(url(path) + "/").header("Depth", "1")
            .method("PROPFIND", PROPFIND_BODY.toRequestBody(XML)).build()
        client.newCall(req).execute().use { r ->
            if (r.code == 404) return null
            check(r, "Ordner lesen")
            val entries = parseMultistatus(r.body.string())
            // Erster Eintrag ist das Verzeichnis selbst
            val selfPath = decode(URI(url(path) + "/").rawPath).trimEnd('/')
            return entries.filter { decode(it.first).trimEnd('/') != selfPath }.map { it.second }
        }
    }

    override fun get(path: String): ByteArray? {
        client.newCall(request(url(path)).get().build()).execute().use { r ->
            if (r.code == 404) return null
            check(r, "Datei laden")
            return r.body.bytes()
        }
    }

    override fun put(path: String, data: ByteArray): String? {
        val req = request(url(path)).put(data.toRequestBody(OCTET)).build()
        client.newCall(req).execute().use { r ->
            check(r, "Datei hochladen")
            return r.header("OC-ETag") ?: r.header("ETag")
        }
    }

    override fun mkdir(path: String) {
        // Alle Ebenen anlegen (MKCOL legt keine Zwischenordner an)
        val parts = (config.folder.split('/') + path.split('/')).filter { it.isNotBlank() }
        var cur = "${config.base}/remote.php/dav/files/${enc(config.userId)}"
        for (p in parts) {
            cur += "/" + enc(p)
            client.newCall(request(cur).method("MKCOL", null).build()).execute().use { r ->
                if (r.code != 201 && r.code != 405) check(r, "Ordner anlegen")
            }
        }
    }

    override fun delete(path: String) {
        client.newCall(request(url(path)).delete().build()).execute().use { r ->
            if (r.code != 404) check(r, "Datei löschen")
        }
    }

    /** Prüft die Zugangsdaten und ermittelt die Benutzer-ID für den WebDAV-Pfad. */
    fun resolveUserId(): String {
        val req = request("${config.base}/remote.php/dav/").header("Depth", "0")
            .method("PROPFIND", PRINCIPAL_BODY.toRequestBody(XML)).build()
        client.newCall(req).execute().use { r ->
            check(r, "Anmeldung")
            val href = Regex("<[a-zA-Z]*:?href>([^<]*principals/users/[^<]+)</[a-zA-Z]*:?href>").find(r.body.string())?.groupValues?.get(1)
                ?: throw DavException(r.code, "Antwort enthält keine Benutzer-ID. Ist das ein Nextcloud-Server?")
            return decode(href.trimEnd('/').substringAfterLast('/'))
        }
    }

    private fun check(r: okhttp3.Response, what: String) {
        if (r.isSuccessful) return
        val msg = when (r.code) {
            401 -> "Anmeldung abgelehnt. Benutzername oder App-Passwort prüfen."
            403 -> "Kein Zugriff auf den Ordner."
            in 300..399 -> "Server leitet um (${r.header("Location")}). Server-Adresse prüfen."
            507 -> "Speicherplatz in der Nextcloud voll."
            else -> "HTTP ${r.code}"
        }
        throw DavException(r.code, "$what: $msg")
    }

    companion object {
        private val XML = "application/xml; charset=utf-8".toMediaType()
        private val OCTET = "application/octet-stream".toMediaType()
        private const val PROPFIND_BODY = """<?xml version="1.0" encoding="utf-8"?><d:propfind xmlns:d="DAV:"><d:prop><d:resourcetype/><d:getetag/><d:getlastmodified/><d:getcontentlength/></d:prop></d:propfind>"""
        private const val PRINCIPAL_BODY = """<?xml version="1.0" encoding="utf-8"?><d:propfind xmlns:d="DAV:"><d:prop><d:current-user-principal/></d:prop></d:propfind>"""

        private fun decode(s: String): String = URLDecoder.decode(s.replace("+", "%2B"), "UTF-8")

        fun enc(s: String): String = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

        /** Parst eine WebDAV-Multistatus-Antwort zu (roher href-Pfad, Eintrag). Externe Entitäten sind abgeschaltet. */
        fun parseMultistatus(xml: String): List<Pair<String, DavEntry>> {
            val f = DocumentBuilderFactory.newInstance().apply {
                isNamespaceAware = true
                isExpandEntityReferences = false
                runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
                runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
                runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
            }
            val doc = f.newDocumentBuilder().parse(xml.byteInputStream())
            val responses = doc.getElementsByTagNameNS("DAV:", "response")
            return (0 until responses.length).map { i ->
                val resp = responses.item(i) as Element
                val href = resp.text("href") ?: ""
                val rawPath = runCatching { URI(href).rawPath }.getOrNull() ?: href
                val isDir = resp.getElementsByTagNameNS("DAV:", "collection").length > 0
                val name = decode(rawPath.trimEnd('/').substringAfterLast('/'))
                val modified = resp.text("getlastmodified")?.let { runCatching { ZonedDateTime.parse(it, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli() }.getOrNull() }
                rawPath to DavEntry(name, isDir, resp.text("getetag")?.trim('"'), modified, resp.text("getcontentlength")?.toLongOrNull())
            }
        }

        private fun Element.text(local: String): String? =
            getElementsByTagNameNS("DAV:", local).item(0)?.textContent?.trim()?.ifEmpty { null }
    }
}

/** WebDAV im Speicher für Tests und Simulation mehrerer Geräte. */
class InMemoryWebDav : WebDav {
    private val files = linkedMapOf<String, Pair<ByteArray, Int>>()
    private val dirs = mutableSetOf("")
    private var counter = 0

    private fun norm(p: String) = p.split('/').filter { it.isNotBlank() }.joinToString("/")

    @Synchronized override fun list(path: String): List<DavEntry>? {
        val p = norm(path)
        if (p !in dirs) return null
        val prefix = if (p.isEmpty()) "" else "$p/"
        val sub = dirs.filter { it.startsWith(prefix) && it != p && '/' !in it.removePrefix(prefix) }.map { DavEntry(it.substringAfterLast('/'), true, null, null, null) }
        val fs = files.filter { it.key.startsWith(prefix) && '/' !in it.key.removePrefix(prefix) }
            .map { DavEntry(it.key.substringAfterLast('/'), false, "e${it.value.second}", null, it.value.first.size.toLong()) }
        return sub + fs
    }

    @Synchronized override fun get(path: String) = files[norm(path)]?.first?.copyOf()

    @Synchronized override fun put(path: String, data: ByteArray): String {
        val p = norm(path)
        require(p.substringBeforeLast('/', "") in dirs) { "Ordner fehlt: $p" }
        files[p] = data.copyOf() to ++counter
        return "e$counter"
    }

    @Synchronized override fun mkdir(path: String) {
        val parts = norm(path).split('/').filter { it.isNotEmpty() }
        for (i in parts.indices) dirs += parts.take(i + 1).joinToString("/")
    }

    @Synchronized override fun delete(path: String) { files.remove(norm(path)) }

    @Synchronized fun fileNames(): Set<String> = files.keys.toSet()
    @Synchronized fun raw(path: String): ByteArray? = files[norm(path)]?.first
}
