package io.github.tux4us.miriquidicoin.data.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.security.keystore.StrongBoxUnavailableException
import io.github.tux4us.miriquidicoin.platform.SecretStore
import java.security.KeyStore
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Verwaltet je Profil einen zufälligen 256-Bit-Datenbankschlüssel. Dieser wird mit einem AES-GCM-Schlüssel
 * aus dem Android Keystore verpackt (StrongBox, wenn vorhanden) und nur verpackt gespeichert.
 *
 * TODO Optional: Entsperren nur nach Biometrie/Geräte-PIN (setUserAuthenticationRequired + BiometricPrompt).
 */
class KeyManager(context: Context) : SecretStore {
    private val prefs = context.getSharedPreferences("mq_keys", Context.MODE_PRIVATE)

    override fun databasePassphrase(profileId: String): ByteArray {
        val prefKey = "db_$profileId"
        prefs.getString(prefKey, null)?.let { return unwrap(it) }
        val passphrase = ByteArray(32).also { SecureRandom().nextBytes(it) }
        prefs.edit().putString(prefKey, wrap(passphrase)).apply()
        return passphrase
    }

    /** Geheimnisse wie Coinbase-API-Schlüssel: Keystore-verschlüsselt, nie im Backup. */
    override fun putSecret(name: String, value: String?) {
        prefs.edit().apply { if (value == null) remove("secret_$name") else putString("secret_$name", wrap(value.toByteArray())) }.apply()
    }

    override fun getSecret(name: String): String? = prefs.getString("secret_$name", null)?.let { String(unwrap(it)) }

    override fun deletePassphrase(profileId: String) {
        prefs.edit().remove("db_$profileId").apply()
    }

    private fun wrappingKey(): SecretKey {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        return try {
            generate(strongBox = true)
        } catch (e: StrongBoxUnavailableException) {
            generate(strongBox = false)
        }
    }

    private fun generate(strongBox: Boolean): SecretKey {
        val spec = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setIsStrongBoxBacked(strongBox)
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE).run {
            init(spec)
            generateKey()
        }
    }

    private fun wrap(plain: ByteArray): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, wrappingKey())
        val iv = cipher.iv
        val ct = cipher.doFinal(plain)
        return Base64.getEncoder().encodeToString(byteArrayOf(iv.size.toByte()) + iv + ct)
    }

    private fun unwrap(stored: String): ByteArray {
        val data = Base64.getDecoder().decode(stored)
        val ivLen = data[0].toInt()
        val iv = data.copyOfRange(1, 1 + ivLen)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, wrappingKey(), GCMParameterSpec(128, iv))
        return cipher.doFinal(data, 1 + ivLen, data.size - 1 - ivLen)
    }

    private companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val ALIAS = "miriquidicoin_db_wrap_v1"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
    }
}
