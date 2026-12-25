package io.github.tux4us.miriquidicoin.desktop

import org.freedesktop.dbus.DBusPath
import org.freedesktop.dbus.Struct
import org.freedesktop.dbus.Tuple
import org.freedesktop.dbus.annotations.DBusInterfaceName
import org.freedesktop.dbus.annotations.Position
import org.freedesktop.dbus.connections.impl.DBusConnection
import org.freedesktop.dbus.connections.impl.DBusConnectionBuilder
import org.freedesktop.dbus.interfaces.DBusInterface
import org.freedesktop.dbus.interfaces.DBusSigHandler
import org.freedesktop.dbus.messages.DBusSignal
import org.freedesktop.dbus.types.Variant
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/** Ablage für genau ein Geheimnis (den Hauptschlüssel) in der Passwortverwaltung des Desktops. */
interface WalletBackend {
    /** @return null, wenn die Brieftasche offen ist, aber keinen Eintrag hat. Wirft, wenn sie nicht erreichbar oder gesperrt ist. */
    fun load(): String?
    fun store(secret: String)
}

/**
 * KWallet über die genormte Secret-Service-Schnittstelle (org.freedesktop.secrets). Kubuntu 24.04 (KWallet 5) und
 * 26.04 (Plasma 6) bieten sie an, ebenso GNOME Keyring und KeePassXC. Ist die Brieftasche zu, fragt KDE selbst nach dem Passwort.
 */
class SecretServiceWallet(private val account: String = "master-key") : WalletBackend {
    private val attributes = mapOf("application" to "io.github.tux4us.miriquidicoin", "key" to account)

    override fun load(): String? = session { c ->
        val found = c.service.SearchItems(attributes)
        val item = found.unlocked.firstOrNull() ?: found.locked.firstOrNull()?.also { c.unlock(it) } ?: run {
            // Manche Dienste finden Einträge erst in einer offenen Sammlung
            c.unlock(c.defaultCollection())
            c.service.SearchItems(attributes).unlocked.firstOrNull()
        } ?: return@session null
        c.bus.getRemoteObject(BUS, item.path, SecretItem::class.java).GetSecret(c.sessionPath).value.toByteArray().decodeToString()
    }

    override fun store(secret: String) = session { c ->
        val collection = c.defaultCollection()
        c.unlock(collection)
        val props = mapOf<String, Variant<*>>(
            "org.freedesktop.Secret.Item.Label" to Variant("MiriquidiCoin Hauptschlüssel"),
            "org.freedesktop.Secret.Item.Attributes" to Variant(attributes, "a{ss}"),
        )
        val r = c.bus.getRemoteObject(BUS, collection.path, SecretCollection::class.java)
            .CreateItem(props, SecretValue(c.sessionPath, emptyList(), secret.toByteArray().toList(), "text/plain"), true)
        c.complete(r.prompt)
        Unit
    }

    private class Connected(val bus: DBusConnection, val service: SecretService, val sessionPath: DBusPath) {
        fun defaultCollection(): DBusPath {
            val p = service.ReadAlias("default")
            if (p.path != "/") return p
            val r = service.CreateCollection(mapOf("org.freedesktop.Secret.Collection.Label" to Variant("kdewallet")), "default")
            if (r.collection.path != "/") return r.collection
            complete(r.prompt)
            return service.ReadAlias("default").also { check(it.path != "/") { "Keine Brieftasche eingerichtet" } }
        }

        fun unlock(path: DBusPath) {
            complete(service.Unlock(listOf(path)).prompt)
        }

        /** Wartet auf den Dialog der Brieftasche, falls einer nötig ist. */
        fun complete(prompt: DBusPath) {
            if (prompt.path == "/") return
            val done = CompletableFuture<Boolean>()
            val handler = DBusSigHandler<SecretPrompt.Completed> { if (it.path == prompt.path) done.complete(it.dismissed) }
            bus.addSigHandler(SecretPrompt.Completed::class.java, handler).use {
                bus.getRemoteObject(BUS, prompt.path, SecretPrompt::class.java).Prompt("")
                check(!done.get(PROMPT_SECONDS, TimeUnit.SECONDS)) { "Öffnen der Brieftasche abgebrochen" }
            }
        }
    }

    private fun <T> session(block: (Connected) -> T): T =
        DBusConnectionBuilder.forSessionBus().withShared(false).build().use { bus ->
            val service = bus.getRemoteObject(BUS, "/org/freedesktop/secrets", SecretService::class.java)
            // "plain": Der Wert läuft nur über den D-Bus des angemeldeten Benutzers und verlässt den Rechner nicht
            val open = service.OpenSession("plain", Variant(""))
            block(Connected(bus, service, open.session))
        }

    private companion object {
        const val BUS = "org.freedesktop.secrets"
        const val PROMPT_SECONDS = 120L
    }
}

// ---- Schnittstellen laut https://specifications.freedesktop.org/secret-service/ ----
// Namen und Reihenfolge der Felder sind durch die Spezifikation vorgegeben.

class OpenSessionResult(@field:Position(0) val output: Variant<*>, @field:Position(1) val session: DBusPath) : Tuple()
class SearchResult(@field:Position(0) val unlocked: List<DBusPath>, @field:Position(1) val locked: List<DBusPath>) : Tuple()
class UnlockResult(@field:Position(0) val unlocked: List<DBusPath>, @field:Position(1) val prompt: DBusPath) : Tuple()
class CreateCollectionResult(@field:Position(0) val collection: DBusPath, @field:Position(1) val prompt: DBusPath) : Tuple()
class CreateItemResult(@field:Position(0) val item: DBusPath, @field:Position(1) val prompt: DBusPath) : Tuple()

class SecretValue(
    @field:Position(0) val session: DBusPath,
    @field:Position(1) val parameters: List<Byte>,
    @field:Position(2) val value: List<Byte>,
    @field:Position(3) val contentType: String,
) : Struct()

@DBusInterfaceName("org.freedesktop.Secret.Service")
interface SecretService : DBusInterface {
    fun OpenSession(algorithm: String, input: Variant<*>): OpenSessionResult
    fun SearchItems(attributes: Map<String, String>): SearchResult
    fun Unlock(objects: List<DBusPath>): UnlockResult
    fun ReadAlias(name: String): DBusPath
    fun CreateCollection(properties: Map<String, @JvmSuppressWildcards Variant<*>>, alias: String): CreateCollectionResult
}

@DBusInterfaceName("org.freedesktop.Secret.Collection")
interface SecretCollection : DBusInterface {
    fun CreateItem(properties: Map<String, @JvmSuppressWildcards Variant<*>>, secret: SecretValue, replace: Boolean): CreateItemResult
}

@DBusInterfaceName("org.freedesktop.Secret.Item")
interface SecretItem : DBusInterface {
    fun GetSecret(session: DBusPath): SecretValue
}

@DBusInterfaceName("org.freedesktop.Secret.Prompt")
interface SecretPrompt : DBusInterface {
    fun Prompt(windowId: String)
    class Completed(path: String, val dismissed: Boolean, val result: Variant<*>) : DBusSignal(path, dismissed, result)
}
