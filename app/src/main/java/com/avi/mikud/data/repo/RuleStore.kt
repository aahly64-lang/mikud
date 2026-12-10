package com.avi.mikud.data.repo

import com.avi.mikud.data.prefs.StateStore
import com.avi.mikud.data.system.AppsRepository
import com.avi.mikud.data.system.DeviceState
import com.avi.mikud.data.system.PermissionChecker
import com.avi.mikud.data.system.UsageRepository
import com.avi.mikud.domain.engine.AdultFilter
import com.avi.mikud.domain.engine.BlockingEngine
import com.avi.mikud.domain.engine.CalendarSpec
import com.avi.mikud.domain.engine.EngineState
import com.avi.mikud.domain.engine.withFamilyRelease
import com.avi.mikud.domain.model.AppSettings
import com.avi.mikud.domain.model.PomodoroRun
import com.avi.mikud.domain.model.Profile
import com.avi.mikud.domain.model.QuickBlock
import com.avi.mikud.domain.model.StrictState
import com.avi.mikud.enforcement.AdultDomains
import com.avi.mikud.enforcement.BrowserSupport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.DayOfWeek
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton

data class RulesSnapshot(
    val profiles: List<Profile> = emptyList(),
    val quickBlock: QuickBlock? = null,
    val strict: StrictState = StrictState(),
    val pomodoro: PomodoroRun? = null,
    val settings: AppSettings = AppSettings(),
    val loaded: Boolean = false,
    val context: com.avi.mikud.domain.model.DeviceContext = com.avi.mikud.domain.model.DeviceContext(),
    /** Child phone: the parent's rules. */
    val parentPolicy: com.avi.mikud.domain.model.ParentPolicy? = null,
    /** The user's own rules ("אני" tab). */
    val selfPolicy: com.avi.mikud.domain.model.ParentPolicy = com.avi.mikud.data.prefs.SELF_DEFAULT,
) {
    /** The user locked themselves ("אני" → lock now). */
    fun selfLocked(now: Long) = now < selfPolicy.lockUntil
    /**
     * The phone is fully open – nothing blocks: the parent pressed "open" (or gave free time / approved a request) and
     * didn't lock, or the family password / a trusted person's code was entered on this phone. Same rule as [BlockingEngine.isOpen].
     */
    fun isOpen(now: Long = System.currentTimeMillis()): Boolean {
        if (now < settings.protectionUnlockedUntil) return true // the password on this phone beats everything, even a lock
        if (!supervised || now < parentPolicy!!.lockUntil) return false // "locked" beats free time
        return parentPolicy.releaseAll || now < parentPolicy.freeUntil || now < settings.familyReleaseUntil
    }
    /** The parent pressed "release everything" (and didn't lock since): even Mikud's own settings guard is off. */
    fun releasedAll(now: Long = System.currentTimeMillis()) = supervised && parentPolicy!!.releaseAll && now >= parentPolicy.lockUntil
    /** Network filter / no internet wanted by the parent (child phone) or by the user (never while the phone is open). */
    val netFilterWanted get() = !isOpen() && ((supervised && (parentPolicy!!.netFilter || parentPolicy.internetOff)) || selfPolicy.netFilter || selfPolicy.internetOff)
    val internetOff get() = !isOpen() && ((supervised && parentPolicy!!.internetOff) || selfPolicy.internetOff)
    val blockClockChange get() = !isOpen() && ((supervised && parentPolicy!!.blockClockChange) || selfPolicy.blockClockChange)

    val supervised get() = settings.familyRole == "child" && parentPolicy != null
    /** A child's phone in a family: its own local profiles / quick block / timer never block it. */
    val childPhone get() = settings.familyRole == "child"
    /** The adult filter is on – by the user, or by the parent on a supervised phone. */
    val adultOn get() = settings.adultFilter || (supervised && parentPolicy?.adultFilter == true)
}

/**
 * Keeps an always-up-to-date in-memory snapshot of all rules so the accessibility service can decide
 * synchronously and quickly, and builds [EngineState] for the [BlockingEngine].
 */
@Singleton
class RuleStore @Inject constructor(
    @dagger.hilt.android.qualifiers.ApplicationContext private val context: android.content.Context,
    profiles: ProfileRepository,
    private val store: StateStore,
    private val apps: AppsRepository,
    private val usage: UsageRepository,
    private val device: DeviceState,
    private val perms: PermissionChecker,
    private val tracker: com.avi.mikud.data.system.ContextTracker,
) {
    val engine = BlockingEngine()
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val snapshot: StateFlow<RulesSnapshot> = combine(
        profiles.profiles, store.quickBlock, store.strict, store.pomodoroRun, store.settings,
    ) { p, q, s, pr, st -> RulesSnapshot(p, q, s, pr, st, true) }
        .combine(tracker.state) { snap, c -> snap.copy(context = c) }
        .combine(store.parentPolicy) { snap, pp -> snap.copy(parentPolicy = pp) }
        .combine(store.selfPolicy) { snap, sp -> snap.copy(selfPolicy = sp) }
        .stateIn(scope, SharingStarted.Eagerly, RulesSnapshot())

    init {
        // Sense location / Wi-Fi only while some profile is limited to places or networks.
        scope.launch { profiles.profiles.collect { runCatching { tracker.configure(it) } } }
    }

    suspend fun awaitLoaded(): RulesSnapshot = kotlinx.coroutines.flow.flow { snapshot.collect { if (it.loaded) emit(it) } }.first()

    fun calendar(settings: AppSettings) = CalendarSpec(
        zone = ZoneId.systemDefault(),
        dayStartMinute = settings.dayStartMinute,
        weekStart = if (settings.weekStartsSunday) DayOfWeek.SUNDAY else DayOfWeek.MONDAY,
    )

    @Volatile private var adultCache: Pair<AppSettings?, AdultFilter?> = null to null

    private fun adultFilter(s0: AppSettings, forced: Boolean): AdultFilter? {
        val s = if (forced && !s0.adultFilter) s0.copy(adultFilter = true) else s0
        if (!s.adultFilter) return null
        val c = adultCache
        if (c.first?.adultExceptions == s.adultExceptions && c.first?.adultCustomDomains == s.adultCustomDomains &&
            c.first?.adultBlockUnsupportedBrowsers == s.adultBlockUnsupportedBrowsers && c.first?.adultFilter == true && c.second != null) return c.second
        val base = AdultDomains.all(context)
        val custom = s.adultCustomDomains.map { com.avi.mikud.domain.engine.WebRules.normalizeRule(it) }.filter { it.isNotEmpty() }
        val f = AdultFilter(if (custom.isEmpty()) base else base + custom, AdultDomains.KEYWORDS, s.adultExceptions,
            AdultDomains.PATH_KEYWORDS, s.adultBlockUnsupportedBrowsers)
        adultCache = s to f
        return f
    }

    fun engineState(now: Long = System.currentTimeMillis(), snap: RulesSnapshot = snapshot.value, withPermissions: Boolean = false): EngineState {
        val cal = calendar(snap.settings)
        usage.calendar = cal
        usage.ignored = apps.protectedPackages
        return EngineState(
            now = now,
            calendar = cal,
            context = snap.context,
            // Profiles were removed from the app (1.6): old ones never block. On a child's phone only the parent's rules count.
            profiles = emptyList(),
            quickBlock = if (snap.childPhone) null else snap.quickBlock,
            pomodoro = if (snap.childPhone) null else snap.pomodoro,
            strict = snap.strict,
            charging = device.isCharging(),
            protectedPackages = apps.protectedPackages,
            essentialApps = snap.settings.essentialApps,
            categoryOf = apps::categoryOf,
            usage = usage.source,
            enforcementAvailable = if (withPermissions) perms.accessibility() else true,
            adultFilter = adultFilter(snap.settings, snap.adultOn),
            parent = parentState(now, snap, cal),
            purchaseProtection = snap.settings.purchaseProtection || (snap.supervised && snap.parentPolicy?.purchaseProtection == true) || snap.selfPolicy.purchaseProtection,
            self = selfState(now, snap, cal),
            supportedBrowsers = BrowserSupport.URL_BAR_IDS.keys,
            allBrowsers = apps.browsers,
        ).withFamilyRelease(snap.settings.protectionUnlockedUntil)
    }

    @Volatile private var shabbatCache: Pair<Long, Long?> = 0L to null

    private fun shabbatUntil(now: Long, cal: CalendarSpec): Long? {
        val c = shabbatCache
        if (now / 60_000 == c.first) return c.second
        val v = runCatching { com.avi.mikud.domain.engine.Shabbat.lockedUntil(now, cal.zone, com.avi.mikud.data.system.JewishHolidays::isYomTov) }.getOrNull()
        shabbatCache = now / 60_000 to v
        return v
    }

    /** Friday, Saturday or Yom Tov (for the free-day limit). */
    private fun freeDay(now: Long, cal: CalendarSpec): Boolean {
        val d = com.avi.mikud.domain.engine.Periods.logicalDate(now, cal)
        if (d.dayOfWeek == DayOfWeek.FRIDAY || d.dayOfWeek == DayOfWeek.SATURDAY) return true
        return runCatching { com.avi.mikud.data.system.JewishHolidays.isYomTov(d) }.getOrDefault(false)
    }

    private fun parentState(now: Long, snap: RulesSnapshot, cal: CalendarSpec): com.avi.mikud.domain.engine.ParentState? {
        if (!snap.supervised) return null
        val p = snap.parentPolicy!!
        val shabbat = if (!p.shabbat) null else shabbatUntil(now, cal)
        val unapproved = if (p.newAppsSince <= 0) emptySet() else apps.installedAfter(p.newAppsSince) - p.approvedApps
        return com.avi.mikud.domain.engine.ParentState(p, snap.settings.familyReleaseUntil, shabbat, unapproved,
            com.avi.mikud.domain.engine.Periods.logicalDate(now, cal).toString(), freeDay = p.freeDayLimitMin > 0 && freeDay(now, cal))
    }

    private fun selfState(now: Long, snap: RulesSnapshot, cal: CalendarSpec): com.avi.mikud.domain.engine.ParentState? {
        val p = snap.selfPolicy
        val shabbat = if (!p.shabbat) null else shabbatUntil(now, cal)
        return com.avi.mikud.domain.engine.ParentState(p, 0, shabbat, emptySet(),
            com.avi.mikud.domain.engine.Periods.logicalDate(now, cal).toString(), freeDay = p.freeDayLimitMin > 0 && freeDay(now, cal))
    }

    /** This phone is supervised by a parent (parent mode, child side). */
    fun childMode(): Boolean = snapshot.value.settings.familyRole == "child"

    /** Block protection is in force: on, something is blocking, and no trusted approval window is open. */
    fun protectionActive(now: Long = System.currentTimeMillis()): Boolean {
        val snap = snapshot.value
        if (!snap.loaded || now < snap.settings.protectionUnlockedUntil || snap.releasedAll(now)) return false
        // A supervised child's phone is always protected; only the parent (backup password / email code) opens it.
        if (snap.settings.familyRole == "child") return true
        if (snap.selfLocked(now)) return true
        if (!snap.settings.blockProtection) return false
        return anythingBlocking(engineState(now, snap))
    }

    /** True if anything (quick block, pomodoro work, any profile) is blocking right now. */
    fun anythingBlocking(st: EngineState): Boolean {
        if (st.quickBlock?.let { engine.quickBlockActive(it, st.now) } == true) return true
        if (engine.pomodoroPhase(st) != null) return true
        return st.profiles.any { engine.isProfileBlocking(it, st) }
    }
}
