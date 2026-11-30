package com.avi.mikud.engine

import com.avi.mikud.domain.engine.AdultFilter
import com.avi.mikud.domain.engine.BlockReason
import com.avi.mikud.domain.engine.BlockingEngine
import com.avi.mikud.domain.engine.CalendarSpec
import com.avi.mikud.domain.engine.DecisionType
import com.avi.mikud.domain.engine.EngineState
import com.avi.mikud.domain.engine.NextAction
import com.avi.mikud.domain.engine.UsageSource
import com.avi.mikud.domain.model.AppCategory
import com.avi.mikud.domain.model.Combine
import com.avi.mikud.domain.model.LimitPeriod
import com.avi.mikud.domain.model.ListMode
import com.avi.mikud.domain.model.OpenLimit
import com.avi.mikud.domain.model.Profile
import com.avi.mikud.domain.model.QuickBlock
import com.avi.mikud.domain.model.Schedule
import com.avi.mikud.domain.model.StrictState
import com.avi.mikud.domain.model.TimeRange
import com.avi.mikud.domain.model.UnlockMethod
import com.avi.mikud.domain.model.UsageLimit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class BlockingEngineTest {
    private val engine = BlockingEngine()
    private val tlv = ZoneId.of("Asia/Jerusalem")
    private val cal = CalendarSpec(zone = tlv)
    private fun t(s: String) = LocalDateTime.parse(s).atZone(tlv).toInstant().toEpochMilli()
    private val sunday10 = t("2026-11-29T10:00")

    private class FakeUsage(val ms: Map<String, Long> = emptyMap(), val op: Map<String, Int> = emptyMap()) : UsageSource {
        override fun usageMs(period: LimitPeriod) = ms
        override fun opens(period: LimitPeriod) = op
    }

    private val cats = mapOf(
        "com.instagram.android" to AppCategory.SOCIAL,
        "com.facebook.katana" to AppCategory.SOCIAL,
        "com.game" to AppCategory.GAMES,
        "com.android.settings" to AppCategory.SYSTEM,
    )

    private fun state(vararg profiles: Profile, now: Long = sunday10, usage: UsageSource = FakeUsage(), qb: QuickBlock? = null, strict: StrictState = StrictState(), charging: Boolean = false) =
        EngineState(now = now, calendar = cal, profiles = profiles.toList(), quickBlock = qb, strict = strict, charging = charging,
            protectedPackages = setOf("com.android.systemui", "com.avi.mikud", "com.android.launcher"),
            essentialApps = setOf("com.android.dialer"),
            categoryOf = { cats[it] ?: AppCategory.OTHER }, usage = usage)

    @Test fun scheduledCategoryBlock() {
        val p = Profile(id = 1, name = "Work", categories = setOf(AppCategory.SOCIAL), useSchedule = true,
            schedule = Schedule(days = Schedule.SUN_TO_THU, ranges = listOf(TimeRange(480, 1020))))
        val d = engine.evaluateApp("com.instagram.android", state(p))
        assertEquals(DecisionType.BLOCK, d.type)
        assertEquals(BlockReason.SCHEDULE, d.reason)
        assertEquals(1L, d.profileId)
        assertEquals(t("2026-11-29T17:00"), d.until)
        assertEquals(DecisionType.ALLOW, engine.evaluateApp("com.game", state(p)).type)
        assertEquals(DecisionType.ALLOW, engine.evaluateApp("com.instagram.android", state(p, now = t("2026-11-29T18:00"))).type)
    }

    @Test fun protectedAndEssentialNeverBlocked() {
        val p = Profile(id = 1, name = "All", mode = ListMode.ALLOWLIST)
        assertEquals(DecisionType.ALLOW, engine.evaluateApp("com.android.systemui", state(p)).type)
        assertEquals(DecisionType.ALLOW, engine.evaluateApp("com.android.dialer", state(p)).type)
        assertEquals(DecisionType.ALLOW, engine.evaluateApp("com.android.settings", state(p)).type)
        assertEquals(DecisionType.BLOCK, engine.evaluateApp("com.game", state(p)).type)
    }

    @Test fun allowlistAllowsListedApps() {
        val p = Profile(id = 1, name = "Focus", mode = ListMode.ALLOWLIST, apps = setOf("com.waze"))
        assertEquals(DecisionType.ALLOW, engine.evaluateApp("com.waze", state(p)).type)
        assertEquals(DecisionType.BLOCK, engine.evaluateApp("com.instagram.android", state(p)).type)
    }

    @Test fun dailyBudgetPerAppAndShared() {
        val perApp = Profile(id = 1, name = "IG", apps = setOf("com.instagram.android"), usageLimit = UsageLimit(20))
        val u = FakeUsage(ms = mapOf("com.instagram.android" to 21 * 60_000L))
        val d = engine.evaluateApp("com.instagram.android", state(perApp, usage = u))
        assertEquals(DecisionType.BLOCK, d.type)
        assertEquals(BlockReason.USAGE_LIMIT, d.reason)
        assertEquals(t("2026-11-30T00:00"), d.until)
        assertEquals(NextAction.WAIT, d.nextAction)

        val shared = Profile(id = 2, name = "Social 1h", categories = setOf(AppCategory.SOCIAL), usageLimit = UsageLimit(60))
        val u2 = FakeUsage(ms = mapOf("com.instagram.android" to 40 * 60_000L, "com.facebook.katana" to 25 * 60_000L))
        assertEquals(DecisionType.BLOCK, engine.evaluateApp("com.facebook.katana", state(shared, usage = u2)).type)
        val u3 = FakeUsage(ms = mapOf("com.instagram.android" to 30 * 60_000L, "com.facebook.katana" to 29 * 60_000L))
        val warn = engine.evaluateApp("com.facebook.katana", state(shared, usage = u3))
        assertEquals(DecisionType.WARN, warn.type)
        assertEquals(60_000L, warn.remainingMs)
    }

    @Test fun openLimitCountsCurrentLaunch() {
        val p = Profile(id = 1, name = "Opens", apps = setOf("com.game"), openLimit = OpenLimit(3, LimitPeriod.HOUR))
        assertEquals(DecisionType.ALLOW, engine.evaluateApp("com.game", state(p, usage = FakeUsage(op = mapOf("com.game" to 3)))).type)
        val d = engine.evaluateApp("com.game", state(p, usage = FakeUsage(op = mapOf("com.game" to 4))))
        assertEquals(BlockReason.OPEN_LIMIT, d.reason)
        assertEquals(t("2026-11-29T11:00"), d.until)
    }

    @Test fun scheduleAndLimitCombine() {
        val base = Profile(id = 1, name = "X", apps = setOf("com.game"), useSchedule = true,
            schedule = Schedule(ranges = listOf(TimeRange(9 * 60, 17 * 60))), usageLimit = UsageLimit(10))
        val over = FakeUsage(ms = mapOf("com.game" to 11 * 60_000L))
        val under = FakeUsage(ms = mapOf("com.game" to 1 * 60_000L))
        // AND: needs both
        assertEquals(DecisionType.BLOCK, engine.evaluateApp("com.game", state(base, usage = over)).type)
        assertEquals(DecisionType.ALLOW, engine.evaluateApp("com.game", state(base, usage = under)).type)
        assertEquals(DecisionType.ALLOW, engine.evaluateApp("com.game", state(base, usage = over, now = t("2026-11-29T20:00"))).type)
        // OR: either
        val or = base.copy(combine = Combine.OR)
        assertEquals(DecisionType.BLOCK, engine.evaluateApp("com.game", state(or, usage = under)).type)
        assertEquals(DecisionType.BLOCK, engine.evaluateApp("com.game", state(or, usage = over, now = t("2026-11-29T20:00"))).type)
        assertEquals(DecisionType.ALLOW, engine.evaluateApp("com.game", state(or, usage = under, now = t("2026-11-29T20:00"))).type)
    }

    @Test fun mostRestrictiveWins() {
        val short = Profile(id = 1, name = "Short", apps = setOf("com.game"), useSchedule = true, schedule = Schedule(ranges = listOf(TimeRange(9 * 60, 11 * 60))))
        val long = Profile(id = 2, name = "Long", apps = setOf("com.game"), useSchedule = true, schedule = Schedule(ranges = listOf(TimeRange(9 * 60, 15 * 60))))
        val d = engine.evaluateApp("com.game", state(short, long))
        assertEquals(2L, d.profileId)
        assertEquals(2, d.matches.size)
    }

    @Test fun pausedAndDisabledProfilesDontBlock() {
        val p = Profile(id = 1, name = "P", apps = setOf("com.game"))
        assertEquals(DecisionType.BLOCK, engine.evaluateApp("com.game", state(p)).type)
        assertEquals(DecisionType.ALLOW, engine.evaluateApp("com.game", state(p.copy(enabled = false))).type)
        assertEquals(DecisionType.ALLOW, engine.evaluateApp("com.game", state(p.copy(pausedUntil = sunday10 + 1000))).type)
    }

    @Test fun quickBlockExpires() {
        val qb = QuickBlock(startedAt = sunday10, endsAt = sunday10 + 25 * 60_000L, apps = setOf("com.game"))
        val d = engine.evaluateApp("com.game", state(qb = qb))
        assertEquals(BlockReason.QUICK_BLOCK, d.reason)
        assertEquals(DecisionType.ALLOW, engine.evaluateApp("com.game", state(qb = qb, now = sunday10 + 26 * 60_000L)).type)
    }

    @Test fun websites() {
        val p = Profile(id = 1, name = "Web", websites = listOf("youtube.com/shorts", "reddit.com", "keyword:casino"))
        val st = state(p)
        assertEquals(DecisionType.BLOCK, engine.evaluateUrl("com.android.chrome", "https://m.youtube.com/shorts/abc", st).type)
        assertEquals(DecisionType.ALLOW, engine.evaluateUrl("com.android.chrome", "youtube.com/watch?v=1", st).type)
        assertEquals(DecisionType.BLOCK, engine.evaluateUrl("com.android.chrome", "old.reddit.com/r/x", st).type)
        assertEquals(DecisionType.ALLOW, engine.evaluateUrl("com.android.chrome", "notreddit.com", st).type)
        assertEquals(DecisionType.BLOCK, engine.evaluateUrl("com.android.chrome", "bestcasino.example", st).type)
        assertEquals(DecisionType.ALLOW, engine.evaluateUrl("com.android.chrome", "search term with spaces", st).type)
    }

    @Test fun adultFilterWithExceptions() {
        val st = state().copy(adultFilter = AdultFilter(setOf("badsite.com"), listOf("porn"), listOf("pornhub-research.edu")))
        assertEquals(DecisionType.BLOCK, engine.evaluateUrl("com.android.chrome", "www.badsite.com/x", st).type)
        assertEquals(DecisionType.BLOCK, engine.evaluateUrl("com.android.chrome", "freeporn.example", st).type)
        assertEquals(DecisionType.ALLOW, engine.evaluateUrl("com.android.chrome", "pornhub-research.edu/a", st).type)
    }

    @Test fun adultFilterPagesSearchesAndTlds() {
        val f = AdultFilter(setOf("sex.com", "xxx"), com.avi.mikud.enforcement.AdultDomains.KEYWORDS, listOf("example.org/health"),
            com.avi.mikud.enforcement.AdultDomains.PATH_KEYWORDS, blockUnsupportedBrowsers = true)
        val st = state().copy(adultFilter = f, allBrowsers = setOf("com.odd.browser"), supportedBrowsers = setOf("com.android.chrome"))
        val b = { u: String -> engine.evaluateUrl("com.android.chrome", u, st).type }
        // Every page and subdomain of a listed site.
        assertEquals(DecisionType.BLOCK, b("https://sex.com/real-gay"))
        assertEquals(DecisionType.BLOCK, b("m.sex.com/videos/123"))
        // Adult TLD.
        assertEquals(DecisionType.BLOCK, b("anything.xxx"))
        // Adult pages / searches on general sites, incl. URL-encoded Hebrew.
        assertEquals(DecisionType.BLOCK, b("reddit.com/r/gonewild"))
        assertEquals(DecisionType.BLOCK, b("google.com/search?q=free+porn+videos"))
        assertEquals(DecisionType.BLOCK, b("google.com/search?q=%D7%A4%D7%95%D7%A8%D7%A0%D7%95"))
        assertEquals(DecisionType.BLOCK, b("example.com/watch/hot-milf-video"))
        // Health / education pages stay open.
        assertEquals(DecisionType.ALLOW, b("en.wikipedia.org/wiki/Sex_education"))
        assertEquals(DecisionType.ALLOW, b("who.int/health-topics/sexual-health"))
        assertEquals(DecisionType.ALLOW, b("essex.ac.uk/courses"))
        assertEquals(DecisionType.ALLOW, b("google.com/search?q=weather"))
        // Exceptions win.
        assertEquals(DecisionType.ALLOW, b("example.org/health/nude-sunbathing-risks"))
        // Unreadable browsers are blocked when asked.
        assertEquals(DecisionType.BLOCK, engine.evaluateUnsupportedBrowser("com.odd.browser", st).type)
        assertEquals(DecisionType.ALLOW, engine.evaluateUnsupportedBrowser("com.android.chrome", st).type)
    }

    @Test fun strictRelease() {
        val until = sunday10 + 3_600_000L
        val pin = StrictState(active = true, startedAt = sunday10, until = until, methods = setOf(UnlockMethod.TIMER, UnlockMethod.PIN))
        assertEquals(DecisionType.REQUIRE_APPROVAL, engine.evaluateStrictRelease(state(strict = pin), 0, true).type)
        assertEquals(DecisionType.ALLOW, engine.evaluateStrictRelease(state(strict = pin, now = until), 0, true).type)

        val charger = pin.copy(methods = setOf(UnlockMethod.CHARGER))
        assertEquals(DecisionType.BLOCK, engine.evaluateStrictRelease(state(strict = charger), 0, true).type)
        assertEquals(DecisionType.ALLOW, engine.evaluateStrictRelease(state(strict = charger, charging = true), 0, true).type)

        val cd = pin.copy(methods = setOf(UnlockMethod.COOLDOWN), releaseRequestedAt = sunday10)
        val wait = engine.evaluateStrictRelease(state(strict = cd, now = sunday10 + 1000), 60_000, true)
        assertEquals(DecisionType.REQUIRE_COOLDOWN, wait.type)
        assertEquals(sunday10 + 60_000, wait.until)
        assertEquals(DecisionType.ALLOW, engine.evaluateStrictRelease(state(strict = cd, now = sunday10 + 60_000), 60_000, true).type)

        val ended = pin.copy(methods = setOf(UnlockMethod.PROFILES_ENDED))
        assertEquals(DecisionType.ALLOW, engine.evaluateStrictRelease(state(strict = ended), 0, false).type)
    }

    @Test fun strictGuardsAndStricterEdits() {
        val p = Profile(id = 1, name = "P", apps = setOf("a", "b"), usageLimit = UsageLimit(30))
        val strict = StrictState(active = true, until = sunday10 + 1000)
        val st = state(p, strict = strict)
        assertNotNull(engine.guard(BlockingEngine.Action.PAUSE, st, p))
        assertNull(engine.guard(BlockingEngine.Action.PAUSE, state(p), p))
        assertTrue(engine.isStricterOrEqual(p, p.copy(apps = setOf("a", "b", "c"))))
        assertTrue(engine.isStricterOrEqual(p, p.copy(usageLimit = UsageLimit(20))))
        assertFalse(engine.isStricterOrEqual(p, p.copy(apps = setOf("a"))))
        assertFalse(engine.isStricterOrEqual(p, p.copy(usageLimit = UsageLimit(40))))
        assertFalse(engine.isStricterOrEqual(p, p.copy(usageLimit = null)))
        assertFalse(engine.isStricterOrEqual(p, p.copy(enabled = false)))
        // Profile lock
        val locked = p.copy(lockedUntil = sunday10 + 1000)
        assertNotNull(engine.guard(BlockingEngine.Action.DELETE_PROFILE, state(locked), locked))
    }
}
