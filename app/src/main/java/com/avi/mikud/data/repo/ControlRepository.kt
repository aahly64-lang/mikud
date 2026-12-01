package com.avi.mikud.data.repo

import com.avi.mikud.data.db.AuditEntity
import com.avi.mikud.data.db.FocusSessionEntity
import com.avi.mikud.data.db.FocusDao
import com.avi.mikud.data.db.MiscDao
import com.avi.mikud.data.prefs.StateStore
import com.avi.mikud.domain.engine.BlockingEngine
import com.avi.mikud.domain.engine.BlockingEngine.Action
import com.avi.mikud.domain.engine.DecisionType
import com.avi.mikud.domain.engine.Periods
import com.avi.mikud.domain.engine.Pomodoro
import com.avi.mikud.domain.model.LimitPeriod
import com.avi.mikud.domain.model.ListMode
import com.avi.mikud.domain.model.PauseLog
import com.avi.mikud.domain.model.PomodoroConfig
import com.avi.mikud.domain.model.PomodoroRun
import com.avi.mikud.domain.model.Profile
import com.avi.mikud.domain.model.QuickBlock
import com.avi.mikud.domain.model.QuickPreset
import com.avi.mikud.domain.model.StrictState
import com.avi.mikud.domain.model.UnlockMethod
import com.avi.mikud.domain.security.PinHasher
import com.avi.mikud.work.Scheduler
import kotlinx.coroutines.flow.first
import javax.inject.Inject
import javax.inject.Singleton

/** Result of a user action that might be forbidden by Strict Mode, a profile lock or a cooldown. */
sealed interface ActionResult {
    data object Done : ActionResult
    /** Forbidden while strict mode / lock is active. */
    data class Locked(val until: Long?) : ActionResult
    /** A cooldown was started or is running; can be completed at [readyAt]. */
    data class Cooldown(val readyAt: Long) : ActionResult
    data class Error(val message: String) : ActionResult
}

/**
 * All user-initiated changes to blocking state go through here, so the rules of Strict Mode,
 * profile locks, pause limits and cooldowns are enforced in one place and logged.
 */
@Singleton
class ControlRepository @Inject constructor(
    private val rules: RuleStore,
    private val profiles: ProfileRepository,
    private val store: StateStore,
    private val misc: MiscDao,
    private val focus: FocusDao,
    private val scheduler: Scheduler,
) {
    private val engine: BlockingEngine get() = rules.engine

    private suspend fun log(type: String, msg: String) = misc.log(AuditEntity(ts = System.currentTimeMillis(), type = type, message = msg))

    private fun st() = rules.engineState()

    private fun lockedResult(): ActionResult.Locked = ActionResult.Locked(rules.snapshot.value.strict.until)

    /** Shown when block protection refuses a step; the UI offers the trusted-person release. */
    private val protectedResult = ActionResult.Error("protected")

    fun protectionActive() = rules.protectionActive()

    /** This profile is blocking right now and block protection is on. */
    private fun profileProtected(p: Profile): Boolean {
        if (!rules.protectionActive()) return false
        return engine.isProfileBlocking(p, st())
    }

    /** A trusted person's one-time answer opens a 15-minute window in which blocks can be changed. */
    suspend fun unlockProtection(answer: String): ActionResult {
        if (!consumeTrustAnswer(answer)) return ActionResult.Error("pin_wrong")
        val until = System.currentTimeMillis() + 15 * 60_000L
        store.updateSettings { it.copy(protectionUnlockedUntil = until) }
        log("PROTECTION", "released by trusted person")
        return ActionResult.Done
    }

    suspend fun setBlockProtection(on: Boolean): ActionResult {
        if (!on && rules.protectionActive()) return protectedResult
        store.updateSettings { it.copy(blockProtection = on) }
        log("PROTECTION", if (on) "on" else "off")
        return ActionResult.Done
    }

    // ------------------------------------------------------------ profiles

    suspend fun saveProfile(p: Profile): ActionResult {
        val old = if (p.id != 0L) profiles.get(p.id) else null
        if (old != null && !engine.isStricterOrEqual(old, p)) {
            if (profileProtected(old)) return protectedResult
            if (engine.guard(Action.EDIT_PROFILE_WEAKER, st(), old) != null) return lockedResult()
        }
        profiles.save(p)
        log("PROFILE", if (old == null) "created" else "edited")
        scheduler.reschedule()
        return ActionResult.Done
    }

    suspend fun deleteProfile(p: Profile): ActionResult {
        if (profileProtected(p)) return protectedResult
        if (engine.guard(Action.DELETE_PROFILE, st(), p) != null) return lockedResult()
        profiles.delete(p.id)
        log("PROFILE", "deleted")
        scheduler.reschedule()
        return ActionResult.Done
    }

    suspend fun setEnabled(p: Profile, enabled: Boolean): ActionResult {
        if (!enabled && profileProtected(p)) return protectedResult
        if (!enabled && engine.guard(Action.DISABLE_PROFILE, st(), p) != null) return lockedResult()
        profiles.save(p.copy(enabled = enabled))
        scheduler.reschedule()
        return ActionResult.Done
    }

    suspend fun duplicate(p: Profile): Long = profiles.save(p.copy(id = 0, name = p.name + " (2)", lockedUntil = 0, pausedUntil = 0, createdAt = 0))

    suspend fun lockProfile(p: Profile, until: Long, untilCharging: Boolean) {
        profiles.save(p.copy(lockedUntil = maxOf(p.lockedUntil, until), lockUntilCharging = p.lockUntilCharging || untilCharging))
        log("LOCK", "profile locked")
    }

    /** Pause a profile for [minutes] (or until the end of day when minutes = -1). Respects daily pause limits. */
    suspend fun pauseProfile(p: Profile, minutes: Int): ActionResult {
        if (profileProtected(p)) return protectedResult
        if (engine.guard(Action.PAUSE, st(), p) != null) return lockedResult()
        val settings = store.settingsNow()
        val now = System.currentTimeMillis()
        val cal = rules.calendar(settings)
        val today = Periods.logicalDate(now, cal).toString()
        val log0 = store.pauseLog.first()
        val logToday = if (log0.date == today) log0 else PauseLog(today)
        val until = if (minutes < 0) Periods.end(LimitPeriod.DAY, now, cal) else now + minutes * 60_000L
        val dur = until - now
        if (settings.maxPausesPerDay > 0 && logToday.count >= settings.maxPausesPerDay) return ActionResult.Error("pause_limit")
        if (settings.maxPauseMinutesPerDay > 0 && logToday.totalMs + dur > settings.maxPauseMinutesPerDay * 60_000L && minutes >= 0) return ActionResult.Error("pause_minutes")
        store.setPauseLog(logToday.copy(count = logToday.count + 1, totalMs = logToday.totalMs + dur))
        profiles.save(p.copy(pausedUntil = until))
        log("PAUSE", "profile paused ${dur / 60000}m")
        scheduler.reschedule()
        return ActionResult.Done
    }

    suspend fun resumeProfile(p: Profile) {
        profiles.save(p.copy(pausedUntil = 0))
        scheduler.reschedule()
    }

    // ------------------------------------------------------------ quick block

    suspend fun startQuickBlock(preset: QuickPreset) {
        val now = System.currentTimeMillis()
        val cur = rules.snapshot.value.quickBlock?.takeIf { engine.quickBlockActive(it, now) }
        val newEnd = if (preset.minutes <= 0) null else now + preset.minutes * 60_000L
        // Starting again while active can only extend / add, never shorten.
        val end = if (cur == null) newEnd else when {
            cur.endsAt == null || newEnd == null -> null
            else -> maxOf(cur.endsAt, newEnd)
        }
        val qb = when {
            cur == null -> QuickBlock(now, end, preset.apps, preset.categories, preset.websites.distinct(), preset.mode)
            // Allowlist is the strictest: switching to it is fine, but its allowed list can't grow while running.
            cur.mode == ListMode.ALLOWLIST -> cur.copy(endsAt = end, websites = (cur.websites + preset.websites).distinct())
            preset.mode == ListMode.ALLOWLIST -> QuickBlock(cur.startedAt, end, preset.apps, preset.categories, (cur.websites + preset.websites).distinct(), ListMode.ALLOWLIST)
            else -> cur.copy(endsAt = end, apps = cur.apps + preset.apps, categories = cur.categories + preset.categories,
                websites = (cur.websites + preset.websites).distinct())
        }
        store.setQuickBlock(qb)
        store.setQuickPreset(preset)
        log("QUICK", "started ${preset.minutes}m")
        scheduler.reschedule()
    }

    /** Extending a running quick block is always allowed. */
    suspend fun extendQuickBlock(minutes: Int) {
        val qb = rules.snapshot.value.quickBlock ?: return
        val base = maxOf(qb.endsAt ?: return, System.currentTimeMillis())
        store.setQuickBlock(qb.copy(endsAt = base + minutes * 60_000L))
        scheduler.reschedule()
    }

    /**
     * Stop the quick block. With [confirmCooldown] = false the first call starts a cooldown (if
     * configured); after it has elapsed, call again with true.
     */
    suspend fun stopQuickBlock(confirmCooldown: Boolean): ActionResult {
        val qb = rules.snapshot.value.quickBlock ?: return ActionResult.Done
        if (rules.protectionActive() && engine.quickBlockActive(qb, System.currentTimeMillis())) return protectedResult
        if (engine.guard(Action.STOP_OR_SHORTEN, st()) != null) return lockedResult()
        val settings = store.settingsNow()
        val now = System.currentTimeMillis()
        if (settings.cooldownForStop && settings.cooldownSeconds > 0) {
            val req = store.getString("qb_stop_req")?.toLongOrNull()
            val ready = req?.plus(settings.cooldownSeconds * 1000L)
            if (req == null || ready == null || now - req > settings.cooldownSeconds * 1000L + 10 * 60_000L) {
                store.putString("qb_stop_req", now.toString())
                return ActionResult.Cooldown(now + settings.cooldownSeconds * 1000L)
            }
            if (now < ready || !confirmCooldown) return ActionResult.Cooldown(ready)
        }
        store.putString("qb_stop_req", null)
        store.setQuickBlock(null)
        focus.insert(FocusSessionEntity(startedAt = qb.startedAt, endedAt = now, workMinutes = ((now - qb.startedAt) / 60_000).toInt(), kind = "QUICK_BLOCK"))
        log("QUICK", "stopped early")
        scheduler.reschedule()
        return ActionResult.Done
    }

    suspend fun cancelStopRequest() = store.putString("qb_stop_req", null)

    // ------------------------------------------------------------ strict mode

    suspend fun startStrict(state: StrictState) {
        val cur = rules.snapshot.value.strict
        val now = System.currentTimeMillis()
        val merged = if (engine.strictActive(cur, now)) {
            // Already active: only allow making it stricter (later end, same or fewer methods).
            cur.copy(
                until = if (cur.until == null || state.until == null) null else maxOf(cur.until, state.until),
                locks = cur.locks + state.locks,
            )
        } else state.copy(active = true, startedAt = now, releaseRequestedAt = 0)
        store.setStrict(merged)
        log("STRICT", "started")
        scheduler.reschedule()
    }

    /**
     * Try to release strict mode. [pin] is used when the PIN method is enabled.
     * Returns Done when released.
     */
    suspend fun releaseStrict(pin: String?): ActionResult {
        val snap = rules.snapshot.value
        val st = rules.engineState(snap = snap)
        val settings = snap.settings
        val cooldownMs = settings.cooldownSeconds * 1000L
        var d = engine.evaluateStrictRelease(st, cooldownMs, rules.anythingBlocking(st))
        if (d.type == DecisionType.REQUIRE_APPROVAL || (d.type != DecisionType.ALLOW && pin != null && UnlockMethod.PIN in snap.strict.methods)) {
            if (pin == null) return ActionResult.Error("pin_required")
            when (val r = verifyPin(pin)) {
                PinResult.OK -> d = d.copy(type = DecisionType.ALLOW)
                PinResult.WRONG -> return ActionResult.Error("pin_wrong")
                is PinResult.LOCKED -> return ActionResult.Error("pin_locked:${r.until}")
                PinResult.NO_PIN -> return ActionResult.Error("pin_missing")
            }
        }
        when (d.type) {
            DecisionType.ALLOW -> {
                store.setStrict(StrictState())
                log("STRICT", "released")
                scheduler.reschedule()
                return ActionResult.Done
            }
            DecisionType.REQUIRE_COOLDOWN -> {
                if (snap.strict.releaseRequestedAt == 0L) {
                    val now = System.currentTimeMillis()
                    store.setStrict(snap.strict.copy(releaseRequestedAt = now))
                    log("STRICT", "release requested")
                    return ActionResult.Cooldown(now + cooldownMs)
                }
                return ActionResult.Cooldown(d.until ?: (snap.strict.releaseRequestedAt + cooldownMs))
            }
            else -> return ActionResult.Locked(d.until)
        }
    }

    suspend fun cancelStrictRelease() {
        val s = rules.snapshot.value.strict
        if (s.releaseRequestedAt != 0L) store.setStrict(s.copy(releaseRequestedAt = 0))
    }

    // ------------------------------------------------------------ PIN

    sealed interface PinResult {
        data object OK : PinResult
        data object WRONG : PinResult
        data object NO_PIN : PinResult
        data class LOCKED(val until: Long) : PinResult
    }

    suspend fun verifyPin(pin: String): PinResult {
        // A one-time answer from the trusted person works wherever the PIN is asked.
        if (consumeTrustAnswer(pin)) { store.setPinFailures(0, 0); log("PIN", "trusted"); return PinResult.OK }
        val hash = store.pinHash() ?: return PinResult.NO_PIN
        val (fails, lockUntil) = store.pinFailures()
        val now = System.currentTimeMillis()
        if (lockUntil > now) return PinResult.LOCKED(lockUntil)
        return if (PinHasher.verify(pin, hash)) {
            store.setPinFailures(0, 0); log("PIN", "ok"); PinResult.OK
        } else {
            val n = fails + 1
            val lo = PinHasher.lockoutMs(n)
            store.setPinFailures(n, if (lo > 0) now + lo else 0)
            log("PIN", "wrong")
            if (lo > 0) PinResult.LOCKED(now + lo) else PinResult.WRONG
        }
    }

    /** Setting or changing the PIN is not allowed while strict mode protects settings. */
    /** Null when allowed: no PIN is set, or [pin] is correct. Otherwise the error to show. */
    suspend fun pinGate(pin: String?): ActionResult? {
        if (rules.protectionActive()) return protectedResult
        if (store.pinHash() == null) return null
        return when (val r = verifyPin(pin ?: "")) {
            PinResult.OK, PinResult.NO_PIN -> null
            PinResult.WRONG -> ActionResult.Error("pin_wrong")
            is PinResult.LOCKED -> ActionResult.Error("pin_locked:${r.until}")
        }
    }

    suspend fun hasPin(): Boolean = store.pinHash() != null

    // ------------------------------------------------------------ trusted person

    suspend fun trustEnabled(): Boolean = store.getSecret("trust") != null

    suspend fun trustName(): String = store.getString("trust_name").orEmpty()

    /**
     * Creates (or replaces) the shared secret and returns the pairing text for QR / WhatsApp.
     * Replacing an existing one ("pair again") revokes the old one, needs the PIN and is refused while a
     * protected block runs – otherwise losing the code on purpose would be a way out.
     */
    suspend fun setupTrust(pin: String?, name: String): Pair<ActionResult, String?> {
        if (trustEnabled()) pinGate(pin)?.let { return it to null }
        if (rules.protectionActive()) return protectedResult to null
        val secret = com.avi.mikud.domain.security.TrustCodes.newSecret()
        store.putSecret("trust", secret)
        store.putString("trust_challenge", null)
        store.putString("trust_name", name.trim().take(30))
        log("TRUST", "paired")
        return ActionResult.Done to com.avi.mikud.domain.security.TrustLinks.pairText(secret, name)
    }

    /** The message to send for an early release: the request with this pairing's id. Null without a trusted person. */
    suspend fun trustRequestMessage(challenge: String): String? {
        val secret = store.getSecret("trust") ?: return null
        return com.avi.mikud.domain.security.TrustLinks.requestText(secret, challenge)
    }

    /** Trusted-person side: who is asking, and the answer to send back. */
    sealed interface TrustAnswer {
        data class Ok(val name: String, val answer: String) : TrustAnswer
        data object NotARequest : TrustAnswer
        data object UnknownPerson : TrustAnswer
    }

    suspend fun answerRequest(text: String): TrustAnswer {
        val r = com.avi.mikud.domain.security.TrustLinks.parseRequest(text) ?: return TrustAnswer.NotARequest
        val who = trustedFor().firstOrNull { com.avi.mikud.domain.security.TrustLinks.pairId(it.second) == r.pairId }
            ?: return TrustAnswer.UnknownPerson
        return TrustAnswer.Ok(who.first, com.avi.mikud.domain.security.TrustCodes.answer(who.second, r.challenge))
    }

    suspend fun removeTrust(pin: String?): ActionResult {
        if (engine.guard(Action.CHANGE_PROTECTED_SETTINGS, st()) != null) return lockedResult()
        pinGate(pin)?.let { return it }
        store.putSecret("trust", null); store.putString("trust_challenge", null)
        log("TRUST", "removed")
        return ActionResult.Done
    }

    /** A new 6-digit request to send to the trusted person (valid for an hour, replaces the previous one). */
    suspend fun newTrustChallenge(): String {
        val c = com.avi.mikud.domain.security.TrustCodes.newChallenge()
        store.putString("trust_challenge", "$c:${System.currentTimeMillis()}")
        return c
    }

    suspend fun currentTrustChallenge(): String? {
        val (c, at) = store.getString("trust_challenge")?.split(':')?.takeIf { it.size == 2 } ?: return null
        return c.takeIf { System.currentTimeMillis() - (at.toLongOrNull() ?: 0) < com.avi.mikud.domain.security.TrustCodes.CHALLENGE_TTL_MS }
    }

    private suspend fun consumeTrustAnswer(code: String): Boolean {
        val secret = store.getSecret("trust") ?: return false
        val c = currentTrustChallenge() ?: return false
        if (com.avi.mikud.domain.security.TrustCodes.answer(secret, c) != code) return false
        store.putString("trust_challenge", null) // one use only
        return true
    }

    /** Trusted-person side: people who gave this phone their secret. Stored encrypted as "name|secret" lines. */
    suspend fun trustedFor(): List<Pair<String, String>> =
        store.getSecret("trusted_for")?.lines()?.mapNotNull { l -> l.split('|').takeIf { it.size == 2 }?.let { it[0] to it[1] } } ?: emptyList()

    /** Returns null when added, or "bad" (not a code) / "own" (this phone's own code – that would be a way out). */
    suspend fun addTrustedFor(name: String, secretInput: String): String? {
        val s = com.avi.mikud.domain.security.TrustCodes.normalizeSecret(secretInput) ?: return "bad"
        if (s == store.getSecret("trust")) return "own"
        val list = trustedFor().filter { it.second != s } + (name.replace('|', ' ').trim().ifEmpty { "?" } to s)
        store.putSecret("trusted_for", list.joinToString("\n") { "${it.first}|${it.second}" })
        log("TRUST", "trusted for someone")
        return null
    }

    suspend fun removeTrustedFor(secret: String) {
        val list = trustedFor().filter { it.second != secret }
        store.putSecret("trusted_for", list.takeIf { it.isNotEmpty() }?.joinToString("\n") { "${it.first}|${it.second}" })
    }

    /** Changing or removing an existing PIN needs the current one. */
    suspend fun setPin(pin: String?, currentPin: String? = null): ActionResult {
        if (engine.guard(Action.CHANGE_PROTECTED_SETTINGS, st()) != null) return lockedResult()
        pinGate(currentPin)?.let { return it }
        store.setPinHash(pin?.let { PinHasher.hash(it) })
        log("PIN", if (pin == null) "removed" else "set")
        return ActionResult.Done
    }

    // ------------------------------------------------------------ adult filter

    /** Turning the filter on is always allowed; turning it off needs the PIN (and is refused in strict mode). */
    suspend fun setAdultFilter(on: Boolean, pin: String?): ActionResult {
        val cur = store.settings.first()
        if (!on && cur.adultFilter) {
            if (engine.guard(Action.CHANGE_PROTECTED_SETTINGS, st()) != null) return lockedResult()
            pinGate(pin)?.let { return it }
        }
        store.updateSettings { it.copy(adultFilter = on) }
        log("ADULT_FILTER", if (on) "on" else "off")
        return ActionResult.Done
    }

    /** Purchase protection: on is always allowed, off needs the PIN (and is refused in strict mode). */
    suspend fun setPurchaseProtection(on: Boolean, pin: String?): ActionResult {
        val cur = store.settings.first()
        if (!on && cur.purchaseProtection) {
            if (engine.guard(Action.CHANGE_PROTECTED_SETTINGS, st()) != null) return lockedResult()
            pinGate(pin)?.let { return it }
        }
        store.updateSettings { it.copy(purchaseProtection = on) }
        log("PURCHASE_GUARD", if (on) "on" else "off")
        return ActionResult.Done
    }

    /** Stricter changes (more blocked domains, fewer exceptions, blocking unknown browsers) need nothing; looser ones need the PIN. */
    suspend fun setAdultOptions(custom: List<String>, exceptions: List<String>, blockUnsupported: Boolean, pin: String?): ActionResult {
        val cur = store.settings.first()
        val norm = { l: List<String> -> l.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.distinct() }
        val c = norm(custom); val e = norm(exceptions)
        val looser = !c.containsAll(norm(cur.adultCustomDomains)) || !norm(cur.adultExceptions).containsAll(e) ||
            (cur.adultBlockUnsupportedBrowsers && !blockUnsupported)
        if (looser && cur.adultFilter) {
            if (e.any { it !in norm(cur.adultExceptions) } && engine.guard(Action.ADD_EXCEPTION, st()) != null) return lockedResult()
            if (engine.guard(Action.CHANGE_PROTECTED_SETTINGS, st()) != null) return lockedResult()
            pinGate(pin)?.let { return it }
        }
        store.updateSettings { it.copy(adultCustomDomains = c, adultExceptions = e, adultBlockUnsupportedBrowsers = blockUnsupported) }
        log("ADULT_FILTER", "options")
        return ActionResult.Done
    }

    // ------------------------------------------------------------ pomodoro

    suspend fun startPomodoro(cfg: PomodoroConfig, startPhase: Int = 0) {
        store.setPomodoroConfig(cfg)
        store.setPomodoroRun(PomodoroRun(System.currentTimeMillis(), cfg, startPhase))
        log("POMODORO", "started")
        scheduler.reschedule()
    }

    suspend fun stopPomodoro(): ActionResult {
        val run = rules.snapshot.value.pomodoro ?: return ActionResult.Done
        val now = System.currentTimeMillis()
        val phase = Pomodoro.phaseAt(run, now)
        if (phase != null && rules.protectionActive()) return protectedResult
        if (phase != null && engine.guard(Action.STOP_OR_SHORTEN, st()) != null) return lockedResult()
        recordPomodoro(run, now)
        store.setPomodoroRun(null)
        scheduler.reschedule()
        return ActionResult.Done
    }

    suspend fun recordPomodoro(run: PomodoroRun, now: Long) {
        val done = Pomodoro.completedWork(run, now)
        if (done > 0) focus.insert(FocusSessionEntity(startedAt = run.startedAt, endedAt = now, workMinutes = done * run.config.workMin, kind = "POMODORO"))
    }
}
