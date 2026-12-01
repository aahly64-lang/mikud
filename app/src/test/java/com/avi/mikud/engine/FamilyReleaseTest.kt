package com.avi.mikud.engine

import com.avi.mikud.domain.engine.EngineState
import com.avi.mikud.domain.engine.withFamilyRelease
import com.avi.mikud.domain.model.QuickBlock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class FamilyReleaseTest {
    private val qb = QuickBlock(apps = setOf("com.game"), startedAt = 0, endsAt = 10_000)

    @Test fun freeTimeTurnsBlocksOffOnlyUntilItEnds() {
        val st = EngineState(now = 5_000, quickBlock = qb)
        assertNull(st.withFamilyRelease(until = 6_000).quickBlock)
        assertNotNull(st.withFamilyRelease(until = 5_000).quickBlock)
        assertNotNull(st.withFamilyRelease(until = 0).quickBlock)
        assertEquals(st, st.withFamilyRelease(until = 0))
    }
}
