package com.avi.mikud.enforcement

import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.avi.mikud.R
import com.avi.mikud.data.db.BlockEventEntity
import com.avi.mikud.data.db.EventDao
import com.avi.mikud.data.prefs.StateStore
import com.avi.mikud.data.repo.RuleStore
import com.avi.mikud.data.system.AppsRepository
import com.avi.mikud.data.system.UsageRepository
import com.avi.mikud.domain.engine.BlockReason
import com.avi.mikud.domain.engine.Decision
import com.avi.mikud.domain.engine.DecisionType
import com.avi.mikud.domain.model.ContentRule
import com.avi.mikud.work.Notifier
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * The enforcement layer. Listens to window changes (event-driven, no polling of foreground apps),
 * asks the [com.avi.mikud.domain.engine.BlockingEngine] for a decision and, when blocked, sends the
 * user home and shows the block screen.
 *
 * Only window/package names and the browser address bar are inspected. Text typed by the user,
 * passwords and message contents are never read or stored.
 */
@AndroidEntryPoint
class BlockAccessibilityService : AccessibilityService() {

    @Inject lateinit var rules: RuleStore
    @Inject lateinit var apps: AppsRepository
    @Inject lateinit var usage: UsageRepository
    @Inject lateinit var events: EventDao
    @Inject lateinit var store: StateStore
    @Inject lateinit var notifier: Notifier
    @Inject lateinit var family: com.avi.mikud.data.family.FamilyRepository
    @Inject lateinit var parentControl: ParentControl

    private val main = Handler(Looper.getMainLooper())
    private lateinit var workerThread: HandlerThread
    private lateinit var worker: Handler
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile private var foreground: String? = null
    @Volatile private var screenOn = true
    private var lastBlockPkg: String? = null
    private var lastBlockAt = 0L
    private val lastContentCheck = HashMap<String, Long>()
    private val lastWarn = HashMap<String, Long>()
    private val activityCache = HashMap<String, Boolean>()

    private var tickCount = 0
    private val tick = object : Runnable {
        override fun run() {
            tickCount++
            worker.post {
                // Don't trust only the last event: coming back from Recents, a widget or another app often
                // reports no activity class, so look at what is really on screen.
                resolveForeground()
                foreground?.let { pkg -> evaluateApp(pkg, fromTick = true) }
                checkVisibleWindows()
            }
            if (screenOn) main.postDelayed(this, TICK_MS)
        }
    }

    /** The app the user is looking at now, from the screen's windows (fallback: the last app Android resumed). */
    private fun currentApp(): String? {
        val ws = runCatching { windows }.getOrNull().orEmpty().filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
        val w = ws.firstOrNull { it.isActive || it.isFocused } ?: ws.firstOrNull()
        w?.let { runCatching { it.root }.getOrNull()?.packageName?.toString() }?.let { return it }
        return lastResumedApp()
    }

    private fun lastResumedApp(): String? = runCatching {
        val usm = getSystemService(USAGE_STATS_SERVICE) as android.app.usage.UsageStatsManager
        val end = System.currentTimeMillis()
        val ev = usm.queryEvents(end - 60_000, end)
        val e = android.app.usage.UsageEvents.Event()
        var last: String? = null
        while (ev.hasNextEvent()) {
            ev.getNextEvent(e)
            if (e.eventType == android.app.usage.UsageEvents.Event.ACTIVITY_RESUMED) last = e.packageName
        }
        last
    }.getOrNull()

    /** Updates [foreground] from the screen and checks the app if it changed. Runs on the worker thread. */
    private fun resolveForeground() {
        val p = currentApp() ?: return
        if (p == foreground) return
        foreground = p
        if (p == packageName) return
        usage.invalidate()
        evaluateApp(p, fromTick = false)
    }

    private var lastResolve = 0L
    private fun maybeResolveForeground() {
        val now = SystemClock.elapsedRealtime()
        if (now - lastResolve < 300) return
        lastResolve = now
        worker.postDelayed({ resolveForeground() }, 150)
    }

    private val heartbeat = object : Runnable {
        override fun run() {
            scope.launch { store.heartbeat(System.currentTimeMillis()) }
            main.postDelayed(this, 5 * 60_000L)
        }
    }

    private val packageReceiver = com.avi.mikud.work.PackageReceiver()

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) {
            when (i?.action) {
                Intent.ACTION_SCREEN_OFF -> { screenOn = false; main.removeCallbacks(tick) }
                Intent.ACTION_SCREEN_ON, Intent.ACTION_USER_PRESENT -> {
                    if (!screenOn) {
                        screenOn = true; main.removeCallbacks(tick); main.postDelayed(tick, 1000)
                        // A lock the parent pressed while the screen was off applies as soon as the phone is used.
                        if (rules.childMode()) scope.launch { parentControl.sync() }
                    }
                }
                Intent.ACTION_POWER_CONNECTED -> scope.launch {
                    // "Lock myself" ends when the phone is put on the charger.
                    val p = store.selfPolicyNow()
                    if (System.currentTimeMillis() < p.lockUntil) {
                        store.setSelfPolicy(p.copy(lockUntil = 0))
                        main.post { Toast.makeText(this@BlockAccessibilityService, getString(R.string.me_lock_ended_charger), Toast.LENGTH_LONG).show() }
                    }
                }
                ACTION_REEVALUATE -> foreground?.let { pkg -> worker.post { usage.invalidate(); evaluateApp(pkg, fromTick = true) } }
            }
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        workerThread = HandlerThread("mikud-enforce").also { it.start() }
        worker = Handler(workerThread.looper)
        scope.launch { apps.refresh(); store.heartbeat(System.currentTimeMillis()) }
        val f = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF); addAction(Intent.ACTION_SCREEN_ON); addAction(Intent.ACTION_USER_PRESENT)
            addAction(ACTION_REEVALUATE); addAction(Intent.ACTION_POWER_CONNECTED)
        }
        ContextCompat.registerReceiver(this, screenReceiver, f, ContextCompat.RECEIVER_NOT_EXPORTED)
        // PACKAGE_ADDED can't be received by a manifest receiver since Android 8, so listen here.
        val pf = IntentFilter().apply { addAction(Intent.ACTION_PACKAGE_ADDED); addAction(Intent.ACTION_PACKAGE_REMOVED); addDataScheme("package") }
        ContextCompat.registerReceiver(this, packageReceiver, pf, ContextCompat.RECEIVER_NOT_EXPORTED)
        main.postDelayed(tick, TICK_MS)
        main.post(heartbeat)
        // Parent mode (child phone): ask the server for the parent's rules about once a minute while the
        // screen is on (every 15 s while a release request is open).
        scope.launch {
            var last = 0L
            kotlinx.coroutines.delay(3_000)
            while (true) {
                if (rules.childMode()) {
                    val open = family.hasOpenRequest()
                    val now = SystemClock.elapsedRealtime()
                    if (open || (screenOn && now - last >= 14_000) || now - last >= 15 * 60_000) {
                        last = now
                        when (parentControl.sync()) {
                            "approved" -> notifier.post(com.avi.mikud.work.Notifier.CH_ALERTS, 21, getString(R.string.fam_approved_title), getString(R.string.fam_approved_body))
                            "denied" -> notifier.post(com.avi.mikud.work.Notifier.CH_ALERTS, 21, getString(R.string.fam_denied_title), null)
                        }
                    }
                }
                kotlinx.coroutines.delay(15_000)
            }
        }
        notifier.cancelServiceWarning()
        // The user's own rules changed ("אני" tab): check the app on screen and the network filter at once.
        scope.launch {
            store.selfPolicy.collect {
                requestReevaluate(this@BlockAccessibilityService)
                runCatching { parentControl.applyNetFilter() }
            }
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val e = event ?: return
        val pkg = e.packageName?.toString() ?: return
        when (e.eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
                val cls = e.className?.toString()
                if (PurchaseGuard.isPurchaseWindow(pkg, cls)) worker.post { checkPurchase(pkg) }
                maybeGuardEscape(pkg)
                if (isActivity(pkg, cls)) {
                    val changed = foreground != pkg
                    foreground = pkg
                    if (pkg == packageName) return
                    if (changed) usage.invalidate()
                    worker.post { evaluateApp(pkg, fromTick = false) }
                } else maybeResolveForeground()
                maybeCheckContent(pkg)
            }
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED -> {
                // An app drawing on screen that isn't the one we think is in front: find out who really is.
                if (pkg != foreground && pkg != packageName) maybeResolveForeground()
                maybeCheckContent(pkg); maybeGuardEscape(pkg)
            }
            AccessibilityEvent.TYPE_WINDOWS_CHANGED -> { maybeResolveForeground(); worker.post { checkVisibleWindows() } }
        }
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        instance = null
        main.removeCallbacksAndMessages(null)
        runCatching { unregisterReceiver(screenReceiver) }
        runCatching { unregisterReceiver(packageReceiver) }
        if (::workerThread.isInitialized) workerThread.quitSafely()
        scope.cancel()
        super.onDestroy()
    }

    /** Ignore dialogs, toasts, keyboards and other non-activity windows. */
    private fun isActivity(pkg: String, cls: String?): Boolean {
        if (cls == null) return false
        val key = "$pkg/$cls"
        synchronized(activityCache) { activityCache[key]?.let { return it } }
        val r = runCatching { packageManager.getActivityInfo(ComponentName(pkg, cls), 0); true }.getOrDefault(false)
        synchronized(activityCache) { if (activityCache.size > 500) activityCache.clear(); activityCache[key] = r }
        return r
    }

    // ------------------------------------------------------------ apps

    private fun evaluateApp(pkg: String, fromTick: Boolean) {
        if (pkg == packageName || pkg in apps.protectedPackages) return
        val snap = rules.snapshot.value
        if (!snap.loaded) return
        val st = rules.engineState(snap = snap)
        var d = rules.engine.evaluateApp(pkg, st)
        if (d.type == DecisionType.ALLOW) d = rules.engine.evaluateUnsupportedBrowser(pkg, st)
        when (d.type) {
            DecisionType.BLOCK -> main.post { block(pkg, d, KIND_APP) }
            DecisionType.WARN -> {
                val now = System.currentTimeMillis()
                if (!fromTick || now - (lastWarn[pkg] ?: 0) > 5 * 60_000L) {
                    if (now - (lastWarn[pkg] ?: 0) > 5 * 60_000L) {
                        lastWarn[pkg] = now
                        val mins = ((d.remainingMs ?: 0) / 60_000L).coerceAtLeast(1)
                        main.post { Toast.makeText(this, getString(R.string.warn_budget_left, apps.label(pkg), mins), Toast.LENGTH_LONG).show() }
                        notifier.budgetWarning(pkg, apps.label(pkg), mins)
                    }
                }
            }
            else -> {}
        }
    }

    // ------------------------------------------------------------ block protection: escape screens

    private var lastEscapeCheck = 0L

    private var pendingEscape: Runnable? = null

    private fun maybeGuardEscape(pkg: String) {
        if (pkg !in EscapeGuard.PACKAGES) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastEscapeCheck >= 400) {
            lastEscapeCheck = now
            worker.post { guardEscape(pkg) }
        }
        // Always also check once things settle: pages built in steps (Compose Settings) finish after the first events.
        pendingEscape?.let { worker.removeCallbacks(it) }
        val r = Runnable { guardEscape(pkg) }
        pendingEscape = r
        worker.postDelayed(r, 700)
    }

    /**
     * While a block runs (and block protection is on), leave Mikud's own pages in Settings – app info
     * (force stop, uninstall, clear data), its accessibility switch, device admin – and uninstall dialogs.
     */
    private fun guardEscape(pkg: String) {
        guardClock(pkg)
        if (!rules.protectionActive()) return
        // The active window's root can lag behind on Android 14; also look at every app window of this package.
        val roots = buildList {
            runCatching { rootInActiveWindow }.getOrNull()?.let { add(it) }
            runCatching { windows }.getOrNull().orEmpty().forEach { w ->
                if (w.type == AccessibilityWindowInfo.TYPE_APPLICATION) runCatching { w.root }.getOrNull()?.let { add(it) }
            }
        }.filter { it.packageName?.toString() == pkg }
        if (roots.isEmpty()) return
        val installer = EscapeGuard.isInstaller(pkg)
        val h = resources.displayMetrics.heightPixels
        val labels = EscapeGuard.labels(this)
        // Walk the tree ourselves: Compose-based Settings (Android 14 "SPA") may expose the name
        // as text or as content description, which findAccessibilityNodeInfosByText can miss.
        var hit = false
        var mentioned = false
        val stack = ArrayDeque<android.view.accessibility.AccessibilityNodeInfo>()
        roots.forEach { runCatching { it.refresh() }; stack.add(it) }
        var visited = 0
        val seenText = StringBuilder()
        val allText = StringBuilder()
        while (stack.isNotEmpty() && visited < 1500 && !hit) {
            val n = stack.removeLast(); visited++
            val txt = (n.text?.toString().orEmpty() + " " + n.contentDescription?.toString().orEmpty())
            if (com.avi.mikud.BuildConfig.DEBUG && txt.isNotBlank() && seenText.length < 600) {
                val r0 = android.graphics.Rect(); n.getBoundsInScreen(r0); seenText.append("[${txt.trim().take(24)}@${r0.top}]")
            }
            if (installer) allText.append(txt).append(' ')
            if (labels.any { txt.contains(it) }) {
                if (installer) mentioned = true else {
                    val r = android.graphics.Rect(); n.getBoundsInScreen(r)
                    // Mikud's own pages show its name in the header area (upper part; Android 14 app info puts it at ~43%).
                    if (r.top in 0 until (h * 0.6).toInt()) hit = true
                }
            }
            for (i in 0 until n.childCount) runCatching { n.getChild(i) }.getOrNull()?.let { stack.add(it) }
        }
        // Installer: only an uninstall of Mikud is closed; an update install goes through.
        if (installer && mentioned && EscapeGuard.isUninstallText(allText.toString())) hit = true
        android.util.Log.d("MikudGuard", "pkg=$pkg roots=${roots.size} visited=$visited hit=$hit h=$h labels=$labels $seenText")
        if (!hit) return
        main.post {
            performGlobalAction(if (installer) GLOBAL_ACTION_BACK else GLOBAL_ACTION_HOME)
            Toast.makeText(this, getString(R.string.protect_guard_toast), Toast.LENGTH_LONG).show()
        }
        scope.launch {
            events.insert(BlockEventEntity(ts = System.currentTimeMillis(), pkg = pkg, kind = "GUARD", reason = "PROTECTION", profileId = null))
            if (rules.childMode()) parentControl.report(if (installer) "uninstall_try" else "settings_try")
        }
    }

    private var lastClockGuard = 0L

    /** "Don't let the clock be changed": leave the phone's Date & time page. */
    private fun guardClock(pkg: String) {
        if (EscapeGuard.isInstaller(pkg) || !rules.snapshot.value.blockClockChange) return
        val roots = buildList {
            runCatching { rootInActiveWindow }.getOrNull()?.let { add(it) }
            runCatching { windows }.getOrNull().orEmpty().forEach { w ->
                if (w.type == AccessibilityWindowInfo.TYPE_APPLICATION) runCatching { w.root }.getOrNull()?.let { add(it) }
            }
        }.filter { it.packageName?.toString() == pkg }
        if (roots.isEmpty()) return
        val texts = ArrayList<Pair<String, Int>>()
        val stack = ArrayDeque<AccessibilityNodeInfo>()
        roots.forEach { stack.add(it) }
        var visited = 0
        while (stack.isNotEmpty() && visited < 800) {
            val n = stack.removeLast(); visited++
            val t = n.text?.toString().orEmpty()
            if (t.isNotBlank()) { val r = android.graphics.Rect(); n.getBoundsInScreen(r); texts += t to r.top }
            for (i in 0 until n.childCount) runCatching { n.getChild(i) }.getOrNull()?.let { stack.add(it) }
        }
        if (!EscapeGuard.isClockPage(texts, resources.displayMetrics.heightPixels)) return
        val now = SystemClock.elapsedRealtime()
        val first = now - lastClockGuard > 3000
        lastClockGuard = now
        main.post {
            performGlobalAction(GLOBAL_ACTION_HOME)
            if (first) Toast.makeText(this, getString(R.string.clock_guard_toast), Toast.LENGTH_LONG).show()
        }
        if (first && rules.childMode()) scope.launch { parentControl.report("settings_try") }
    }

    private fun checkPurchase(pkg: String) {
        val snap = rules.snapshot.value
        if (!snap.loaded) return
        val d = rules.engine.evaluatePurchase(rules.engineState(snap = snap))
        if (d.type == DecisionType.BLOCK) main.post {
            performGlobalAction(GLOBAL_ACTION_BACK)
            block(pkg, d, KIND_PURCHASE)
        }
    }

    /** Split-screen, freeform and picture-in-picture: also check app windows that are not focused. */
    private fun checkVisibleWindows() {
        val ws: List<AccessibilityWindowInfo> = runCatching { windows }.getOrNull() ?: return
        val seen = HashSet<String>()
        for (w in ws) {
            if (w.type != AccessibilityWindowInfo.TYPE_APPLICATION) continue
            val root = runCatching { w.root }.getOrNull() ?: continue
            val p = root.packageName?.toString()
            if (p != null && p != foreground && p != packageName && seen.add(p)) evaluateApp(p, fromTick = true)
        }
    }

    // ------------------------------------------------------------ websites and in-app content

    private fun maybeCheckContent(pkg: String) {
        val snap = rules.snapshot.value
        val browserIds = BrowserSupport.URL_BAR_IDS[pkg]
        val isYt = pkg == ContentDetectors.YOUTUBE_SHORTS.first
        val isIg = pkg == ContentDetectors.INSTAGRAM_REELS.first
        if (browserIds == null && !isYt && !isIg) return
        val pp = snap.parentPolicy?.takeIf { snap.supervised }
        val hasWeb = snap.adultOn || pp?.blockedSites?.isNotEmpty() == true || snap.profiles.any { it.enabled && it.websites.isNotEmpty() } || (snap.quickBlock?.websites?.isNotEmpty() == true)
        val hasContent = snap.profiles.any { it.enabled && it.contentRules.isNotEmpty() } || pp?.blockShorts == true || pp?.blockReels == true
        if (browserIds != null && !hasWeb) return
        if ((isYt || isIg) && !hasContent) return
        val now = SystemClock.elapsedRealtime()
        if (now - (lastContentCheck[pkg] ?: 0) < CONTENT_THROTTLE_MS) return
        lastContentCheck[pkg] = now
        worker.post {
            if (browserIds != null) checkUrl(pkg, browserIds)
            if (isYt) checkContentRule(pkg, ContentRule.YOUTUBE_SHORTS, ContentDetectors.YOUTUBE_SHORTS.second)
            if (isIg) checkContentRule(pkg, ContentRule.INSTAGRAM_REELS, ContentDetectors.INSTAGRAM_REELS.second)
        }
    }

    private fun checkUrl(pkg: String, ids: List<String>) {
        val root = runCatching { rootInActiveWindow }.getOrNull() ?: return
        if (root.packageName?.toString() != pkg) return
        var node: AccessibilityNodeInfo? = null
        for (id in ids) {
            node = runCatching { root.findAccessibilityNodeInfosByViewId(id) }.getOrNull()?.firstOrNull()
            if (node != null) break
        }
        val n = node ?: return
        if (n.isFocused) return // the user is typing in the address bar
        val text = n.text?.toString() ?: return
        val d = rules.engine.evaluateUrl(pkg, text, rules.engineState())
        if (d.type == DecisionType.BLOCK) {
            main.post {
                performGlobalAction(GLOBAL_ACTION_BACK)
                block(pkg, d, KIND_WEB)
            }
        }
    }

    private fun checkContentRule(pkg: String, rule: ContentRule, ids: List<String>) {
        val st = rules.engineState()
        val d = rules.engine.evaluateContent(pkg, rule, st)
        if (d.type != DecisionType.BLOCK) return
        val root = runCatching { rootInActiveWindow }.getOrNull() ?: return
        if (root.packageName?.toString() != pkg) return
        val found = ids.any { id ->
            runCatching { root.findAccessibilityNodeInfosByViewId(id) }.getOrNull()?.any { it.isVisibleToUser } == true
        }
        if (found) main.post {
            performGlobalAction(GLOBAL_ACTION_BACK)
            block(pkg, d, KIND_CONTENT)
        }
    }

    // ------------------------------------------------------------ blocking

    private fun block(pkg: String, d: Decision, kind: String) {
        val now = SystemClock.elapsedRealtime()
        if (pkg == lastBlockPkg && now - lastBlockAt < 1500 && BlockActivity.visible) return
        lastBlockPkg = pkg; lastBlockAt = now
        // Cover the app immediately. Pressing HOME first raced with the launch: the launcher could
        // land on top of the block screen. Closing the block screen goes to the launcher instead.
        BlockActivity.show(this, pkg, d, kind)
        scope.launch {
            events.insert(BlockEventEntity(ts = System.currentTimeMillis(), pkg = pkg, kind = kind, reason = d.reason.name, profileId = d.profileId))
            if (d.reason == BlockReason.USAGE_LIMIT) notifier.budgetEnded(pkg, apps.label(pkg))
        }
    }

    companion object {
        const val KIND_APP = "APP"
        const val KIND_WEB = "WEB"
        const val KIND_CONTENT = "CONTENT"
        const val KIND_PURCHASE = "PURCHASE"
        const val ACTION_REEVALUATE = "com.avi.mikud.REEVALUATE"
        private const val TICK_MS = 4_000L
        private const val CONTENT_THROTTLE_MS = 700L

        @Volatile var instance: BlockAccessibilityService? = null
            private set

        val isRunning: Boolean get() = instance != null

        /** The app on screen now (for the parent's status view). */
        val foregroundPackage: String? get() = instance?.foreground

        fun requestReevaluate(context: Context) {
            context.sendBroadcast(Intent(ACTION_REEVALUATE).setPackage(context.packageName))
        }
    }
}
