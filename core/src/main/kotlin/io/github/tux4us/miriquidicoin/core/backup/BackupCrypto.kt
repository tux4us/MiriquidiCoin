package io.github.tux4us.miriquidicoin.core.backup

import org.bouncycastle.crypto.generators.Argon2BytesGenerator
import org.bouncycastle.crypto.params.Argon2Parameters
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Passwortverschlüsselte Backup-Datei (.mqcbak).
 *
 * Aufbau (Header ist Klartext und wird als AAD mit authentifiziert):
 *  magic "MQCB" | version u8 | kdf u8 (1 = Argon2id) | memoryKiB i32 | iterations i32 | parallelism u8 |
 *  salt (16 B) | nonce (12 B) | AES-256-GCM-Ciphertext inkl. 128-Bit-Tag
 *
 * Das Passwort ist bewusst unabhängig vom Geräteschlüssel, damit das Backup auf einem neuen Telefon funktioniert.
 */
object BackupCrypto {
    private val MAGIC = "MQCB".toByteArray(Charsets.US_ASCII)
    private const val VERSION: Byte = 1
    private const val KDF_ARGON2ID: Byte = 1
    private const val SALT_LEN = 16
    private const val NONCE_LEN = 12
    private const val HEADER_LEN = 4 + 1 + 1 + 4 + 4 + 1 + SALT_LEN + NONCE_LEN

    data class KdfParams(val memoryKiB: Int = 64 * 1024, val iterations: Int = 3, val parallelism: Int = 1)

    class WrongPasswordOrCorruptedException : Exception("Falsches Passwort oder beschädigte Backup-Datei")
    class InvalidFormatException(msg: String) : Exception(msg)

    private val random = SecureRandom()

    fun encrypt(plain: ByteArray, password: CharArray, params: KdfParams = KdfParams()): ByteArray {
        val salt = ByteArray(SALT_LEN).also(random::nextBytes)
        val nonce = ByteArray(NONCE_LEN).also(random::nextBytes)
        val header = ByteBuffer.allocate(HEADER_LEN)
            .put(MAGIC).put(VERSION).put(KDF_ARGON2ID)
            .putInt(params.memoryKiB).putInt(params.iterations).put(params.parallelism.toByte())
            .put(salt).put(nonce).array()
        val key = deriveKey(password, salt, params)
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
            cipher.updateAAD(header)
            return ByteArrayOutputStream().apply { write(header); write(cipher.doFinal(plain)) }.toByteArray()
        } finally {
            key.fill(0)
        }
    }

    fun decrypt(data: ByteArray, password: CharArray): ByteArray {
        if (data.size < HEADER_LEN + 16) throw InvalidFormatException("Datei zu kurz")
        val buf = ByteBuffer.wrap(data)
        val magic = ByteArray(4).also { buf.get(it) }
        if (!magic.contentEquals(MAGIC)) throw InvalidFormatException("Keine MiriquidiCoin-Backup-Datei")
        val version = buf.get()
        if (version != VERSION) throw InvalidFormatException("Backup-Formatversion $version wird nicht unterstützt")
        if (buf.get() != KDF_ARGON2ID) throw InvalidFormatException("Unbekannte Schlüsselableitung")
        val params = KdfParams(buf.int, buf.int, buf.get().toInt())
        require(params.memoryKiB in 8..(1024 * 1024) && params.iterations in 1..20 && params.parallelism in 1..16) { "Ungültige KDF-Parameter" }
        val salt = ByteArray(SALT_LEN).also { buf.get(it) }
        val nonce = ByteArray(NONCE_LEN).also { buf.get(it) }
        val key = deriveKey(password, salt, params)
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
            cipher.updateAAD(data, 0, HEADER_LEN)
            return cipher.doFinal(data, HEADER_LEN, data.size - HEADER_LEN)
        } catch (e: AEADBadTagException) {
            throw WrongPasswordOrCorruptedException()
        } finally {
            key.fill(0)
        }
    }

    private fun deriveKey(password: CharArray, salt: ByteArray, p: KdfParams): ByteArray {
        val gen = Argon2BytesGenerator()
        gen.init(
            Argon2Parameters.Builder(Argon2Parameters.ARGON2_id)
                .withVersion(Argon2Parameters.ARGON2_VERSION_13)
                .withSalt(salt)
                .withMemoryAsKB(p.memoryKiB)
                .withIterations(p.iterations)
                .withParallelism(p.parallelism)
                .build(),
        )
        val out = ByteArray(32)
        gen.generateBytes(password, out)
        return out
    }
}
