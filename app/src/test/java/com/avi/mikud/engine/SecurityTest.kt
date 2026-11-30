package com.avi.mikud.engine

import com.avi.mikud.domain.security.BackupCrypto
import com.avi.mikud.domain.security.PinHasher
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SecurityTest {
    @Test fun pinRoundTrip() {
        val h = PinHasher.hash("4821", iterations = 1000)
        assertTrue(PinHasher.verify("4821", h))
        assertFalse(PinHasher.verify("4822", h))
        assertFalse(PinHasher.verify("4821", "garbage"))
    }

    @Test fun backupRoundTripAndWrongPassword() {
        val data = "{\"profiles\":[]}".toByteArray()
        val enc = BackupCrypto.encrypt(data, "secret")
        assertArrayEquals(data, BackupCrypto.decrypt(enc, "secret"))
        val failed = runCatching { BackupCrypto.decrypt(enc, "wrong") }.isFailure
        assertTrue(failed)
    }
}
