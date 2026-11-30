package com.avi.mikud.engine

import com.avi.mikud.domain.engine.BlockingEngine
import com.avi.mikud.domain.engine.DecisionType
import com.avi.mikud.domain.engine.EngineState
import com.avi.mikud.enforcement.PurchaseGuard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PurchaseTest {
    @Test fun recognisesPlayPurchaseWindow() {
        assertTrue(PurchaseGuard.isPurchaseWindow("com.android.vending", "com.google.android.finsky.billing.acquire.SheetUiBuilderHostActivity"))
        assertTrue(PurchaseGuard.isPurchaseWindow("com.android.vending", "com.google.android.finsky.iabv3.IabV3Activity"))
        assertFalse(PurchaseGuard.isPurchaseWindow("com.android.vending", "com.google.android.finsky.activities.MainActivity"))
        assertFalse(PurchaseGuard.isPurchaseWindow("com.other.app", "com.other.billing.Activity"))
    }

    @Test fun onlyWhenOn() {
        val e = BlockingEngine()
        assertEquals(DecisionType.ALLOW, e.evaluatePurchase(EngineState(now = 0)).type)
        assertEquals(DecisionType.BLOCK, e.evaluatePurchase(EngineState(now = 0, purchaseProtection = true)).type)
    }
}
