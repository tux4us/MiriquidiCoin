package io.github.tux4us.miriquidicoin.core

import com.sun.net.httpserver.HttpServer
import io.github.tux4us.miriquidicoin.core.backup.BackupCrypto
import io.github.tux4us.miriquidicoin.core.cloud.CloudSync
import io.github.tux4us.miriquidicoin.core.cloud.InMemorySyncStore
import io.github.tux4us.miriquidicoin.core.cloud.InMemoryWebDav
import io.github.tux4us.miriquidicoin.core.cloud.NextcloudConfig
import io.github.tux4us.miriquidicoin.core.cloud.NextcloudWebDav
import io.github.tux4us.miriquidicoin.core.cloud.RowRef
import io.github.tux4us.miriquidicoin.core.cloud.SyncCheckpoint
import kotlinx.serialization.json.JsonPrimitive
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import java.net.InetSocketAddress
import java.net.URLDecoder
import java.util.Base64
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Prüft den echten HTTP-Weg (OkHttp, PROPFIND, MKCOL, Basic-Auth) gegen einen kleinen WebDAV-Nachbau im Stil von Nextcloud. */
class WebDavHttpTest {
    private val backing = InMemoryWebDav()
    private val prefix = "/remote.php/dav/files/anna%40example.org/"
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/") { ex ->
            val auth = ex.requestHeaders.getFirst("Authorization")
            if (auth != "Basic " + Base64.getEncoder().encodeToString("anna@example.org:app-pw".toByteArray())) {
                ex.sendResponseHeaders(401, -1); ex.close(); return@createContext
            }
            val raw = ex.requestURI.rawPath
            if (ex.requestMethod == "PROPFIND" && raw == "/remote.php/dav/") {
                val body = """<?xml version="1.0"?><d:multistatus xmlns:d="DAV:"><d:response><d:href>/remote.php/dav/</d:href><d:propstat><d:prop><d:current-user-principal><d:href>/remote.php/dav/principals/users/anna%40example.org/</d:href></d:current-user-principal></d:prop></d:propstat></d:response></d:multistatus>""".toByteArray()
                ex.sendResponseHeaders(207, body.size.toLong()); ex.responseBody.use { it.write(body) }; return@createContext
            }
            val path = URLDecoder.decode(raw.removePrefix(prefix), "UTF-8").trimEnd('/')
            when (ex.requestMethod) {
                "PROPFIND" -> {
                    val list = backing.list(path)
                    if (list == null) { ex.sendResponseHeaders(404, -1); ex.close(); return@createContext }
                    val self = "$prefix${path.split('/').filter { it.isNotEmpty() }.joinToString("/") { it.replace(" ", "%20") }}/".replace("//", "/")
                    val xml = buildString {
                        append("""<?xml version="1.0"?><d:multistatus xmlns:d="DAV:">""")
                        append("<d:response><d:href>$self</d:href><d:propstat><d:prop><d:resourcetype><d:collection/></d:resourcetype></d:prop></d:propstat></d:response>")
                        for (e in list) {
                            append("<d:response><d:href>$self${e.name}${if (e.isDirectory) "/" else ""}</d:href><d:propstat><d:prop>")
                            append(if (e.isDirectory) "<d:resourcetype><d:collection/></d:resourcetype>" else "<d:resourcetype/><d:getetag>\"${e.etag}\"</d:getetag>")
                            append("</d:prop></d:propstat></d:response>")
                        }
                        append("</d:multistatus>")
                    }.toByteArray()
                    ex.sendResponseHeaders(207, xml.size.toLong()); ex.responseBody.use { it.write(xml) }
                }
                "MKCOL" -> { val existed = backing.list(path) != null; backing.mkdir(path); ex.sendResponseHeaders(if (existed) 405 else 201, -1); ex.close() }
                "PUT" -> { val etag = backing.put(path, ex.requestBody.readBytes()); ex.responseHeaders.add("ETag", "\"$etag\""); ex.sendResponseHeaders(201, -1); ex.close() }
                "GET" -> {
                    val b = backing.get(path)
                    if (b == null) { ex.sendResponseHeaders(404, -1); ex.close() } else { ex.sendResponseHeaders(200, b.size.toLong()); ex.responseBody.use { it.write(b) } }
                }
                "DELETE" -> { backing.delete(path); ex.sendResponseHeaders(204, -1); ex.close() }
                else -> { ex.sendResponseHeaders(405, -1); ex.close() }
            }
        }
        start()
    }

    @AfterEach fun stop() = server.stop(0)

    @Test
    fun `Anmeldung, Ordner anlegen und Sync ueber HTTP`() {
        val cfg = NextcloudConfig("http://127.0.0.1:${server.address.port}", "anna@example.org", "app-pw", folder = "Haushalt/Miriquidi Coin")
        val probe = NextcloudWebDav(cfg)
        assertEquals("anna@example.org", probe.resolveUserId())
        val dav = NextcloudWebDav(cfg.copy(userId = "anna@example.org"))
        dav.mkdir("")
        dav.mkdir("") // zweimal: 405 wird ignoriert

        val fast = BackupCrypto.KdfParams(1024, 1, 1)
        val sync = CloudSync(dav, UUID.randomUUID().toString(), 2, "0.2.0", kdf = fast)
        val vault = sync.createProfile("Anna", "pw-pw-pw-pw-pw".toCharArray())
        val store = InMemorySyncStore().apply { rows[RowRef("tx_event", "a")] = JsonPrimitive("x") }
        val r1 = sync.sync(vault.info.syncId, vault.masterKey, store, SyncCheckpoint())
        assertTrue(r1.uploaded)
        assertEquals(listOf(vault.info.syncId), sync.findProfiles().map { it.syncId })

        // Zweites Gerät über denselben Server
        val sync2 = CloudSync(dav, UUID.randomUUID().toString(), 2, "0.2.0", kdf = fast)
        val v2 = sync2.unlock(vault.info.syncId, "pw-pw-pw-pw-pw".toCharArray())
        val store2 = InMemorySyncStore()
        val r2 = sync2.sync(vault.info.syncId, v2.masterKey, store2, SyncCheckpoint())
        assertEquals(1, r2.received)
        assertEquals(store.rows, store2.rows)
        assertTrue(backing.fileNames().all { it.startsWith("Haushalt/Miriquidi Coin/") })
    }
}
