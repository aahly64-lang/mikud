package com.avi.mikud.domain.security

import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Text "envelopes" for the trusted-person flow, so whole WhatsApp messages (or a QR code) can be pasted
 * and understood without typing codes:
 *  - pairing:  MIKUD-PAIR:<16-char secret>:<name>
 *  - request:  MIKUD-REQ:<4-char pair id>:<6-digit challenge>
 *  - answer:   MIKUD-OK:<6-digit answer>
 * The pair id lets the trusted person's phone pick the right person when it trusts several.
 */
object TrustLinks {
    private val PAIR = Regex("MIKUD-PAIR:([A-Z2-9]{16})(?::([^\\n\\r]{0,40}))?")
    private val REQ = Regex("MIKUD-REQ:([A-Z2-9]{4}):(\\d{6})")
    private val OK = Regex("MIKUD-OK:(\\d{6})")
    private val SIX = Regex("(?<!\\d)(\\d{6})(?!\\d)")
    private const val ID_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"

    data class Pair(val secret: String, val name: String?)
    data class Request(val pairId: String, val challenge: String)

    fun pairText(secret: String, name: String): String = "MIKUD-PAIR:$secret:${clean(name)}"

    fun parsePair(text: String): Pair? {
        PAIR.find(text.uppercaseCodePart())?.let { m ->
            // The name keeps its original case/language: take it from the original text at the same position.
            val name = text.substring(m.range).substringAfter(':').substringAfter(':', "").trim().takeIf { it.isNotEmpty() }
            return Pair(m.groupValues[1], name)
        }
        // Older messages: just the code "ABCD-EFGH-JKLM-NPQR".
        val bare = Regex("[A-Za-z2-9]{4}-[A-Za-z2-9]{4}-[A-Za-z2-9]{4}-[A-Za-z2-9]{4}").find(text)?.value
        return bare?.let { TrustCodes.normalizeSecret(it) }?.let { Pair(it, null) }
    }

    fun requestText(secret: String, challenge: String) = "MIKUD-REQ:${pairId(secret)}:$challenge"

    fun parseRequest(text: String): Request? =
        REQ.find(text)?.let { Request(it.groupValues[1], it.groupValues[2]) }

    fun answerText(answer: String) = "MIKUD-OK:$answer"

    /** The 6-digit answer from a pasted message: the tagged one, else a lone 6-digit number. */
    fun parseAnswer(text: String): String? =
        OK.find(text)?.groupValues?.get(1) ?: SIX.findAll(text).map { it.value }.toList().singleOrNull()

    /** Short public id of a pairing (not the secret itself). */
    fun pairId(secret: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(secret.toByteArray(Charsets.UTF_8), "HmacSHA256"))
        val h = mac.doFinal("mikud-id".toByteArray(Charsets.UTF_8))
        return (0 until 4).map { ID_ALPHABET[(h[it].toInt() and 0xff) % ID_ALPHABET.length] }.joinToString("")
    }

    private fun clean(name: String) = name.replace('\n', ' ').replace('\r', ' ').replace(':', ' ').trim().take(30)

    /** Upper-cases only the "MIKUD-PAIR:<code>" part so a lower-cased paste still matches; keeps length. */
    private fun String.uppercaseCodePart(): String {
        val i = indexOf("mikud-pair:", ignoreCase = true)
        if (i < 0) return this
        val end = (i + "MIKUD-PAIR:".length + 16).coerceAtMost(length)
        return substring(0, i) + substring(i, end).uppercase() + substring(end)
    }
}
