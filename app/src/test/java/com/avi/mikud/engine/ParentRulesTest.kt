package com.avi.mikud.engine

import com.avi.mikud.domain.engine.BlockReason
import com.avi.mikud.domain.engine.BlockingEngine
import com.avi.mikud.domain.engine.CalendarSpec
import com.avi.mikud.domain.engine.DecisionType
import com.avi.mikud.domain.engine.EngineState
import com.avi.mikud.domain.engine.NextAction
import com.avi.mikud.domain.engine.ParentState
import com.avi.mikud.domain.engine.Shabbat
import com.avi.mikud.domain.engine.UsageSource
import com.avi.mikud.domain.model.AppCategory
import com.avi.mikud.domain.model.ContentRule
import com.avi.mikud.domain.model.LimitPeriod
import com.avi.mikud.domain.model.ParentPolicy
import com.avi.mikud.domain.model.TimeWindow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

class ParentRulesTest {
    private val zone = ZoneId.of("Asia/Jerusalem")
    private val engine = BlockingEngine()
    private fun at(y: Int, mo: Int, d: Int, h: Int, mi: Int = 0) = ZonedDateTime.of(y, mo, d, h, mi, 0, 0, zone).toInstant().toEpochMilli()

    private fun usage(map: Map<String, Long>) = object : UsageSource {
        override fun usageMs(period: LimitPeriod) = map
        override fun opens(period: LimitPeriod) = emptyMap<String, Int>()
    }

    private fun st(p: ParentPolicy, now: Long = at(2026, 12, 2, 12), used: Map<String, Long> = emptyMap(), ps: (ParentState) -> ParentState = { it }) =
        EngineState(now = now, calendar = CalendarSpec(zone = zone), essentialApps = setOf("com.phone"), protectedPackages = setOf("com.launcher"),
            usage = usage(used), parent = ps(ParentState(p, today = "2026-12-02")))

    @Test fun lockBlocksEverythingButEssentialsAndAsksTheParent() {
        val now = at(2026, 12, 2, 12)
        val s = st(ParentPolicy(lockUntil = now + 60_000), now)
        val d = engine.evaluateApp("com.game", s)
        assertEquals(DecisionType.BLOCK, d.type)
        assertEquals(BlockReason.PARENT_LOCK, d.reason)
        assertEquals(NextAction.ASK_PARENT, d.nextAction)
        assertEquals(DecisionType.ALLOW, engine.evaluateApp("com.phone", s).type)
        assertEquals(DecisionType.ALLOW, engine.evaluateApp("com.launcher", s).type)
        // "Until I unlock" has no end time on the block screen.
        assertNull(engine.evaluateApp("com.game", st(ParentPolicy(lockUntil = ParentPolicy.FOREVER), now)).until)
        assertEquals(DecisionType.ALLOW, engine.evaluateApp("com.game", st(ParentPolicy(lockUntil = now - 1), now)).type)
    }

    @Test fun freeTimeOpensEverythingEvenBlockedApps() {
        val now = at(2026, 12, 2, 23)
        val p = ParentPolicy(freeUntil = now + 60_000, windows = listOf(TimeWindow(startMin = 22 * 60, endMin = 7 * 60)), blockedApps = setOf("com.tiktok"))
        assertEquals(DecisionType.ALLOW, engine.evaluateApp("com.game", st(p, now)).type)
        assertEquals(DecisionType.ALLOW, engine.evaluateApp("com.tiktok", st(p, now)).type)
        assertEquals(BlockReason.PARENT_APP, engine.evaluateApp("com.tiktok", st(p.copy(freeUntil = 0), now - 3 * 3_600_000L)).reason)
        // A request the parent approved works the same way.
        val q = p.copy(freeUntil = 0)
        assertEquals(DecisionType.ALLOW, engine.evaluateApp("com.game", st(q, now) { it.copy(requestFreeUntil = now + 1) }).type)
        assertEquals(BlockReason.PARENT_SCHEDULE, engine.evaluateApp("com.game", st(q, now)).reason)
    }

    @Test fun windowsCrossMidnightAndFollowDays() {
        val night = TimeWindow(days = setOf(3), startMin = 22 * 60, endMin = 7 * 60) // Wednesday night
        val p = ParentPolicy(windows = listOf(night))
        // 2026-12-02 is a Wednesday.
        assertEquals(BlockReason.PARENT_SCHEDULE, engine.evaluateApp("a", st(p, at(2026, 12, 2, 23))).reason)
        val early = engine.evaluateApp("a", st(p, at(2026, 12, 3, 6, 30)))
        assertEquals(BlockReason.PARENT_SCHEDULE, early.reason)
        assertEquals(at(2026, 12, 3, 7), early.until)
        assertEquals(DecisionType.ALLOW, engine.evaluateApp("a", st(p, at(2026, 12, 3, 7))).type)
        assertEquals(DecisionType.ALLOW, engine.evaluateApp("a", st(p, at(2026, 12, 3, 23))).type) // Thursday night not chosen
        val school = TimeWindow(days = setOf(3), startMin = 8 * 60, endMin = 13 * 60)
        assertEquals(DecisionType.ALLOW, engine.evaluateApp("a", st(ParentPolicy(windows = listOf(school)), at(2026, 12, 2, 13))).type)
        assertEquals(BlockReason.PARENT_SCHEDULE, engine.evaluateApp("a", st(ParentPolicy(windows = listOf(school)), at(2026, 12, 2, 12, 59))).reason)
    }

    @Test fun dailyLimitCountsAllAppsAndBonus() {
        val p = ParentPolicy(dailyLimitMin = 60)
        val used = mapOf("a" to 40 * 60_000L, "b" to 20 * 60_000L, "com.phone" to 99 * 60_000L)
        assertEquals(BlockReason.PARENT_LIMIT, engine.evaluateApp("a", st(p, used = used)).reason)
        assertEquals(DecisionType.ALLOW, engine.evaluateApp("com.phone", st(p, used = used)).type)
        assertEquals(DecisionType.ALLOW, engine.evaluateApp("a", st(p.copy(bonusDate = "2026-12-02", bonusMin = 15), used = used)).type)
        // Yesterday's bonus doesn't count.
        assertEquals(BlockReason.PARENT_LIMIT, engine.evaluateApp("a", st(p.copy(bonusDate = "2026-12-01", bonusMin = 15), used = used)).reason)
        // Warning shortly before the end.
        val w = engine.evaluateApp("a", st(p, used = mapOf("a" to 59 * 60_000L)))
        assertEquals(DecisionType.WARN, w.type)
    }

    @Test fun perAppLimitAndNewApps() {
        val p = ParentPolicy(appLimits = mapOf("yt" to 30))
        assertEquals(BlockReason.PARENT_LIMIT, engine.evaluateApp("yt", st(p, used = mapOf("yt" to 30 * 60_000L))).reason)
        assertEquals(DecisionType.ALLOW, engine.evaluateApp("other", st(p, used = mapOf("yt" to 30 * 60_000L))).type)
        val s = st(ParentPolicy(newAppsSince = 1)) { it.copy(unapprovedApps = setOf("new.app")) }
        assertEquals(BlockReason.PARENT_NEW_APP, engine.evaluateApp("new.app", s).reason)
    }

    @Test fun shabbatLock() {
        assertEquals(BlockReason.SHABBAT, engine.evaluateApp("a", st(ParentPolicy(shabbat = true)) { it.copy(shabbatUntil = it.policy.version + 5) }).reason)
    }

    @Test fun sunsetInJerusalemIsAboutRight() {
        // Published times: 2026-12-04 sunset ≈ 16:37, 2026-06-20 sunset ≈ 19:48 (Jerusalem).
        val dec = ZonedDateTime.ofInstant(java.time.Instant.ofEpochMilli(Shabbat.sunset(LocalDate.of(2026, 12, 4))), zone)
        assertTrue("dec ${dec.toLocalTime()}", kotlin.math.abs(dec.hour * 60 + dec.minute - (16 * 60 + 37)) <= 4)
        val jun = ZonedDateTime.ofInstant(java.time.Instant.ofEpochMilli(Shabbat.sunset(LocalDate.of(2026, 6, 20))), zone)
        assertTrue("jun ${jun.toLocalTime()}", kotlin.math.abs(jun.hour * 60 + jun.minute - (19 * 60 + 48)) <= 4)
    }

    @Test fun shabbatWindow() {
        // Friday 2026-12-04: lock starts ~15:57, ends Saturday ~17:17.
        assertNull(Shabbat.lockedUntil(at(2026, 12, 4, 15, 30), zone))
        val fri = Shabbat.lockedUntil(at(2026, 12, 4, 16, 10), zone)
        assertNotNull(fri)
        val end = ZonedDateTime.ofInstant(java.time.Instant.ofEpochMilli(fri!!), zone)
        assertEquals(5, end.dayOfMonth); assertEquals(17, end.hour)
        assertNotNull(Shabbat.lockedUntil(at(2026, 12, 5, 12), zone))
        assertNull(Shabbat.lockedUntil(at(2026, 12, 5, 17, 30), zone))
        // A holiday on Sunday right after Shabbat continues the lock.
        val yt = { d: LocalDate -> d == LocalDate.of(2026, 12, 6) }
        val chain = Shabbat.lockedUntil(at(2026, 12, 5, 12), zone, yt)!!
        assertEquals(6, ZonedDateTime.ofInstant(java.time.Instant.ofEpochMilli(chain), zone).dayOfMonth)
        assertNotNull(Shabbat.lockedUntil(at(2026, 12, 5, 18), zone, yt))
    }

    @Test fun lockBeatsFreeTimeApprovedEarlier() {
        val now = at(2026, 12, 2, 12)
        val p = ParentPolicy(lockUntil = now + 60_000, freeUntil = now + 3_600_000)
        assertEquals(BlockReason.PARENT_LOCK, engine.evaluateApp("com.game", st(p, now) { it.copy(requestFreeUntil = now + 3_600_000) }).reason)
        assertEquals(BlockReason.PARENT_LOCK, engine.evaluateApp("com.game", st(ParentPolicy(lockUntil = now + 60_000), now) { it.copy(requestFreeUntil = now + 3_600_000) }).reason)
    }

    @Test fun alwaysAllowedAppsWorkWhileLockedUnlessBlocked() {
        val now = at(2026, 12, 2, 12)
        val p = ParentPolicy(lockUntil = ParentPolicy.FOREVER, allowedApps = setOf("com.maps", "com.tiktok"), blockedApps = setOf("com.tiktok"))
        assertEquals(DecisionType.ALLOW, engine.evaluateApp("com.maps", st(p, now)).type)
        assertEquals(BlockReason.PARENT_APP, engine.evaluateApp("com.tiktok", st(p, now)).reason)
    }

    @Test fun categoriesAndBrowsersBlockedButOpenInFreeTime() {
        val now = at(2026, 12, 2, 12)
        val p = ParentPolicy(blockedCategories = setOf("GAMES"), blockBrowsers = true)
        val s = st(p, now).copy(categoryOf = { if (it == "com.game") AppCategory.GAMES else AppCategory.OTHER }, allBrowsers = setOf("com.chrome"))
        assertEquals(BlockReason.PARENT_APP, engine.evaluateApp("com.game", s).reason)
        assertEquals(BlockReason.PARENT_APP, engine.evaluateApp("com.chrome", s).reason)
        assertEquals(DecisionType.ALLOW, engine.evaluateApp("com.notes", s).type)
        val free = s.copy(parent = s.parent!!.copy(policy = p.copy(freeUntil = now + 60_000)))
        assertEquals(DecisionType.ALLOW, engine.evaluateApp("com.game", free).type)
        assertEquals(DecisionType.ALLOW, engine.evaluateApp("com.chrome", free).type)
    }

    @Test fun parentSitesAndShorts() {
        val p = ParentPolicy(blockedSites = listOf("tiktok.com"), blockShorts = true)
        val s = st(p)
        assertEquals(DecisionType.BLOCK, engine.evaluateUrl("com.chrome", "https://www.tiktok.com/@x", s).type)
        assertEquals(DecisionType.ALLOW, engine.evaluateUrl("com.chrome", "https://example.com", s).type)
        assertEquals(DecisionType.BLOCK, engine.evaluateContent("com.google.android.youtube", ContentRule.YOUTUBE_SHORTS, s).type)
        assertEquals(DecisionType.ALLOW, engine.evaluateContent("com.instagram.android", ContentRule.INSTAGRAM_REELS, s).type)
    }

    @Test fun blockedAppIsAlsoBlockedAsAWebsite() {
        val now = at(2026, 12, 2, 12)
        val blocked = st(ParentPolicy(blockedApps = setOf("com.google.android.youtube")), now)
        assertEquals(DecisionType.BLOCK, engine.evaluateUrl("com.chrome", "https://m.youtube.com/watch?v=1", blocked).type)
        assertEquals(DecisionType.BLOCK, engine.evaluateUrl("com.chrome", "youtu.be/abc", blocked).type)
        assertEquals(DecisionType.ALLOW, engine.evaluateUrl("com.chrome", "https://example.com", blocked).type)
        // Locked: YouTube in the browser is blocked too.
        assertEquals(BlockReason.PARENT_LOCK, engine.evaluateUrl("com.chrome", "https://www.youtube.com", st(ParentPolicy(lockUntil = now + 60_000), now)).reason)
        // Not blocked: the website works.
        assertEquals(DecisionType.ALLOW, engine.evaluateUrl("com.chrome", "https://www.youtube.com", st(ParentPolicy(), now)).type)
    }

    @Test fun categoryTimeLimit() {
        val now = at(2026, 12, 2, 12)
        val p = ParentPolicy(categoryLimits = mapOf("GAMES" to 60))
        val cat: (String) -> AppCategory = { if (it.startsWith("com.game")) AppCategory.GAMES else AppCategory.OTHER }
        val under = st(p, now, used = mapOf("com.game1" to 20 * 60_000L, "com.game2" to 30 * 60_000L)).copy(categoryOf = cat)
        assertEquals(DecisionType.ALLOW, engine.evaluateApp("com.game1", under).type)
        val over = st(p, now, used = mapOf("com.game1" to 40 * 60_000L, "com.game2" to 30 * 60_000L)).copy(categoryOf = cat)
        assertEquals(BlockReason.PARENT_LIMIT, engine.evaluateApp("com.game2", over).reason)
        assertEquals(DecisionType.ALLOW, engine.evaluateApp("com.notes", over).type)
    }

    @Test fun freeDayHasItsOwnLimit() {
        val now = at(2026, 12, 2, 12)
        val p = ParentPolicy(dailyLimitMin = 60, freeDayLimitMin = 180)
        val used = mapOf("com.game" to 90 * 60_000L)
        assertEquals(BlockReason.PARENT_LIMIT, engine.evaluateApp("com.game", st(p, now, used)).reason)
        assertEquals(DecisionType.ALLOW, engine.evaluateApp("com.game", st(p, now, used) { it.copy(freeDay = true) }).type)
    }

    @Test fun myOwnRulesBlockWithMyReasons() {
        val now = at(2026, 12, 2, 12)
        fun me(p: ParentPolicy) = EngineState(now = now, calendar = CalendarSpec(zone = zone), essentialApps = setOf("com.phone"),
            self = ParentState(p, today = "2026-12-02"))
        val locked = me(ParentPolicy(lockUntil = ParentPolicy.FOREVER, allowedApps = setOf("com.maps")))
        val d = engine.evaluateApp("com.game", locked)
        assertEquals(BlockReason.SELF_LOCK, d.reason)
        assertEquals(NextAction.NONE, d.nextAction)
        assertEquals(DecisionType.ALLOW, engine.evaluateApp("com.maps", locked).type)
        assertEquals(DecisionType.ALLOW, engine.evaluateApp("com.phone", locked).type)
        assertEquals(BlockReason.SELF_APP, engine.evaluateApp("com.tiktok", me(ParentPolicy(blockedApps = setOf("com.tiktok")))).reason)
        assertEquals(DecisionType.BLOCK, engine.evaluateUrl("com.chrome", "https://reddit.com/r/x", me(ParentPolicy(blockedSites = listOf("reddit.com")))).type)
        assertEquals(DecisionType.ALLOW, engine.evaluateApp("com.game", me(ParentPolicy())).type)
    }

    @Test fun placesArriveAndLeaveWithoutFlickering() {
        val z = com.avi.mikud.domain.model.Zone("z", "School", 32.0, 34.8, 200)
        val zm = com.avi.mikud.domain.engine.ZoneMath
        assertEquals(false, zm.inside(z, 32.05, 34.8, 20f, null))          // ~5.5 km away
        assertEquals(true, zm.inside(z, 32.0005, 34.8, 20f, false))         // ~55 m from the middle
        assertEquals(true, zm.inside(z, 32.0019, 34.8, 20f, true))          // ~210 m: on the edge, stays inside
        assertEquals(false, zm.inside(z, 32.003, 34.8, 20f, true))          // ~330 m: left
        assertNull(zm.inside(z, 32.0005, 34.8, 900f, false))                // too inaccurate to tell
        assertTrue(zm.near(listOf(z), 32.015, 34.8))                        // ~1.5 km from the edge: watch closely
        assertTrue(!zm.near(listOf(z), 32.05, 34.8))
    }
}
