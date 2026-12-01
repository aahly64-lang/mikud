package com.avi.mikud.domain.engine

import com.avi.mikud.domain.security.TrustCodes
import com.avi.mikud.domain.security.TrustLinks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TrustLinksTest {
    private val secret = "ABCDEFGHJKLMNPQR"

    @Test fun pairingRoundTripInsideAWhatsAppMessage() {
        val msg = "שלום! זה קוד החיבור שלי:\n" + TrustLinks.pairText(secret, "אבי") + "\nתודה"
        val p = TrustLinks.parsePair(msg)!!
        assertEquals(secret, p.secret)
        assertEquals("אבי", p.name)
    }

    @Test fun pairingAcceptsLowerCaseAndOldFormat() {
        assertEquals(secret, TrustLinks.parsePair("mikud-pair:abcdefghjklmnpqr:Avi")!!.secret)
        assertEquals("Avi", TrustLinks.parsePair("mikud-pair:abcdefghjklmnpqr:Avi")!!.name)
        val old = TrustLinks.parsePair("My Mikud pairing code: ABCD-EFGH-JKLM-NPQR")!!
        assertEquals(secret, old.secret); assertNull(old.name)
        assertNull(TrustLinks.parsePair("nothing here"))
    }

    @Test fun nameIsCleaned() {
        assertEquals("MIKUD-PAIR:$secret:a b", TrustLinks.pairText(secret, "a:b\n"))
    }

    @Test fun requestCarriesPairIdAndChallenge() {
        val msg = "🔓 אבי מבקש שחרור\n" + TrustLinks.requestText(secret, "123456")
        val r = TrustLinks.parseRequest(msg)!!
        assertEquals(TrustLinks.pairId(secret), r.pairId)
        assertEquals("123456", r.challenge)
        assertNotEquals(TrustLinks.pairId(secret), TrustLinks.pairId("ZZZZZZZZZZZZZZZZ"))
    }

    @Test fun answerFromMessage() {
        val a = TrustCodes.answer(secret, "123456")
        assertEquals(a, TrustLinks.parseAnswer("✅ אישרתי\n" + TrustLinks.answerText(a)))
        assertEquals("654321", TrustLinks.parseAnswer("the code is 654321"))
        assertNull(TrustLinks.parseAnswer("111111 or 222222"))
        assertNull(TrustLinks.parseAnswer("1234567"))
    }
}
