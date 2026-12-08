package io.github.tux4us.miriquidicoin.core.bitcoin

import org.bouncycastle.crypto.digests.RIPEMD160Digest
import java.math.BigInteger
import java.security.MessageDigest

internal fun sha256(b: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(b)

internal fun hash160(b: ByteArray): ByteArray {
    val s = sha256(b)
    val d = RIPEMD160Digest()
    d.update(s, 0, s.size)
    return ByteArray(20).also { d.doFinal(it, 0) }
}

object Base58 {
    private const val ALPHABET = "123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz"
    private val BASE = BigInteger.valueOf(58)

    fun encode(input: ByteArray): String {
        var n = BigInteger(1, input)
        val sb = StringBuilder()
        while (n.signum() > 0) {
            val (q, r) = n.divideAndRemainder(BASE)
            sb.append(ALPHABET[r.toInt()]); n = q
        }
        for (b in input) { if (b.toInt() == 0) sb.append('1') else break }
        return sb.reverse().toString()
    }

    fun decode(s: String): ByteArray {
        var n = BigInteger.ZERO
        for (c in s) {
            val i = ALPHABET.indexOf(c)
            require(i >= 0) { "Ungültiges Base58-Zeichen '$c'" }
            n = n.multiply(BASE).add(BigInteger.valueOf(i.toLong()))
        }
        val raw = n.toByteArray().let { if (it.size > 1 && it[0].toInt() == 0) it.copyOfRange(1, it.size) else it }
        val leading = s.takeWhile { it == '1' }.length
        return ByteArray(leading) + (if (n.signum() == 0) ByteArray(0) else raw)
    }

    fun encodeCheck(payload: ByteArray): String = encode(payload + sha256(sha256(payload)).copyOf(4))

    fun decodeCheck(s: String): ByteArray {
        val d = decode(s)
        require(d.size > 4) { "Zu kurz" }
        val payload = d.copyOfRange(0, d.size - 4)
        require(sha256(sha256(payload)).copyOf(4).contentEquals(d.copyOfRange(d.size - 4, d.size))) { "Prüfsumme falsch (Tippfehler?)" }
        return payload
    }
}

/** BIP173 (bech32) und BIP350 (bech32m) für Segwit-Adressen. */
object Bech32 {
    private const val CHARSET = "qpzry9x8gf2tvdw0s3jn54khce6mua7l"
    private const val BECH32_CONST = 1
    private const val BECH32M_CONST = 0x2bc830a3

    private fun polymod(values: IntArray): Int {
        val gen = intArrayOf(0x3b6a57b2, 0x26508e6d, 0x1ea119fa, 0x3d4233dd, 0x2a1462b3)
        var chk = 1
        for (v in values) {
            val b = chk ushr 25
            chk = ((chk and 0x1ffffff) shl 5) xor v
            for (i in 0 until 5) if ((b ushr i) and 1 == 1) chk = chk xor gen[i]
        }
        return chk
    }

    private fun hrpExpand(hrp: String): IntArray =
        (hrp.map { it.code ushr 5 } + 0 + hrp.map { it.code and 31 }).toIntArray()

    private fun convertBits(data: ByteArray, from: Int, to: Int): IntArray {
        var acc = 0; var bits = 0
        val out = ArrayList<Int>()
        val maxv = (1 shl to) - 1
        for (b in data) {
            acc = (acc shl from) or (b.toInt() and 0xff)
            bits += from
            while (bits >= to) { bits -= to; out += (acc ushr bits) and maxv }
        }
        if (bits > 0) out += (acc shl (to - bits)) and maxv
        return out.toIntArray()
    }

    fun segwitAddress(hrp: String, witnessVersion: Int, program: ByteArray): String {
        val data = intArrayOf(witnessVersion) + convertBits(program, 8, 5)
        val const = if (witnessVersion == 0) BECH32_CONST else BECH32M_CONST
        val values = hrpExpand(hrp) + data + IntArray(6)
        val mod = polymod(values) xor const
        val checksum = IntArray(6) { (mod ushr (5 * (5 - it))) and 31 }
        return hrp + "1" + (data + checksum).joinToString("") { CHARSET[it].toString() }
    }
}
