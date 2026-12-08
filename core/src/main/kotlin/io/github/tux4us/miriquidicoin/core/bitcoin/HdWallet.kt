package io.github.tux4us.miriquidicoin.core.bitcoin

import org.bouncycastle.crypto.digests.SHA512Digest
import org.bouncycastle.crypto.ec.CustomNamedCurves
import org.bouncycastle.crypto.macs.HMac
import org.bouncycastle.crypto.params.KeyParameter
import org.bouncycastle.math.ec.ECPoint
import java.math.BigInteger
import java.nio.ByteBuffer

/** Adresstyp, der aus einem Konto-xpub abgeleitet wird. */
enum class ScriptType(val label: String) {
    P2WPKH("Native SegWit (bc1q…)"),
    P2SH_P2WPKH("SegWit kompatibel (3…)"),
    P2PKH("Legacy (1…)"),
    P2TR("Taproot (bc1p…)"),
}

/**
 * Erweiterter öffentlicher Schlüssel eines Kontos (Ebene m/purpose'/0'/account'), z. B. zpub aus der BitBoxApp.
 * Nur Mainnet. Leitet Empfangs- (Kette 0) und Wechselgeldadressen (Kette 1) lokal ab, ohne den Schlüssel zu teilen.
 */
class ExtendedPublicKey private constructor(
    private val chainCode: ByteArray,
    private val point: ECPoint,
    val defaultScriptType: ScriptType,
) {
    val compressedPubKey: ByteArray get() = point.getEncoded(true)

    fun child(index: Int): ExtendedPublicKey {
        require(index >= 0) { "Nur nicht-gehärtete Ableitung möglich" }
        val data = compressedPubKey + ByteBuffer.allocate(4).putInt(index).array()
        val mac = HMac(SHA512Digest()).apply { init(KeyParameter(chainCode)); update(data, 0, data.size) }
        val i = ByteArray(64).also { mac.doFinal(it, 0) }
        val il = BigInteger(1, i.copyOfRange(0, 32))
        require(il < CURVE.n) { "Ungültiger Schlüssel bei Index $index" }
        val child = CURVE.g.multiply(il).add(point).normalize()
        require(!child.isInfinity) { "Ungültiger Schlüssel bei Index $index" }
        return ExtendedPublicKey(i.copyOfRange(32, 64), child, defaultScriptType)
    }

    /** Adresse m/…/chain/index. chain 0 = Empfang, 1 = Wechselgeld. */
    fun address(chain: Int, index: Int, type: ScriptType = defaultScriptType): String =
        child(chain).child(index).toAddress(type)

    fun toAddress(type: ScriptType): String = when (type) {
        ScriptType.P2WPKH -> Bech32.segwitAddress("bc", 0, hash160(compressedPubKey))
        ScriptType.P2SH_P2WPKH -> {
            val redeem = byteArrayOf(0x00, 0x14) + hash160(compressedPubKey)
            Base58.encodeCheck(byteArrayOf(0x05) + hash160(redeem))
        }
        ScriptType.P2PKH -> Base58.encodeCheck(byteArrayOf(0x00) + hash160(compressedPubKey))
        ScriptType.P2TR -> Bech32.segwitAddress("bc", 1, taprootOutputKey())
    }

    /** BIP86: Q = P + int(hashTapTweak(x(P)))·G, Schlüsselpfad ohne Script-Baum. */
    private fun taprootOutputKey(): ByteArray {
        var p = point
        if (p.affineYCoord.toBigInteger().testBit(0)) p = p.negate().normalize()
        val x = p.affineXCoord.encoded
        val tag = sha256("TapTweak".toByteArray())
        val t = BigInteger(1, sha256(tag + tag + x))
        require(t < CURVE.n)
        val q = p.add(CURVE.g.multiply(t)).normalize()
        return q.affineXCoord.encoded
    }

    companion object {
        private val CURVE = CustomNamedCurves.getByName("secp256k1")

        private val VERSIONS = mapOf(
            "0488b21e" to ScriptType.P2PKH,       // xpub
            "049d7cb2" to ScriptType.P2SH_P2WPKH, // ypub
            "04b24746" to ScriptType.P2WPKH,      // zpub
            "0295b43f" to ScriptType.P2SH_P2WPKH, // Ypub (Multisig, nur Single-Sig-Ableitung)
            "02aa7ed3" to ScriptType.P2WPKH,      // Zpub
        )

        fun parse(s: String): ExtendedPublicKey {
            val data = Base58.decodeCheck(s.trim())
            require(data.size == 78) { "Unerwartete Länge" }
            val version = data.copyOfRange(0, 4).joinToString("") { "%02x".format(it) }
            val type = VERSIONS[version] ?: throw IllegalArgumentException("Kein Mainnet-xpub/ypub/zpub (Version $version)")
            val chainCode = data.copyOfRange(13, 45)
            val key = data.copyOfRange(45, 78)
            require(key[0].toInt() == 2 || key[0].toInt() == 3) { "Kein öffentlicher Schlüssel" }
            return ExtendedPublicKey(chainCode, CURVE.curve.decodePoint(key).normalize(), type)
        }

        fun isValid(s: String): Boolean = runCatching { parse(s) }.isSuccess
    }
}
