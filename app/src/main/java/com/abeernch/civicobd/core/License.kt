package com.abeernch.civicobd.core

import java.math.BigInteger
import java.security.KeyFactory
import java.security.PrivateKey
import java.security.PublicKey
import java.security.Signature
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import java.util.Base64

/**
 * Pro unlock codes. A code is the owner's ECDSA (P-256) signature of one phone's ID, so it works on that phone only.
 * The app carries only the public key: it can check a code but not make one. Codes are made with the private key,
 * which lives only in the owner's copy of the app (imported from a key file, never in the APK or the repository).
 */
object License {

    /** The owner's public key (X.509, base64). The private half is kept by the owner. */
    const val PUBLIC_KEY =
        "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEtrEzi/3AeHpX38Rp1XhhkmvTCZMyFJbGqUle+pfpsUBM9FsscNhd4NAoXczDJUW6ye7gCtZP3bjkET0vQsGuoQ=="

    private const val ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"   // no I, O, 0, 1: easy to read out

    fun publicKey(b64: String = PUBLIC_KEY): PublicKey =
        KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(Base64.getDecoder().decode(b64)))

    fun privateKey(b64: String): PrivateKey =
        KeyFactory.getInstance("EC").generatePrivate(PKCS8EncodedKeySpec(Base64.getDecoder().decode(b64.trim())))

    /** Phone IDs are shown and signed as 16 upper-case hex digits. */
    fun normalId(id: String): String = id.filter { it.isLetterOrDigit() }.uppercase().padStart(16, '0').takeLast(16)

    /** "1A2B3C4D5E6F7081" as "1A2B 3C4D 5E6F 7081". */
    fun showId(id: String): String = normalId(id).chunked(4).joinToString(" ")

    private fun message(phoneId: String) = "civic-obd pro v1 ${normalId(phoneId)}".toByteArray()

    /** The unlock code for a phone, made with the owner's private key. */
    fun codeFor(privateKey: PrivateKey, phoneId: String): String {
        val s = Signature.getInstance("SHA256withECDSA")
        s.initSign(privateKey)
        s.update(message(phoneId))
        return encode(derToRaw(s.sign())).chunked(5).joinToString("-")
    }

    /** True when the code is the owner's signature of this phone's ID. Spaces, dashes and case are ignored. */
    fun verify(phoneId: String, code: String, key: PublicKey = publicKey()): Boolean = try {
        val raw = decode(code.filter { it.isLetterOrDigit() }.uppercase())
        if (raw == null || raw.size != 64) false
        else {
            val s = Signature.getInstance("SHA256withECDSA")
            s.initVerify(key)
            s.update(message(phoneId))
            s.verify(rawToDer(raw))
        }
    } catch (e: Exception) {
        false
    }

    /** True when the private key is the owner's: it signs what the public key accepts. */
    fun isOwnerKey(privateKey: PrivateKey, key: PublicKey = publicKey()): Boolean =
        verify("0000000000000000", codeFor(privateKey, "0000000000000000"), key)

    // A base32 of our own alphabet: 64 signature bytes become 103 characters.
    fun encode(bytes: ByteArray): String {
        val out = StringBuilder()
        var buffer = 0; var bits = 0
        for (b in bytes) {
            buffer = (buffer shl 8) or (b.toInt() and 0xFF); bits += 8
            while (bits >= 5) { out.append(ALPHABET[(buffer shr (bits - 5)) and 31]); bits -= 5 }
        }
        if (bits > 0) out.append(ALPHABET[(buffer shl (5 - bits)) and 31])
        return out.toString()
    }

    fun decode(text: String): ByteArray? {
        val out = java.io.ByteArrayOutputStream()
        var buffer = 0; var bits = 0
        for (c in text) {
            val v = ALPHABET.indexOf(c)
            if (v < 0) return null
            buffer = (buffer shl 5) or v; bits += 5
            if (bits >= 8) { out.write((buffer shr (bits - 8)) and 0xFF); bits -= 8 }
        }
        return out.toByteArray()
    }

    /** DER (what Java signs) to 32-byte r then 32-byte s (what the code carries). */
    fun derToRaw(der: ByteArray): ByteArray {
        var i = 2
        if (der[1].toInt() and 0x80 != 0) i += der[1].toInt() and 0x7F
        fun int(): ByteArray {
            require(der[i].toInt() == 0x02)
            val len = der[i + 1].toInt(); val v = der.copyOfRange(i + 2, i + 2 + len); i += 2 + len
            val trimmed = v.dropWhile { it.toInt() == 0 }.toByteArray()
            return ByteArray(32 - trimmed.size) + trimmed
        }
        return int() + int()
    }

    fun rawToDer(raw: ByteArray): ByteArray {
        fun int(part: ByteArray): ByteArray {
            val v = BigInteger(1, part).toByteArray()   // adds a leading zero when the top bit is set
            return byteArrayOf(0x02, v.size.toByte()) + v
        }
        val body = int(raw.copyOfRange(0, 32)) + int(raw.copyOfRange(32, 64))
        return byteArrayOf(0x30, body.size.toByte()) + body
    }
}
