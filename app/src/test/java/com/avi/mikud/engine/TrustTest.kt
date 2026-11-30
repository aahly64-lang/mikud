package com.avi.mikud.engine

import com.avi.mikud.domain.security.TrustCodes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TrustTest {
    @Test fun answersAreStableAndSecretSpecific() {
        val s = TrustCodes.newSecret()
        assertEquals(16, s.length)
        val a = TrustCodes.answer(s, "123456")
        assertEquals(6, a.length)
        assertEquals(a, TrustCodes.answer(s, "123456"))
        assertNotEquals(a, TrustCodes.answer(s, "123457"))
        assertNotEquals(a, TrustCodes.answer(TrustCodes.newSecret(), "123456"))
    }

    @Test fun secretParsing() {
        val s = TrustCodes.newSecret()
        assertEquals(s, TrustCodes.normalizeSecret(TrustCodes.pretty(s).lowercase()))
        assertNull(TrustCodes.normalizeSecret("ABC"))
    }
}
