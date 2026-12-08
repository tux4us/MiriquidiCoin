package io.github.tux4us.miriquidicoin.core.cloud

import io.github.tux4us.miriquidicoin.core.backup.BackupCrypto
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.bouncycastle.crypto.generators.Argon2BytesGenerator
import org.bouncycastle.crypto.params.Argon2Parameters
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.security.SecureRandom
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Verschlüsselte Profilbeschreibung in `vault.mqcv`. Nextcloud sieht davon nichts. */
@Serializable
data class VaultInfo(
    val syncId: String,
    /** Name der Person im Haushalt, z. B. "Anna". Bewusst nicht "Ich": "Ich" ist eine gerätelokale Einstellung. */
    val displayName: String,
    val createdAtMs: Long,
    val createdByDevice: String,
)

/**
 * Ende-zu-Ende-Verschlüsselung für die Nextcloud-Synchronisation. Nextcloud speichert nur Chiffrat.
 *
 * Schlüssel: Aus dem Sync-Passwort des Profils wird mit Argon2id (Salz im Tresor-Kopf) ein 256-Bit-Hauptschlüssel
 * abgeleitet. Daraus per HMAC-SHA256 ein eigener Dateischlüssel. Der Hauptschlüssel wird auf dem Gerät im
 * Keystore-geschützten Speicher abgelegt, damit der Hintergrund-Sync ohne Passworteingabe läuft.
 *
 * vault.mqcv:  "MQCV" | ver u8 | memKiB i32 | iter i32 | par u8 | salt 16 | nonce 12 | AES-256-GCM(VaultInfo-JSON), AAD = Kopf
 * state-*.mqcs: "MQCS" | ver u8 | nonce 12 | AES-256-GCM(gzip(StateFile-JSON)), AAD = Kopf + syncId + deviceId
 *
 * Die AAD bindet jede Statusdatei an Profil und Gerät: Der Server kann Dateien nicht unbemerkt zwischen Profilen
 * oder Geräten vertauschen. Er kann Dateien zurückhalten oder alte Versionen ausliefern; das führt höchstens dazu,
 * dass Änderungen später ankommen, nicht zu falschen Daten.
 */
object SyncCrypto {
    private val VAULT_MAGIC = "MQCV".toByteArray(Charsets.US_ASCII)
    private val STATE_MAGIC = "MQCS".toByteArray(Charsets.US_ASCII)
    private const val VERSION: Byte = 1
    private const val SALT_LEN = 16
    private const val NONCE_LEN = 12
    private const val VAULT_HEADER = 4 + 1 + 4 + 4 + 1 + SALT_LEN + NONCE_LEN
    private const val STATE_HEADER = 4 + 1 + NONCE_LEN
    private val random = SecureRandom()
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    class WrongPasswordException : Exception("Falsches Sync-Passwort")
    class CorruptedException(msg: String) : Exception(msg)

    /** Ergebnis von [createVault] bzw. [openVault]. [masterKey] nach Gebrauch nicht loggen; sicher ablegen. */
    class OpenedVault(val info: VaultInfo, val masterKey: ByteArray)

    fun createVault(info: VaultInfo, password: CharArray, params: BackupCrypto.KdfParams = BackupCrypto.KdfParams()): Pair<ByteArray, OpenedVault> {
        val salt = ByteArray(SALT_LEN).also(random::nextBytes)
        val nonce = ByteArray(NONCE_LEN).also(random::nextBytes)
        val header = ByteBuffer.allocate(VAULT_HEADER).put(VAULT_MAGIC).put(VERSION)
            .putInt(params.memoryKiB).putInt(params.iterations).put(params.parallelism.toByte())
            .put(salt).put(nonce).array()
        val master = argon2(password, salt, params)
        val ct = gcm(Cipher.ENCRYPT_MODE, vaultKey(master), nonce, header, json.encodeToString(VaultInfo.serializer(), info).toByteArray())
        return (header + ct) to OpenedVault(info, master)
    }

    fun openVault(data: ByteArray, password: CharArray): OpenedVault {
        if (data.size < VAULT_HEADER + 16) throw CorruptedException("Tresor-Datei zu kurz")
        val buf = ByteBuffer.wrap(data)
        val magic = ByteArray(4).also { buf.get(it) }
        if (!magic.contentEquals(VAULT_MAGIC)) throw CorruptedException("Keine MiriquidiCoin-Sync-Datei")
        val ver = buf.get()
        if (ver != VERSION) throw CorruptedException("Sync-Formatversion $ver wird nicht unterstützt. Bitte App aktualisieren.")
        val params = BackupCrypto.KdfParams(buf.int, buf.int, buf.get().toInt())
        if (params.memoryKiB !in 8..(1024 * 1024) || params.iterations !in 1..20 || params.parallelism !in 1..16) throw CorruptedException("Ungültige KDF-Parameter")
        val salt = ByteArray(SALT_LEN).also { buf.get(it) }
        val nonce = ByteArray(NONCE_LEN).also { buf.get(it) }
        val master = argon2(password, salt, params)
        val plain = try {
            gcm(Cipher.DECRYPT_MODE, vaultKey(master), nonce, data.copyOfRange(0, VAULT_HEADER), data.copyOfRange(VAULT_HEADER, data.size))
        } catch (e: AEADBadTagException) {
            master.fill(0); throw WrongPasswordException()
        }
        return OpenedVault(json.decodeFromString(VaultInfo.serializer(), plain.decodeToString()), master)
    }

    fun encryptState(state: StateFile, masterKey: ByteArray): ByteArray {
        val nonce = ByteArray(NONCE_LEN).also(random::nextBytes)
        val header = ByteBuffer.allocate(STATE_HEADER).put(STATE_MAGIC).put(VERSION).put(nonce).array()
        val plain = gzip(json.encodeToString(StateFile.serializer(), state).toByteArray())
        return header + gcm(Cipher.ENCRYPT_MODE, fileKey(masterKey), nonce, stateAad(header, state.syncId, state.deviceId), plain)
    }

    /** Entschlüsselt eine Statusdatei und prüft, dass sie zu [syncId] und [deviceId] (aus dem Dateinamen) gehört. */
    fun decryptState(data: ByteArray, masterKey: ByteArray, syncId: String, deviceId: String): StateFile {
        if (data.size < STATE_HEADER + 16) throw CorruptedException("Statusdatei zu kurz")
        if (!data.copyOfRange(0, 4).contentEquals(STATE_MAGIC)) throw CorruptedException("Keine Statusdatei")
        if (data[4] != VERSION) throw CorruptedException("Statusformat ${data[4]} wird nicht unterstützt. Bitte App aktualisieren.")
        val header = data.copyOfRange(0, STATE_HEADER)
        val nonce = data.copyOfRange(5, STATE_HEADER)
        val plain = try {
            gcm(Cipher.DECRYPT_MODE, fileKey(masterKey), nonce, stateAad(header, syncId, deviceId), data.copyOfRange(STATE_HEADER, data.size))
        } catch (e: AEADBadTagException) {
            throw CorruptedException("Statusdatei von Gerät ${deviceId.take(8)} ist beschädigt, gehört nicht zu diesem Profil oder das Sync-Passwort wurde geändert")
        }
        val state = json.decodeFromString(StateFile.serializer(), gunzip(plain).decodeToString())
        if (state.syncId != syncId || state.deviceId != deviceId) throw CorruptedException("Statusdatei passt nicht zu Profil/Gerät")
        return state
    }

    private fun stateAad(header: ByteArray, syncId: String, deviceId: String) =
        header + "|$syncId|$deviceId".toByteArray()

    private fun vaultKey(master: ByteArray) = hmac(master, "miriquidicoin-sync-vault-v1")
    private fun fileKey(master: ByteArray) = hmac(master, "miriquidicoin-sync-file-v1")

    private fun hmac(key: ByteArray, label: String): ByteArray =
        Mac.getInstance("HmacSHA256").run { init(SecretKeySpec(key, "HmacSHA256")); doFinal(label.toByteArray()) }

    private fun gcm(mode: Int, key: ByteArray, nonce: ByteArray, aad: ByteArray, input: ByteArray): ByteArray {
        try {
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
            c.updateAAD(aad)
            return c.doFinal(input)
        } finally {
            key.fill(0)
        }
    }

    private fun argon2(password: CharArray, salt: ByteArray, p: BackupCrypto.KdfParams): ByteArray {
        val gen = Argon2BytesGenerator()
        gen.init(
            Argon2Parameters.Builder(Argon2Parameters.ARGON2_id).withVersion(Argon2Parameters.ARGON2_VERSION_13)
                .withSalt(salt).withMemoryAsKB(p.memoryKiB).withIterations(p.iterations).withParallelism(p.parallelism).build(),
        )
        return ByteArray(32).also { gen.generateBytes(password, it) }
    }

    private fun gzip(b: ByteArray) = ByteArrayOutputStream().also { GZIPOutputStream(it).use { z -> z.write(b) } }.toByteArray()

    /** Begrenzt auf 200 MB entpackt, gegen Zip-Bomben. */
    private fun gunzip(b: ByteArray): ByteArray = GZIPInputStream(ByteArrayInputStream(b)).use { z ->
        val out = ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val n = z.read(buf); if (n < 0) break
            total += n; if (total > 200L * 1024 * 1024) throw CorruptedException("Statusdatei zu groß")
            out.write(buf, 0, n)
        }
        out.toByteArray()
    }
}
