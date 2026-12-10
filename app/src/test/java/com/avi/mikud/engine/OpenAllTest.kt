package com.avi.mikud.engine

import com.avi.mikud.domain.engine.AdultFilter
import com.avi.mikud.domain.engine.BlockingEngine
import com.avi.mikud.domain.engine.CalendarSpec
import com.avi.mikud.domain.engine.Decision
import com.avi.mikud.domain.engine.DecisionType
import com.avi.mikud.domain.engine.EngineState
import com.avi.mikud.domain.engine.ParentState
import com.avi.mikud.domain.engine.UsageSource
import com.avi.mikud.domain.engine.withFamilyRelease
import com.avi.mikud.domain.model.AppCategory
import com.avi.mikud.domain.model.ContentRule
import com.avi.mikud.domain.model.LimitPeriod
import com.avi.mikud.domain.model.ParentPolicy
import com.avi.mikud.domain.model.PomodoroConfig
import com.avi.mikud.domain.model.PomodoroRun
import com.avi.mikud.domain.model.QuickBlock
import com.avi.mikud.domain.model.TimeWindow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.random.Random

/**
 * Avi's rule: when the parent presses "open" (or free time / an approved request), or the family password is
 * entered on the phone, NOTHING blocks – whatever rule, whoever set it. Checked for every kind of block, alone
 * and in thousands of random combinations.
 */
class OpenAllTest {
    private val zone = ZoneId.of("Asia/Jerusalem")
    private val engine = BlockingEngine()
    private val now = ZonedDateTime.of(2026, 12, 4, 23, 0, 0, 0, zone).toInstant().toEpochMilli() // Friday night (Shabbat)

    private val apps = listOf("com.game", "com.tiktok", "com.chrome", "com.oldbrowser", "com.android.vending", "com.new",
        "com.google.android.youtube", "com.instagram.android", "com.notes", "com.whatsapp")
    private val urls = listOf("https://www.tiktok.com/@x", "https://pornhub.com/", "https://www.youtube.com/watch?v=1",
        "https://example.com/", "https://site.blocked.org/page", "https://instagram.com/x")

    private val heavyUsage = object : UsageSource {
        override fun usageMs(period: LimitPeriod) = apps.associateWith { 5 * 3_600_000L }
        override fun opens(period: LimitPeriod) = apps.associateWith { 50 }
    }

    /** Every block there is, at once. */
    private val everything = ParentPolicy(
        lockUntil = 0, windows = listOf(TimeWindow(startMin = 0, endMin = 23 * 60 + 59)), dailyLimitMin = 1,
        appLimits = mapOf("com.whatsapp" to 1), shabbat = true, blockedApps = setOf("com.tiktok"), newAppsSince = 1,
        blockedCategories = setOf("GAMES"), blockBrowsers = true, blockShorts = true, blockReels = true,
        blockedSites = listOf("blocked.org"), purchaseProtection = true, categoryLimits = mapOf("SOCIAL" to 1), freeDayLimitMin = 1,
    )

    private fun state(parent: ParentPolicy?, self: ParentPolicy?, extras: Boolean = true, requestFree: Long = 0) = EngineState(
        now = now, calendar = CalendarSpec(zone = zone), usage = heavyUsage,
        categoryOf = { when (it) { "com.game" -> AppCategory.GAMES; "com.instagram.android", "com.whatsapp" -> AppCategory.SOCIAL; else -> AppCategory.OTHER } },
        allBrowsers = setOf("com.chrome", "com.oldbrowser"), supportedBrowsers = setOf("com.chrome"),
        purchaseProtection = extras,
        adultFilter = if (extras) AdultFilter(setOf("pornhub.com"), listOf("porn"), emptyList(), blockUnsupportedBrowsers = true) else null,
        quickBlock = if (extras) QuickBlock(startedAt = now - 1, endsAt = null, apps = apps.toSet(), websites = listOf("example.com")) else null,
        pomodoro = if (extras) PomodoroRun(now - 1, PomodoroConfig()) else null,
        parent = parent?.let { ParentState(it, requestFreeUntil = requestFree, shabbatUntil = now + 3_600_000, unapprovedApps = setOf("com.new"), today = "2026-12-04", freeDay = true) },
        self = self?.let { ParentState(it, shabbatUntil = now + 3_600_000, today = "2026-12-04", freeDay = true) },
    )

    private fun all(st: EngineState): List<Pair<String, Decision>> = buildList {
        apps.forEach { add("app $it" to engine.evaluateApp(it, st)); add("browser $it" to engine.evaluateUnsupportedBrowser(it, st)) }
        urls.forEach { u -> listOf("com.chrome", "com.oldbrowser").forEach { b -> add("url $b $u" to engine.evaluateUrl(b, u, st)) } }
        add("purchase" to engine.evaluatePurchase(st))
        listOf("com.google.android.youtube", "com.instagram.android").forEach { p ->
            ContentRule.entries.forEach { r -> add("content $p $r" to engine.evaluateContent(p, r, st)) }
        }
    }

    private fun assertAllOpen(st: EngineState, why: String) {
        all(st).forEach { (what, d) -> assertEquals("$why: $what blocked by ${d.reason}", DecisionType.ALLOW, d.type) }
    }

    private fun blockedCount(st: EngineState) = all(st).count { it.second.type != DecisionType.ALLOW }

    @Test fun everythingIsReallyBlockedFirst() {
        // Sanity: the setup does block a lot, so the "open" tests below mean something.
        assertTrue(blockedCount(state(everything, everything)) > 20)
        assertTrue(blockedCount(state(everything.copy(lockUntil = ParentPolicy.FOREVER), null, extras = false)) > 10)
        assertTrue(blockedCount(state(null, everything.copy(lockUntil = ParentPolicy.FOREVER), extras = false)) > 10)
    }

    @Test fun parentOpenOpensEverything() {
        assertAllOpen(state(everything.copy(freeUntil = ParentPolicy.FOREVER), everything.copy(lockUntil = ParentPolicy.FOREVER)), "parent open")
    }

    @Test fun releaseAllOpensEverything() {
        // The big button: releaseAll alone (even with no free-time date, e.g. a phone with a wrong clock) opens everything.
        assertAllOpen(state(everything.copy(releaseAll = true), everything.copy(lockUntil = ParentPolicy.FOREVER)), "release all")
        assertAllOpen(state(everything.copy(releaseAll = true, freeUntil = ParentPolicy.FOREVER), everything), "release all + open")
        // Pressing "lock" afterwards (releaseAll cleared by the parent screen, but even if it weren't) locks again.
        assertTrue(blockedCount(state(everything.copy(releaseAll = true, lockUntil = ParentPolicy.FOREVER), null, extras = false)) > 10)
    }

    @Test fun approvedRequestOpensEverything() {
        assertAllOpen(state(everything, everything, requestFree = now + 60_000), "approved request")
    }

    @Test fun familyPasswordOpensEverythingEvenALock() {
        val st = state(everything.copy(lockUntil = ParentPolicy.FOREVER), everything.copy(lockUntil = ParentPolicy.FOREVER))
        assertTrue(blockedCount(st) > 20)
        assertAllOpen(st.withFamilyRelease(now + 60 * 60_000L), "family password")
        // After the hour it's closed again.
        assertTrue(blockedCount(st.withFamilyRelease(now - 1)) > 20)
    }

    @Test fun passwordOnOwnPhoneOpensMyOwnRules() {
        assertAllOpen(state(null, everything.copy(lockUntil = ParentPolicy.FOREVER)).withFamilyRelease(now + 1), "trusted code on own phone")
    }

    @Test fun lockBeatsAnOlderFreeTime() {
        val st = state(everything.copy(lockUntil = ParentPolicy.FOREVER, freeUntil = ParentPolicy.FOREVER), null, extras = false, requestFree = now + 60_000)
        assertTrue(blockedCount(st) > 10)
    }

    /** Thousands of random mixes of rules: whenever the phone is open, not a single thing blocks. */
    @Test fun randomMixesAreAlwaysFullyOpen() {
        val rnd = Random(20261205)
        repeat(3000) { i ->
            fun <T> maybe(v: T, off: T) = if (rnd.nextBoolean()) v else off
            fun mix() = ParentPolicy(
                lockUntil = maybe(ParentPolicy.FOREVER, 0L), windows = maybe(everything.windows, emptyList()),
                dailyLimitMin = maybe(1, 0), appLimits = maybe(everything.appLimits, emptyMap()), shabbat = rnd.nextBoolean(),
                blockedApps = maybe(everything.blockedApps, emptySet()), newAppsSince = maybe(1L, 0L),
                blockedCategories = maybe(everything.blockedCategories, emptySet()), blockBrowsers = rnd.nextBoolean(),
                blockShorts = rnd.nextBoolean(), blockReels = rnd.nextBoolean(), blockedSites = maybe(everything.blockedSites, emptyList()),
                purchaseProtection = rnd.nextBoolean(), categoryLimits = maybe(everything.categoryLimits, emptyMap()), freeDayLimitMin = maybe(1, 0),
            )
            val parent = if (rnd.nextBoolean()) mix() else null
            val self = if (rnd.nextBoolean()) mix() else null
            val base = state(parent, self, extras = rnd.nextBoolean())
            when (rnd.nextInt(3)) {
                // The family password / trusted code: beats everything, even a lock.
                0 -> assertAllOpen(base.withFamilyRelease(now + 60 * 60_000L), "mix $i password")
                // The parent pressed "open" (it also takes the lock off).
                1 -> if (parent != null) assertAllOpen(base.copy(parent = base.parent!!.copy(policy = parent.copy(lockUntil = 0, freeUntil = ParentPolicy.FOREVER))), "mix $i parent open")
                // An approved request, not locked.
                else -> if (parent != null) assertAllOpen(base.copy(parent = base.parent!!.copy(policy = parent.copy(lockUntil = 0), requestFreeUntil = now + 60_000)), "mix $i request")
            }
        }
    }
}
