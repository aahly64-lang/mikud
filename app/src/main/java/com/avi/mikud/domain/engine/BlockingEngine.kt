package com.avi.mikud.domain.engine

import com.avi.mikud.domain.model.AppCategory
import com.avi.mikud.domain.model.Combine
import com.avi.mikud.domain.model.ContentRule
import com.avi.mikud.domain.model.LimitPeriod
import com.avi.mikud.domain.model.ListMode
import com.avi.mikud.domain.model.PomodoroPhaseType
import com.avi.mikud.domain.model.PomodoroRun
import com.avi.mikud.domain.model.Profile
import com.avi.mikud.domain.model.QuickBlock
import com.avi.mikud.domain.model.StrictLock
import com.avi.mikud.domain.model.StrictState
import com.avi.mikud.domain.model.UnlockMethod

/** Usage numbers the engine needs. Implemented with UsageStatsManager on the device and fakes in tests. */
interface UsageSource {
    /** Foreground time per package in the period that contains now. */
    fun usageMs(period: LimitPeriod): Map<String, Long>
    /** Number of launches per package in the period that contains now. */
    fun opens(period: LimitPeriod): Map<String, Int>
}

object EmptyUsage : UsageSource {
    override fun usageMs(period: LimitPeriod) = emptyMap<String, Long>()
    override fun opens(period: LimitPeriod) = emptyMap<String, Int>()
}

/** Everything the engine knows about the world at one moment. Pure data – no Android types. */
data class EngineState(
    val now: Long,
    val purchaseProtection: Boolean = false,
    /** Current location / Wi-Fi, for profiles limited to places. */
    val context: com.avi.mikud.domain.model.DeviceContext = com.avi.mikud.domain.model.DeviceContext(),
    val calendar: CalendarSpec = CalendarSpec(),
    val profiles: List<Profile> = emptyList(),
    val quickBlock: QuickBlock? = null,
    val pomodoro: PomodoroRun? = null,
    val strict: StrictState = StrictState(),
    val charging: Boolean = false,
    /** Packages that must never be blocked (launcher, dialer, system UI, this app, keyboards...). */
    val protectedPackages: Set<String> = emptySet(),
    /** User-chosen essential apps, always allowed (phone, SMS, maps, bank, 2FA...). */
    val essentialApps: Set<String> = emptySet(),
    val categoryOf: (String) -> AppCategory = { AppCategory.OTHER },
    val usage: UsageSource = EmptyUsage,
    /** False when the enforcement layer can't run (missing accessibility permission etc). */
    val enforcementAvailable: Boolean = true,
    /** Adult-content filter (domains + keywords), null = off. */
    val adultFilter: AdultFilter? = null,
    /** Browsers whose address bar can be read. */
    val supportedBrowsers: Set<String> = emptySet(),
    /** All packages that are browsers. */
    val allBrowsers: Set<String> = emptySet(),
    /** Minutes before a budget runs out at which WARN is returned. */
    val warnBeforeMs: Long = 2 * 60_000L,
    /** Supervised child: the parent's rules (null = not supervised). */
    val parent: ParentState? = null,
    /** The user's own rules ("אני" tab), same shape as the parent's. */
    val self: ParentState? = null,
    /**
     * The phone is fully open (parent pressed "open", approved free time, or the family / trusted password was entered):
     * NOTHING blocks – no rule of the parent, of the user, Shabbat, limits, sites, filters or purchases.
     */
    val open: Boolean = false,
)

data class AdultFilter(
    val domains: Set<String>,
    /** Matched against the host name. */
    val keywords: List<String>,
    val exceptions: List<String>,
    /** Matched against the decoded path + query (pages and searches on otherwise normal sites). */
    val pathKeywords: List<String> = emptyList(),
    /** Also block browsers whose address bar Mikud can't read. */
    val blockUnsupportedBrowsers: Boolean = false,
) {
    /** Returns what matched, or null. Checks the host and every parent domain (incl. adult TLDs like .xxx). */
    fun hit(url: WebRules.ParsedUrl): String? {
        if (WebRules.firstMatch(exceptions, url) != null) return null
        var h = url.host
        while (h.isNotEmpty()) {
            if (h in domains) return url.host
            val i = h.indexOf('.')
            if (i < 0) break
            h = h.substring(i + 1)
        }
        keywords.firstOrNull { url.host.contains(it) }?.let { return url.host }
        if (pathKeywords.isNotEmpty() && url.path.length > 1) {
            val text = normalizeText(url.path)
            pathKeywords.firstOrNull { k -> text.contains(k) }?.let { return url.host + " (" + it.trim() + ")" }
        }
        return null
    }

    companion object {
        /** Decodes %xx / '+' and turns every run of non letters/digits into one space, padded with spaces. */
        fun normalizeText(raw: String): String {
            val decoded = runCatching { java.net.URLDecoder.decode(raw.replace("+", "%20"), "UTF-8") }.getOrDefault(raw)
            return " " + decoded.lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim() + " "
        }
    }
}

/** Until [until] the phone is fully open: nothing at all blocks (see [EngineState.open]). */
fun EngineState.withFamilyRelease(until: Long): EngineState =
    if (now < until) copy(open = true, profiles = emptyList(), quickBlock = null, pomodoro = null) else this

class BlockingEngine {
    companion object {
        val PARENT_REASONS = setOf(BlockReason.PARENT_LOCK, BlockReason.PARENT_SCHEDULE, BlockReason.PARENT_LIMIT,
            BlockReason.PARENT_APP, BlockReason.PARENT_NEW_APP, BlockReason.SHABBAT)
        val SELF_REASONS = setOf(BlockReason.SELF_LOCK, BlockReason.SELF_SCHEDULE, BlockReason.SELF_LIMIT, BlockReason.SELF_APP)

        /** The user's own rule, labelled as such (Shabbat stays Shabbat). */
        fun selfReason(r: BlockReason) = when (r) {
            BlockReason.PARENT_LOCK -> BlockReason.SELF_LOCK
            BlockReason.PARENT_SCHEDULE -> BlockReason.SELF_SCHEDULE
            BlockReason.PARENT_LIMIT -> BlockReason.SELF_LIMIT
            BlockReason.PARENT_APP, BlockReason.PARENT_NEW_APP -> BlockReason.SELF_APP
            else -> r
        }

        /** Apps that are also used as websites. */
        val APP_SITES = mapOf(
            "com.google.android.youtube" to listOf("youtube.com", "youtu.be", "youtube-nocookie.com"),
            "com.google.android.apps.youtube.music" to listOf("music.youtube.com"),
            "com.zhiliaoapp.musically" to listOf("tiktok.com"),
            "com.ss.android.ugc.trill" to listOf("tiktok.com"),
            "com.instagram.android" to listOf("instagram.com"),
            "com.facebook.katana" to listOf("facebook.com", "fb.com"),
            "com.snapchat.android" to listOf("snapchat.com"),
            "com.twitter.android" to listOf("twitter.com", "x.com"),
            "com.reddit.frontpage" to listOf("reddit.com"),
            "com.netflix.mediaclient" to listOf("netflix.com"),
            "tv.twitch.android.app" to listOf("twitch.tv"),
            "com.roblox.client" to listOf("roblox.com"),
        )
    }

    /**
     * The phone is fully open: nothing blocks at all. Set by the parent's "open" / free time / an approved request,
     * or by the family / trusted password on this phone ([EngineState.open]).
     */
    fun isOpen(st: EngineState): Boolean =
        st.open || st.parent?.let { p -> st.now >= p.policy.lockUntil && (p.policy.releaseAll || st.now < p.policy.freeUntil || st.now < p.requestFreeUntil) } == true

    // ---------------------------------------------------------------- apps

    fun evaluateApp(pkg: String, st: EngineState): Decision {
        if (isOpen(st)) return Decision.ALLOW
        if (pkg in st.protectedPackages) return Decision.ALLOW
        val essential = pkg in st.essentialApps
        val matches = mutableListOf<Match>()
        var warn: Decision? = null

        st.quickBlock?.let { qb ->
            if (quickBlockActive(qb, st.now) && !essential && targets(qb.mode, qb.apps, qb.categories, pkg, st)) {
                matches += Match(BlockReason.QUICK_BLOCK, null, null, qb.endsAt)
            }
        }

        pomodoroPhase(st)?.let { phase ->
            val cfg = st.pomodoro!!.config
            val blocking = phase.type == PomodoroPhaseType.WORK || cfg.blockDuringBreaks
            if (blocking && !essential && targets(ListMode.BLOCKLIST, cfg.blockedApps, cfg.blockedCategories, pkg, st)) {
                matches += Match(BlockReason.POMODORO, null, null, phase.endsAt)
            }
        }

        if (!essential) {
            for (p in st.profiles) {
                if (!p.enabled || p.pausedUntil > st.now) continue
                if (!targets(p.mode, p.apps, p.categories, pkg, st)) continue
                val r = profileStatus(p, pkg, st)
                if (r.match != null) matches += r.match
                else if (r.warnRemainingMs != null && (warn == null || r.warnRemainingMs < (warn.remainingMs ?: Long.MAX_VALUE))) {
                    warn = Decision(DecisionType.WARN, BlockReason.USAGE_LIMIT, p.id, p.name, remainingMs = r.warnRemainingMs)
                }
            }
        }

        ParentRules.match(pkg, essential, st)?.let { matches += it }
        ParentRules.match(pkg, essential, st, st.self)?.let { matches += it.copy(reason = selfReason(it.reason)) }
        if (matches.isEmpty() && !essential) {
            for ((ps, reason) in listOf(st.parent to BlockReason.PARENT_LIMIT, st.self to BlockReason.SELF_LIMIT)) {
                ps ?: continue
                val left = ParentRules.remainingMs(st, ps)
                val w = warn
                if (left != null && left in 1..st.warnBeforeMs && (w == null || left < (w.remainingMs ?: Long.MAX_VALUE)))
                    warn = Decision(DecisionType.WARN, reason, remainingMs = left)
            }
        }

        if (matches.isEmpty()) return warn ?: Decision.ALLOW
        return blockDecision(matches, st)
    }

    /** Whether this profile currently blocks *something* (used for "active profiles" on the home screen). */
    fun isProfileBlocking(p: Profile, st: EngineState): Boolean {
        if (!p.enabled || p.pausedUntil > st.now) return false
        return profileStatus(p, null, st).match != null
    }

    /** When a currently-blocking profile stops blocking (null = no end). */
    fun profileUntil(p: Profile, st: EngineState): Long? = profileStatus(p, null, st).match?.until

    // ---------------------------------------------------------------- websites

    fun evaluateUrl(browserPkg: String, rawUrl: String, st: EngineState): Decision {
        if (isOpen(st)) return Decision.ALLOW
        if (browserPkg in st.essentialApps) return Decision.ALLOW
        val url = WebRules.parse(rawUrl) ?: return Decision.ALLOW
        val matches = mutableListOf<Match>()
        st.quickBlock?.let { qb ->
            if (quickBlockActive(qb, st.now)) {
                WebRules.firstMatch(qb.websites, url)?.let { matches += Match(BlockReason.WEBSITE, null, null, qb.endsAt, it) }
            }
        }
        for (p in st.profiles) {
            if (!p.enabled || p.pausedUntil > st.now || p.websites.isEmpty()) continue
            val rule = WebRules.firstMatch(p.websites, url) ?: continue
            val m = profileStatus(p, null, st).match ?: continue
            matches += m.copy(reason = BlockReason.WEBSITE, detail = rule)
        }
        st.adultFilter?.hit(url)?.let { matches += Match(BlockReason.ADULT_CONTENT, null, null, null, it) }
        st.parent?.policy?.blockedSites?.takeIf { it.isNotEmpty() }?.let { sites ->
            WebRules.firstMatch(sites, url)?.let { matches += Match(BlockReason.PARENT_APP, null, null, null, it) }
        }
        st.self?.policy?.blockedSites?.takeIf { it.isNotEmpty() }?.let { sites ->
            WebRules.firstMatch(sites, url)?.let { matches += Match(BlockReason.SELF_APP, null, null, null, it) }
        }
        // A blocked app stays blocked when opened as a website (youtube.com in the browser instead of the YouTube app).
        APP_SITES.forEach { (pkg, sites) ->
            if (WebRules.firstMatch(sites, url) != null) {
                val d = evaluateApp(pkg, st)
                if (d.type == DecisionType.BLOCK) matches += d.matches.ifEmpty { listOf(Match(d.reason, d.profileId, d.profileName, d.until)) }
            }
        }
        if (matches.isEmpty()) return Decision.ALLOW
        return blockDecision(matches, st)
    }

    /** Browsers without address-bar support are blocked while any website rule is active, if the profile asks for it. */
    fun evaluateUnsupportedBrowser(pkg: String, st: EngineState): Decision {
        if (isOpen(st)) return Decision.ALLOW
        if (pkg !in st.allBrowsers || pkg in st.supportedBrowsers || pkg in st.essentialApps || pkg in st.protectedPackages) return Decision.ALLOW
        val matches = st.profiles.filter { it.enabled && it.pausedUntil <= st.now && it.blockUnsupportedBrowsers && it.websites.isNotEmpty() }
            .mapNotNull { p -> profileStatus(p, null, st).match?.copy(reason = BlockReason.UNSUPPORTED_BROWSER) }
            .toMutableList()
        if (st.adultFilter?.blockUnsupportedBrowsers == true) matches += Match(BlockReason.UNSUPPORTED_BROWSER, null, null, null, "adult")
        if (matches.isEmpty()) return Decision.ALLOW
        return blockDecision(matches, st)
    }

    // ---------------------------------------------------------------- purchases

    /** The Google Play purchase window is closed while purchase protection is on. */
    fun evaluatePurchase(st: EngineState): Decision {
        if (isOpen(st)) return Decision.ALLOW
        if (!st.purchaseProtection) return Decision.ALLOW
        val type = if (st.enforcementAvailable) DecisionType.BLOCK else DecisionType.ENFORCEMENT_UNAVAILABLE
        return Decision(type, BlockReason.PURCHASE, nextAction = NextAction.NONE, matches = listOf(Match(BlockReason.PURCHASE, null, null, null)))
    }

    // ---------------------------------------------------------------- in-app content

    fun evaluateContent(pkg: String, rule: ContentRule, st: EngineState): Decision {
        if (isOpen(st)) return Decision.ALLOW
        val matches = st.profiles.filter { it.enabled && it.pausedUntil <= st.now && rule in it.contentRules }
            .mapNotNull { p -> profileStatus(p, null, st).match?.copy(reason = BlockReason.CONTENT_RULE, detail = rule.name) }
            .toMutableList()
        listOfNotNull(st.parent?.policy, st.self?.policy).forEach { p ->
            if ((rule == ContentRule.YOUTUBE_SHORTS && p.blockShorts) || (rule == ContentRule.INSTAGRAM_REELS && p.blockReels))
                matches += Match(BlockReason.CONTENT_RULE, null, null, null, rule.name)
        }
        if (matches.isEmpty()) return Decision.ALLOW
        return blockDecision(matches, st)
    }

    // ---------------------------------------------------------------- strict mode / unlock

    fun strictActive(s: StrictState, now: Long): Boolean = s.active && (s.until == null || now < s.until)

    /**
     * Can the user release Strict Mode right now?
     * ALLOW = yes. REQUIRE_COOLDOWN = start / wait for cooldown. REQUIRE_APPROVAL = PIN needed.
     * BLOCK = not before [Decision.until].
     */
    fun evaluateStrictRelease(st: EngineState, cooldownMs: Long, anythingBlocking: Boolean): Decision {
        val s = st.strict
        if (!strictActive(s, st.now)) return Decision.ALLOW
        if (UnlockMethod.CHARGER in s.methods && st.charging) return Decision.ALLOW
        if (UnlockMethod.PROFILES_ENDED in s.methods && !anythingBlocking) return Decision.ALLOW
        if (UnlockMethod.COOLDOWN in s.methods) {
            if (s.releaseRequestedAt > 0) {
                val ready = s.releaseRequestedAt + cooldownMs
                return if (st.now >= ready) Decision.ALLOW
                else Decision(DecisionType.REQUIRE_COOLDOWN, BlockReason.STRICT_MODE, until = ready, nextAction = NextAction.WAIT)
            }
            return Decision(DecisionType.REQUIRE_COOLDOWN, BlockReason.STRICT_MODE, until = null, nextAction = NextAction.REQUEST_UNLOCK)
        }
        if (UnlockMethod.PIN in s.methods) return Decision(DecisionType.REQUIRE_APPROVAL, BlockReason.STRICT_MODE, nextAction = NextAction.REQUEST_UNLOCK)
        return Decision(DecisionType.BLOCK, BlockReason.STRICT_MODE, until = s.until, nextAction = if (s.until != null) NextAction.WAIT else NextAction.CANNOT_UNLOCK)
    }

    /** Actions that Strict Mode / a profile lock can forbid. */
    enum class Action { EDIT_PROFILE_WEAKER, DELETE_PROFILE, DISABLE_PROFILE, PAUSE, STOP_OR_SHORTEN, ADD_EXCEPTION, RESET_BUDGET, CHANGE_PROTECTED_SETTINGS, IMPORT_BACKUP }

    /** Returns null if allowed, or the reason it isn't. */
    fun guard(action: Action, st: EngineState, profile: Profile? = null): BlockReason? {
        if (profile != null && profileLocked(profile, st)) {
            if (action in setOf(Action.EDIT_PROFILE_WEAKER, Action.DELETE_PROFILE, Action.DISABLE_PROFILE, Action.PAUSE)) return BlockReason.STRICT_MODE
        }
        val s = st.strict
        if (!strictActive(s, st.now)) return null
        val lock = when (action) {
            Action.EDIT_PROFILE_WEAKER -> StrictLock.NO_PROFILE_EDIT
            Action.DELETE_PROFILE -> StrictLock.NO_PROFILE_DELETE
            Action.DISABLE_PROFILE -> StrictLock.NO_PROFILE_EDIT
            Action.PAUSE -> StrictLock.NO_PAUSE
            Action.STOP_OR_SHORTEN -> StrictLock.NO_SHORTEN
            Action.ADD_EXCEPTION -> StrictLock.NO_EXCEPTIONS
            Action.RESET_BUDGET -> StrictLock.NO_BUDGET_RESET
            Action.CHANGE_PROTECTED_SETTINGS -> StrictLock.PROTECT_SETTINGS
            Action.IMPORT_BACKUP -> StrictLock.PROTECT_SETTINGS
        }
        if (action == Action.DELETE_PROFILE && profile != null && !isProfileBlocking(profile, st) && StrictLock.NO_PROFILE_EDIT !in s.locks) return null
        return if (lock in s.locks) BlockReason.STRICT_MODE else null
    }

    fun profileLocked(p: Profile, st: EngineState): Boolean =
        p.lockedUntil > st.now || (p.lockUntilCharging && !st.charging)

    /**
     * True if [new] blocks at least as much as [old]. Used to allow "stricter only" edits while locked.
     */
    fun isStricterOrEqual(old: Profile, new: Profile): Boolean {
        if (old.enabled && !new.enabled) return false
        if (old.mode != new.mode) return false
        when (old.mode) {
            ListMode.BLOCKLIST -> {
                if (!new.apps.containsAll(old.apps)) return false
                if (!new.categories.containsAll(old.categories)) return false
            }
            ListMode.ALLOWLIST -> {
                if (!old.apps.containsAll(new.apps)) return false
                if (!old.categories.containsAll(new.categories)) return false
            }
        }
        if (!new.websites.containsAll(old.websites)) return false
        if (!new.contentRules.containsAll(old.contentRules)) return false
        if (old.useSchedule != new.useSchedule || old.schedule != new.schedule) return false
        if (old.combine != new.combine) return false
        if (!limitStricter(old.usageLimit?.minutes, new.usageLimit?.minutes) || old.usageLimit?.period != new.usageLimit?.period && old.usageLimit != null) return false
        if (!limitStricter(old.openLimit?.opens, new.openLimit?.opens) || old.openLimit?.period != new.openLimit?.period && old.openLimit != null) return false
        if (old.blockNotifications && !new.blockNotifications) return false
        if (old.blockUnsupportedBrowsers && !new.blockUnsupportedBrowsers) return false
        return true
    }

    private fun limitStricter(old: Int?, new: Int?): Boolean = when {
        old == null -> new == null
        new == null -> false
        else -> new <= old
    }

    // ---------------------------------------------------------------- pomodoro

    fun pomodoroPhase(st: EngineState): com.avi.mikud.domain.model.PomodoroPhase? =
        st.pomodoro?.let { Pomodoro.phaseAt(it, st.now) }

    // ---------------------------------------------------------------- internals

    fun quickBlockActive(qb: QuickBlock, now: Long) = qb.endsAt == null || now < qb.endsAt

    private fun targets(mode: ListMode, apps: Set<String>, cats: Set<AppCategory>, pkg: String, st: EngineState): Boolean {
        val listed = pkg in apps || (cats.isNotEmpty() && st.categoryOf(pkg) in cats)
        return when (mode) {
            ListMode.BLOCKLIST -> listed
            // Allowlist never blocks system apps; essential apps are filtered earlier.
            ListMode.ALLOWLIST -> !listed && st.categoryOf(pkg) != AppCategory.SYSTEM
        }
    }

    private data class ProfileResult(val match: Match?, val warnRemainingMs: Long?)

    /**
     * Evaluates a profile's conditions. [pkg] is the app being opened (for per-app budgets), or null
     * to evaluate the profile as a whole (shared budgets).
     */
    private fun profileStatus(p: Profile, pkg: String?, st: EngineState): ProfileResult {
        val zone = st.calendar.zone
        val hasLimits = p.usageLimit != null || p.openLimit != null
        val inSchedule = p.useSchedule && ScheduleMath.isActive(p.schedule, st.now, zone)
        val scheduleUntil = if (inSchedule) ScheduleMath.activeUntil(p.schedule, st.now, zone) else null

        var limitHit: Match? = null
        var warnMs: Long? = null
        if (hasLimits) {
            val targetsAll = targetPackages(p, st)
            p.usageLimit?.let { ul ->
                val usage = st.usage.usageMs(ul.period)
                val used = if (ul.perApp && pkg != null) usage[pkg] ?: 0L
                else if (ul.perApp) targetsAll(usage.keys).maxOfOrNull { usage[it] ?: 0L } ?: 0L
                else targetsAll(usage.keys).sumOf { usage[it] ?: 0L }
                val budget = ul.minutes * 60_000L
                if (used >= budget) {
                    limitHit = Match(BlockReason.USAGE_LIMIT, p.id, p.name, Periods.end(ul.period, st.now, st.calendar), "${ul.minutes}m/${ul.period}")
                } else if (budget - used <= st.warnBeforeMs) warnMs = budget - used
            }
            if (limitHit == null) p.openLimit?.let { ol ->
                val opens = st.usage.opens(ol.period)
                val count = if (pkg != null) opens[pkg] ?: 0 else targetsAll(opens.keys).maxOfOrNull { opens[it] ?: 0 } ?: 0
                // The launch being evaluated has already been counted, so block only when exceeding.
                if (count > ol.opens) {
                    limitHit = Match(BlockReason.OPEN_LIMIT, p.id, p.name, Periods.end(ol.period, st.now, st.calendar), "${ol.opens}/${ol.period}")
                }
            }
        }

        val match: Match? = when {
            !p.useSchedule && !hasLimits -> Match(BlockReason.ALWAYS_ON, p.id, p.name, null)
            p.useSchedule && !hasLimits -> if (inSchedule) Match(BlockReason.SCHEDULE, p.id, p.name, scheduleUntil) else null
            !p.useSchedule -> limitHit
            p.combine == Combine.AND -> if (inSchedule && limitHit != null) limitHit!!.copy(until = minUntil(scheduleUntil, limitHit!!.until)) else null
            else -> when {
                inSchedule && limitHit != null -> limitHit!!.copy(until = maxUntil(scheduleUntil, limitHit!!.until))
                inSchedule -> Match(BlockReason.SCHEDULE, p.id, p.name, scheduleUntil)
                else -> limitHit
            }
        }
        val warnApplies = match == null && warnMs != null && (!p.useSchedule || p.combine == Combine.OR || inSchedule)
        // Place / Wi-Fi is a gate on top of everything else: outside it the profile simply doesn't apply.
        if (!WhereMath.applies(p, st.context, st.now)) return ProfileResult(null, null)
        return ProfileResult(match, if (warnApplies) warnMs else null)
    }

    private fun targetPackages(p: Profile, st: EngineState): (Collection<String>) -> List<String> = { all ->
        all.filter { it !in st.protectedPackages && it !in st.essentialApps && targets(p.mode, p.apps, p.categories, it, st) }
    }

    private fun blockDecision(matches: List<Match>, st: EngineState): Decision {
        // The most restrictive rule (latest end, null = no end) is shown as the primary reason.
        val primary = matches.maxWith(compareBy<Match> { it.until ?: Long.MAX_VALUE })
        val strict = strictActive(st.strict, st.now)
        val next = when {
            primary.reason in PARENT_REASONS -> NextAction.ASK_PARENT
            primary.reason in SELF_REASONS -> NextAction.NONE
            strict -> NextAction.REQUEST_UNLOCK
            primary.reason == BlockReason.USAGE_LIMIT || primary.reason == BlockReason.OPEN_LIMIT -> NextAction.WAIT
            primary.reason == BlockReason.ADULT_CONTENT || primary.reason == BlockReason.PURCHASE -> NextAction.NONE
            else -> NextAction.STOP_OR_PAUSE
        }
        val type = if (st.enforcementAvailable) DecisionType.BLOCK else DecisionType.ENFORCEMENT_UNAVAILABLE
        return Decision(type, primary.reason, primary.profileId, primary.profileName, primary.until, next, matches)
    }

    private fun minUntil(a: Long?, b: Long?): Long? = when { a == null -> b; b == null -> a; else -> minOf(a, b) }
    private fun maxUntil(a: Long?, b: Long?): Long? = if (a == null || b == null) null else maxOf(a, b)
}

object WhereMath {
    /** A location older than this is treated as unknown. */
    const val MAX_AGE_MS = 45 * 60_000L

    fun distanceM(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val r = 6_371_000.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = Math.sin(dLat / 2).let { it * it } +
            Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2)) * Math.sin(dLon / 2).let { it * it }
        return 2 * r * Math.asin(Math.sqrt(a.coerceIn(0.0, 1.0)))
    }

    fun normalizeSsid(s: String?): String? =
        s?.trim()?.removeSurrounding("\"")?.takeIf { it.isNotEmpty() && it != "<unknown ssid>" }

    /** True when the phone is at one of the profile's places or on one of its Wi-Fi networks. */
    fun isThere(p: com.avi.mikud.domain.model.Profile, c: com.avi.mikud.domain.model.DeviceContext, now: Long): Boolean {
        val ssid = normalizeSsid(c.wifiSsid)
        if (ssid != null && p.wifiNetworks.any { normalizeSsid(it).equals(ssid, ignoreCase = true) }) return true
        val lat = c.lat ?: return false
        val lon = c.lon ?: return false
        if (now - c.locationTime > MAX_AGE_MS) return false
        val slack = c.accuracyM.coerceAtMost(100f)
        return p.places.any { distanceM(lat, lon, it.lat, it.lon) <= it.radiusM + slack }
    }

    /** No places/networks = applies everywhere. */
    fun applies(p: com.avi.mikud.domain.model.Profile, c: com.avi.mikud.domain.model.DeviceContext, now: Long): Boolean {
        if (p.places.isEmpty() && p.wifiNetworks.isEmpty()) return true
        val there = isThere(p, c, now)
        return if (p.whereMode == com.avi.mikud.domain.model.WhereMode.AT) there else !there
    }
}
