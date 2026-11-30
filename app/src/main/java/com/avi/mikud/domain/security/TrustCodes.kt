package com.avi.mikud.domain.security

import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Offline unlock codes for a trusted person. Both phones share a secret once (the trusted person types
 * it into their own Mikud). To unlock, this phone shows a 6-digit request; the trusted person's Mikud
 * turns it into a 6-digit answer (HMAC-SHA256), which works once. No server, no account.
 */
object TrustCodes {
    private const val ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789" // no 0/O/1/I
    const val CHALLENGE_TTL_MS = 60 * 60_000L

    fun newSecret(rnd: SecureRandom = SecureRandom()): String =
        (1..16).map { ALPHABET[rnd.nextInt(ALPHABET.length)] }.joinToString("")

    /** "ABCDEFGH…" → "ABCD-EFGH-…" for reading aloud / typing. */
    fun pretty(secret: String) = secret.chunked(4).joinToString("-")

    fun normalizeSecret(input: String): String? =
        input.uppercase().filter { it in ALPHABET }.takeIf { it.length == 16 }

    fun newChallenge(rnd: SecureRandom = SecureRandom()): String = (100000 + rnd.nextInt(900000)).toString()

    fun answer(secret: String, challenge: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(secret.toByteArray(Charsets.UTF_8), "HmacSHA256"))
        val h = mac.doFinal("mikud-unlock:$challenge".toByteArray(Charsets.UTF_8))
        val off = (h.last().toInt() and 0x0f)
        val bin = ((h[off].toInt() and 0x7f) shl 24) or ((h[off + 1].toInt() and 0xff) shl 16) or
            ((h[off + 2].toInt() and 0xff) shl 8) or (h[off + 3].toInt() and 0xff)
        return (bin % 1_000_000).toString().padStart(6, '0')
    }
}
