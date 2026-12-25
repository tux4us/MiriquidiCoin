package io.github.tux4us.miriquidicoin.desktop

import io.github.tux4us.miriquidicoin.core.backup.BackupCrypto
import io.github.tux4us.miriquidicoin.platform.SecretStore
import io.github.tux4us.miriquidicoin.platform.UiLock
import java.io.File
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Gegenstück zum Android Keystore. Ein zufälliger 256-Bit-Hauptschlüssel verschlüsselt alle Geheimnisse
 * (Datenbankschlüssel, Nextcloud-App-Passwort, Sync- und Coinbase-Schlüssel) in secrets.properties.
 *
 * Der Hauptschlüssel selbst liegt
 *  - in KWallet (Normalfall), oder
 *  - per App-Passwort verschlüsselt (Argon2id + AES-GCM) in vault.properties, wenn es keine Brieftasche gibt.
 *
 * Wichtig: Gibt es schon einen Tresor, wird nie ein neuer Hauptschlüssel erzeugt. Ist KWallet gerade nicht erreichbar,
 * meldet [open] das, statt die vorhandenen Daten unlesbar zu machen.
 */
class KeyVault(dir: File, private val wallet: WalletBackend) : SecretStore, UiLock {
    private val vault = PropertiesStore(File(privateDir(dir), "vault.properties"))
    private val secretsFile = File(dir, "secrets.properties")
    private val secrets = PropertiesStore(secretsFile)
    private var master: ByteArray? = null

    sealed interface State {
        data object Ready : State
        /** App-Passwort eingeben. */
        data object NeedsPassword : State
        /** Erster Start ohne Brieftasche: App-Passwort festlegen. */
        data class NeedsNewPassword(val reason: String) : State
        /** Der Schlüssel liegt in KWallet, ist aber gerade nicht zu bekommen. */
        data class WalletUnavailable(val reason: String) : State
    }

    override val mandatory get() = vault.getString(MODE, null) == MODE_PASSWORD
    override val needsPassword = true
    override fun unavailableReason(): String? = null
    val isOpen get() = master != null

    /** Blockierend: KWallet kann nach dem Brieftaschen-Passwort fragen. */
    fun open(): State = when (vault.getString(MODE, null)) {
        MODE_PASSWORD -> if (isOpen) State.Ready else State.NeedsPassword
        MODE_WALLET -> try {
            val key = wallet.load()?.let(::unb64)
            when {
                key == null -> State.WalletUnavailable("In der Brieftasche fehlt der Eintrag „MiriquidiCoin Hauptschlüssel“.")
                !matches(key) -> State.WalletUnavailable("Der Schlüssel in der Brieftasche passt nicht zu den Daten auf diesem Rechner.")
                else -> { master = key; State.Ready }
            }
        } catch (e: Exception) { State.WalletUnavailable(describe(e)) }
        else -> create()
    }

    private fun create(): State {
        if (secretsFile.exists()) return State.WalletUnavailable("vault.properties fehlt, aber es gibt schon verschlüsselte Daten in ${secretsFile.parent}.")
        val key = ByteArray(32).also { SecureRandom().nextBytes(it) }
        return try {
            wallet.store(b64(key))
            check(wallet.load() == b64(key)) { "Brieftasche hat den Schlüssel nicht gespeichert" }
            save(MODE_WALLET, key, null)
            State.Ready
        } catch (e: Exception) { State.NeedsNewPassword(describe(e)) }
    }

    /** Erster Start ohne Brieftasche. */
    fun createWithPassword(password: CharArray) {
        check(vault.getString(MODE, null) == null)
        val key = ByteArray(32).also { SecureRandom().nextBytes(it) }
        save(MODE_PASSWORD, key, BackupCrypto.encrypt(key, password))
    }

    /** Im Passwort-Modus öffnet das den Tresor, sonst prüft es nur die Sperre der Oberfläche. */
    fun unlock(password: CharArray): Boolean {
        val stored = vault.getString(WRAPPED, null) ?: return !mandatory
        val plain = runCatching { BackupCrypto.decrypt(unb64(stored), password) }.getOrNull() ?: return false
        if (mandatory) { check(matches(plain)); master = plain }
        return true
    }

    override fun setPassword(password: CharArray?) {
        if (mandatory) {
            requireNotNull(password) { "Das App-Passwort schützt den Datenbankschlüssel und kann nicht entfernt werden" }
            vault.edit().putString(WRAPPED, b64(BackupCrypto.encrypt(key(), password))).apply()
        } else {
            // Mit KWallet sperrt das Passwort nur die Oberfläche; verschlüsselt wird ein Zufallswert als Prüfmarke
            val marker = ByteArray(16).also { SecureRandom().nextBytes(it) }
            vault.edit().putString(WRAPPED, password?.let { b64(BackupCrypto.encrypt(marker, it)) }).apply()
        }
    }

    private fun save(mode: String, key: ByteArray, wrapped: ByteArray?) {
        vault.edit().putString(MODE, mode).putString(CHECK, seal(key, CHECK_TEXT.toByteArray(), CHECK)).putString(WRAPPED, wrapped?.let(::b64)).apply()
        master = key
    }

    private fun matches(key: ByteArray) =
        key.size == 32 && runCatching { unseal(key, vault.getString(CHECK, null)!!, CHECK).decodeToString() == CHECK_TEXT }.getOrDefault(false)

    private fun key() = master ?: error("Tresor ist nicht geöffnet")

    // ---- SecretStore ----

    @Synchronized
    override fun databasePassphrase(profileId: String): ByteArray {
        getSecret("db_$profileId")?.let { return unb64(it) }
        return ByteArray(32).also { SecureRandom().nextBytes(it); putSecret("db_$profileId", b64(it)) }
    }

    override fun deletePassphrase(profileId: String) = putSecret("db_$profileId", null)
    override fun putSecret(name: String, value: String?) =
        secrets.edit().putString(name, value?.let { seal(key(), it.toByteArray(), name) }).apply()
    override fun getSecret(name: String): String? = secrets.getString(name, null)?.let { unseal(key(), it, name).decodeToString() }

    private companion object {
        const val MODE = "mode"
        const val MODE_WALLET = "wallet"
        const val MODE_PASSWORD = "password"
        const val WRAPPED = "wrapped"
        const val CHECK = "check"
        const val CHECK_TEXT = "miriquidicoin-vault-v1"

        fun b64(b: ByteArray): String = Base64.getEncoder().encodeToString(b)
        fun unb64(s: String): ByteArray = Base64.getDecoder().decode(s)

        /** AES-256-GCM; der Name ist als Zusatzdaten gebunden, damit Einträge nicht vertauscht werden können. */
        fun seal(key: ByteArray, plain: ByteArray, name: String): String {
            val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
            return b64(iv + gcm(Cipher.ENCRYPT_MODE, key, iv, name).doFinal(plain))
        }

        fun unseal(key: ByteArray, sealed: String, name: String): ByteArray {
            val data = unb64(sealed)
            return gcm(Cipher.DECRYPT_MODE, key, data.copyOf(12), name).doFinal(data, 12, data.size - 12)
        }

        fun gcm(mode: Int, key: ByteArray, iv: ByteArray, name: String): Cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv)); updateAAD(name.toByteArray())
        }

        fun describe(e: Exception): String = e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
    }
}
