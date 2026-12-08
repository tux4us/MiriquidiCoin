package io.github.tux4us.miriquidicoin.data.profile

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.util.UUID

/**
 * Ein Profil = eine Person. [id] ist nur auf diesem Gerät gültig (Dateiname der DB, Keystore-Schlüssel).
 * [syncId] ist die global eindeutige ID für die Nextcloud-Synchronisation; dasselbe Profil hat auf allen Geräten
 * dieselbe syncId, aber eine eigene lokale id und einen eigenen, frei wählbaren Namen.
 */
@Serializable
data class Profile(
    val id: String,
    val name: String,
    val withSampleData: Boolean = false,
    /** null = nicht mit der Nextcloud verbunden. */
    val syncId: String? = null,
)

/**
 * Profile für mehrere Personen eines Haushalts. Jedes Profil hat eine eigene verschlüsselte DB-Datei
 * und einen eigenen Schlüssel; ein Backup enthält genau ein Profil.
 * Die Profilliste selbst (nur Namen) liegt in SharedPreferences.
 *
 * "Ich" ist keine Eigenschaft eines Profils, sondern eine gerätelokale Einstellung ([meId]) und wird nie
 * synchronisiert: Auf Gerät 1 ist Anna "Ich", auf Gerät 2 ist Ben "Ich" – ohne Konflikt.
 */
class ProfileStore(context: Context) {
    private val prefs = context.getSharedPreferences("mq_profiles", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }

    @Synchronized
    fun all(): List<Profile> {
        val stored = prefs.getString(KEY_LIST, null)
        if (stored != null) return json.decodeFromString(ListSerializer(Profile.serializer()), stored)
        // Erster Start: ein Profil mit Beispieldaten, damit die Oberfläche sofort etwas zeigt
        val first = Profile(id = "default", name = "Ich", withSampleData = true)
        save(listOf(first)); setCurrent(first.id); setMe(first.id)
        return listOf(first)
    }

    fun byId(id: String): Profile? = all().firstOrNull { it.id == id }

    fun current(): Profile {
        val list = all()
        return list.firstOrNull { it.id == prefs.getString(KEY_CURRENT, null) } ?: list.first()
    }

    fun setCurrent(id: String) = prefs.edit().putString(KEY_CURRENT, id).apply()

    /**
     * Lokale ID des Profils, das auf diesem Gerät "Ich" ist. Bestehende Installationen: Ein Profil namens "Ich"
     * wird beim ersten Aufruf automatisch markiert.
     */
    fun meId(): String? {
        if (!prefs.contains(KEY_ME)) {
            all().firstOrNull { it.name.equals("Ich", ignoreCase = true) }?.let { setMe(it.id); return it.id }
        }
        return prefs.getString(KEY_ME, null)?.takeIf { id -> all().any { it.id == id } }
    }

    fun setMe(id: String?) = prefs.edit().putString(KEY_ME, id ?: "").apply()

    @Synchronized
    fun add(name: String, syncId: String? = null): Profile {
        val p = Profile(UUID.randomUUID().toString().take(8), name.trim().ifBlank { "Profil" }, syncId = syncId)
        save(all() + p)
        return p
    }

    @Synchronized
    fun rename(id: String, name: String) = update(id) { it.copy(name = name.trim().ifBlank { it.name }) }

    @Synchronized
    fun setSyncId(id: String, syncId: String?) {
        require(syncId == null || all().none { it.syncId == syncId && it.id != id }) { "Dieses Nextcloud-Profil ist hier schon verbunden" }
        update(id) { it.copy(syncId = syncId) }
    }

    /** Entfernt das Profil aus der Liste (DB-Datei und Schlüssel löscht der Aufrufer). Das letzte Profil bleibt. */
    @Synchronized
    fun remove(id: String) {
        val rest = all().filter { it.id != id }
        check(rest.isNotEmpty()) { "Das letzte Profil kann nicht gelöscht werden. Lege zuerst ein neues Profil an." }
        save(rest)
        if (prefs.getString(KEY_CURRENT, null) == id) setCurrent((rest.firstOrNull { it.id == meId() } ?: rest.first()).id)
        if (prefs.getString(KEY_ME, null) == id) setMe(null)
    }

    private fun update(id: String, change: (Profile) -> Profile) = save(all().map { if (it.id == id) change(it) else it })

    private fun save(list: List<Profile>) =
        prefs.edit().putString(KEY_LIST, json.encodeToString(ListSerializer(Profile.serializer()), list)).apply()

    private companion object {
        const val KEY_LIST = "profiles"
        const val KEY_CURRENT = "current"
        const val KEY_ME = "me"
    }
}
