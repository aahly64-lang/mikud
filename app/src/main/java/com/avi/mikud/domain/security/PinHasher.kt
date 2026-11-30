package com.avi.mikud.domain.security

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/** PBKDF2-SHA256 PIN hashing with a random salt. Stored format: "iterations:saltB64:hashB64". */
object PinHasher {
    private const val ITERATIONS = 120_000
    private const val KEY_BITS = 256

    fun hash(pin: String, iterations: Int = ITERATIONS): String {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val h = derive(pin, salt, iterations)
        val enc = Base64.getEncoder()
        return "$iterations:${enc.encodeToString(salt)}:${enc.encodeToString(h)}"
    }

    fun verify(pin: String, stored: String): Boolean {
        val parts = stored.split(":")
        if (parts.size != 3) return false
        val dec = Base64.getDecoder()
        val it = parts[0].toIntOrNull() ?: return false
        val salt = dec.decode(parts[1])
        val expected = dec.decode(parts[2])
        return MessageDigest.isEqual(expected, derive(pin, salt, it))
    }

    private fun derive(pin: String, salt: ByteArray, iterations: Int): ByteArray {
        val spec = PBEKeySpec(pin.toCharArray(), salt, iterations, KEY_BITS)
        return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
    }

    /** Lock-out after failed attempts: 5 free tries, then 1, 5, 15, 60 minutes. */
    fun lockoutMs(failures: Int): Long = when {
        failures < 5 -> 0
        failures == 5 -> 60_000L
        failures == 6 -> 5 * 60_000L
        failures == 7 -> 15 * 60_000L
        else -> 60 * 60_000L
    }
}
