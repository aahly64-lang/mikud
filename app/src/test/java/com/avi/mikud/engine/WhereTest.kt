package com.avi.mikud.engine

import com.avi.mikud.domain.engine.BlockingEngine
import com.avi.mikud.domain.engine.EngineState
import com.avi.mikud.domain.engine.WhereMath
import com.avi.mikud.domain.model.DeviceContext
import com.avi.mikud.domain.model.Place
import com.avi.mikud.domain.model.Profile
import com.avi.mikud.domain.model.WhereMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WhereTest {
    private val now = 1_800_000_000_000L
    private val office = Place("Work", 32.0853, 34.7818, 200)          // Tel Aviv
    private val nearOffice = DeviceContext(32.0860, 34.7822, 20f, now - 60_000)   // ~90 m away
    private val farAway = DeviceContext(31.7683, 35.2137, 20f, now - 60_000)      // Jerusalem
    private val p = Profile(name = "Work", apps = setOf("com.x"), places = listOf(office))
    private val engine = BlockingEngine()
    private fun st(c: DeviceContext, prof: Profile = p) = EngineState(now = now, profiles = listOf(prof), context = c)

    @Test fun distance() {
        val d = WhereMath.distanceM(32.0853, 34.7818, 31.7683, 35.2137)
        assertTrue(d in 53_000.0..55_000.0)
    }

    @Test fun onlyAtPlace() {
        assertEquals(com.avi.mikud.domain.engine.DecisionType.BLOCK, engine.evaluateApp("com.x", st(nearOffice)).type)
        assertEquals(com.avi.mikud.domain.engine.DecisionType.ALLOW, engine.evaluateApp("com.x", st(farAway)).type)
        // Unknown or stale location: "only there" doesn't apply.
        assertEquals(com.avi.mikud.domain.engine.DecisionType.ALLOW, engine.evaluateApp("com.x", st(DeviceContext())).type)
        assertEquals(com.avi.mikud.domain.engine.DecisionType.ALLOW, engine.evaluateApp("com.x", st(nearOffice.copy(locationTime = now - 3_600_000))).type)
    }

    @Test fun awayFromPlace() {
        val away = p.copy(whereMode = WhereMode.AWAY)
        assertEquals(com.avi.mikud.domain.engine.DecisionType.ALLOW, engine.evaluateApp("com.x", st(nearOffice, away)).type)
        assertEquals(com.avi.mikud.domain.engine.DecisionType.BLOCK, engine.evaluateApp("com.x", st(farAway, away)).type)
    }

    @Test fun wifiNetworks() {
        val w = p.copy(places = emptyList(), wifiNetworks = listOf("Office-5G"))
        assertTrue(WhereMath.isThere(w, DeviceContext(wifiSsid = "\"office-5g\""), now))
        assertFalse(WhereMath.isThere(w, DeviceContext(wifiSsid = "<unknown ssid>"), now))
        assertEquals(com.avi.mikud.domain.engine.DecisionType.BLOCK, engine.evaluateApp("com.x", st(DeviceContext(wifiSsid = "Office-5G"), w)).type)
        assertEquals(com.avi.mikud.domain.engine.DecisionType.ALLOW, engine.evaluateApp("com.x", st(DeviceContext(wifiSsid = "Home"), w)).type)
    }

    @Test fun noPlacesMeansEverywhere() {
        assertTrue(WhereMath.applies(p.copy(places = emptyList()), DeviceContext(), now))
    }
}
