package io.github.tux4us.miriquidicoin.data.profile

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.util.UUID

@Serializable
data class Profile(val id: String, val name: String, val withSampleData: Boolean = false)

/**
 * Profile für mehrere Personen eines Haushalts. Jedes Profil hat eine eigene verschlüsselte DB-Datei
 * und einen eigenen Schlüssel; ein Backup enthält genau ein Profil.
 * Die Profilliste selbst (nur Namen) liegt in SharedPreferences.
 */
class ProfileStore(context: Context) {
    private val prefs = context.getSharedPreferences("mq_profiles", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }

    fun all(): List<Profile> {
        val stored = prefs.getString(KEY_LIST, null)
        if (stored != null) return json.decodeFromString(ListSerializer(Profile.serializer()), stored)
        // Erster Start: ein Profil mit Beispieldaten, damit die Oberfläche sofort etwas zeigt
        val first = Profile(id = "default", name = "Ich", withSampleData = true)
        save(listOf(first)); setCurrent(first.id)
        return listOf(first)
    }

    fun current(): Profile {
        val list = all()
        return list.firstOrNull { it.id == prefs.getString(KEY_CURRENT, null) } ?: list.first()
    }

    fun setCurrent(id: String) = prefs.edit().putString(KEY_CURRENT, id).apply()

    fun add(name: String): Profile {
        val p = Profile(UUID.randomUUID().toString().take(8), name.trim().ifBlank { "Profil" })
        save(all() + p)
        return p
    }

    private fun save(list: List<Profile>) =
        prefs.edit().putString(KEY_LIST, json.encodeToString(ListSerializer(Profile.serializer()), list)).apply()

    private companion object {
        const val KEY_LIST = "profiles"
        const val KEY_CURRENT = "current"
    }
}
