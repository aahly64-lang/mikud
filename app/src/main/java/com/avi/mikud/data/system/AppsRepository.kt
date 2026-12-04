package com.avi.mikud.data.system

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import android.net.Uri
import android.provider.Settings
import android.telecom.TelecomManager
import android.view.inputmethod.InputMethodManager
import androidx.core.graphics.drawable.toBitmap
import android.util.LruCache
import com.avi.mikud.data.db.CategoryOverrideEntity
import com.avi.mikud.data.db.MiscDao
import com.avi.mikud.domain.model.AppCategory
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

data class InstalledApp(
    val packageName: String,
    val label: String,
    val category: AppCategory,
    val isSystem: Boolean,
)

/**
 * Installed apps, categories and the set of packages that must never be blocked.
 * Package visibility: we declare <queries> for launcher / browser / dialer intents instead of
 * QUERY_ALL_PACKAGES, which is enough to list every app that has a launcher icon.
 */
@Singleton
class AppsRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val misc: MiscDao,
) {
    private val pm: PackageManager = context.packageManager
    private val _apps = MutableStateFlow<List<InstalledApp>>(emptyList())
    val apps: StateFlow<List<InstalledApp>> = _apps.asStateFlow()

    @Volatile private var overrides: Map<String, AppCategory> = emptyMap()
    @Volatile private var categoryCache: Map<String, AppCategory> = emptyMap()
    @Volatile var protectedPackages: Set<String> = setOf(context.packageName, "com.android.systemui")
        private set
    @Volatile var browsers: Set<String> = emptySet()
        private set

    private val iconCache = LruCache<String, Bitmap>(200)
    private val labelCache = HashMap<String, String>()

    suspend fun refresh() = withContext(Dispatchers.IO) {
        overrides = misc.overrides().associate { it.pkg to (runCatching { AppCategory.valueOf(it.category) }.getOrDefault(AppCategory.OTHER)) }
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val launchable = pm.queryIntentActivities(launcherIntent, 0).map { it.activityInfo.packageName }.toSet()
        browsers = pm.queryIntentActivities(Intent(Intent.ACTION_VIEW, Uri.parse("http://example.com")), PackageManager.MATCH_ALL)
            .map { it.activityInfo.packageName }.toSet()
        val list = launchable.filter { it != context.packageName }.mapNotNull { pkg ->
            val ai = runCatching { pm.getApplicationInfo(pkg, 0) }.getOrNull() ?: return@mapNotNull null
            val isSystem = (ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0 && (ai.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0
            val label = pm.getApplicationLabel(ai).toString()
            synchronized(labelCache) { labelCache[pkg] = label }
            InstalledApp(pkg, label, categorize(pkg, ai, isSystem), isSystem)
        }.sortedBy { it.label.lowercase() }
        categoryCache = list.associate { it.packageName to it.category }
        protectedPackages = computeProtected()
        _apps.value = list
    }

    fun categoryOf(pkg: String): AppCategory {
        overrides[pkg]?.let { return it }
        categoryCache[pkg]?.let { return it }
        val ai = runCatching { pm.getApplicationInfo(pkg, 0) }.getOrNull() ?: return AppCategory.OTHER
        val isSystem = (ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0 && (ai.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0
        return categorize(pkg, ai, isSystem)
    }

    suspend fun setCategory(pkg: String, cat: AppCategory?) {
        if (cat == null) misc.clearOverride(pkg) else misc.setOverride(CategoryOverrideEntity(pkg, cat.name))
        refresh()
    }

    fun label(pkg: String): String {
        synchronized(labelCache) { labelCache[pkg]?.let { return it } }
        val l = runCatching { pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString() }.getOrDefault(pkg)
        synchronized(labelCache) { labelCache[pkg] = l }
        return l
    }

    fun icon(pkg: String, sizePx: Int = 96): Bitmap? {
        iconCache.get(pkg)?.let { return it }
        val d: Drawable = runCatching { pm.getApplicationIcon(pkg) }.getOrNull() ?: return null
        val b = runCatching { d.toBitmap(sizePx, sizePx) }.getOrNull() ?: return null
        iconCache.put(pkg, b)
        return b
    }

    @Volatile private var installCache: Triple<Long, List<InstalledApp>, Set<String>>? = null

    /** Launchable apps first installed after [since] (for "new apps need the parent's OK"). */
    fun installedAfter(since: Long): Set<String> {
        val list = _apps.value
        installCache?.let { (s, l, r) -> if (s == since && l === list) return r }
        val r = list.filter { !it.isSystem && it.packageName !in protectedPackages }.filter { a ->
            val t = runCatching { pm.getPackageInfo(a.packageName, 0).firstInstallTime }.getOrDefault(0L)
            t > since
        }.map { it.packageName }.toSet()
        installCache = Triple(since, list, r)
        return r
    }

    fun isInstalled(pkg: String) = runCatching { pm.getApplicationInfo(pkg, 0); true }.getOrDefault(false)

    /** Default phone / SMS apps, used as initial "essential apps". */
    fun defaultEssentials(): Set<String> {
        val out = mutableSetOf<String>()
        runCatching { (context.getSystemService(TelecomManager::class.java))?.defaultDialerPackage?.let(out::add) }
        runCatching { android.provider.Telephony.Sms.getDefaultSmsPackage(context)?.let(out::add) }
        val knownEssential = listOf(
            "com.google.android.apps.maps", "com.waze", "com.google.android.contacts", "com.samsung.android.app.contacts",
            "com.android.contacts", "com.google.android.apps.authenticator2", "com.azure.authenticator",
            "com.google.android.deskclock", "com.sec.android.app.clockpackage", "com.android.deskclock",
            "com.google.android.calendar", "com.whatsapp" // WhatsApp is often needed for work; user can remove it.
        )
        knownEssential.filter { isInstalled(it) && it != "com.whatsapp" }.forEach(out::add)
        return out
    }

    /** Packages that must never be blocked: this app, system UI, launchers, dialer, emergency, settings, keyboards. */
    private fun computeProtected(): Set<String> {
        val out = mutableSetOf(
            context.packageName, "com.android.systemui", "android", "com.android.settings",
            "com.android.emergency", "com.google.android.apps.safetyhub", "com.android.phone", "com.android.server.telecom",
            "com.samsung.android.emergency", "com.android.permissioncontroller", "com.google.android.permissioncontroller",
            "com.android.packageinstaller", "com.google.android.packageinstaller",
        )
        pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), PackageManager.MATCH_DEFAULT_ONLY)
            .forEach { out += it.activityInfo.packageName }
        runCatching { (context.getSystemService(TelecomManager::class.java))?.defaultDialerPackage?.let(out::add) }
        pm.queryIntentActivities(Intent(Intent.ACTION_DIAL), 0).forEach { out += it.activityInfo.packageName }
        runCatching {
            context.getSystemService(InputMethodManager::class.java)?.enabledInputMethodList?.forEach { out += it.packageName }
        }
        runCatching {
            Settings.Secure.getString(context.contentResolver, "default_input_method")?.substringBefore('/')?.let(out::add)
        }
        return out
    }

    private fun categorize(pkg: String, ai: ApplicationInfo, isSystem: Boolean): AppCategory {
        overrides[pkg]?.let { return it }
        KNOWN[pkg]?.let { return it }
        if (pkg in browsers) return AppCategory.BROWSERS
        when (ai.category) {
            ApplicationInfo.CATEGORY_GAME -> return AppCategory.GAMES
            ApplicationInfo.CATEGORY_SOCIAL -> return AppCategory.SOCIAL
            ApplicationInfo.CATEGORY_NEWS -> return AppCategory.NEWS
            ApplicationInfo.CATEGORY_VIDEO, ApplicationInfo.CATEGORY_AUDIO, ApplicationInfo.CATEGORY_IMAGE -> return AppCategory.ENTERTAINMENT
            ApplicationInfo.CATEGORY_PRODUCTIVITY -> return AppCategory.WORK
            ApplicationInfo.CATEGORY_MAPS -> return AppCategory.OTHER
        }
        if (isSystem) return AppCategory.SYSTEM
        return when {
            pkg.contains("game", true) -> AppCategory.GAMES
            pkg.contains("shop", true) || pkg.contains("store", true) -> AppCategory.SHOPPING
            pkg.contains("news", true) -> AppCategory.NEWS
            else -> AppCategory.OTHER
        }
    }

    companion object {
        /** Well-known packages, used where the app doesn't declare a category. */
        val KNOWN: Map<String, AppCategory> = buildMap {
            listOf("com.instagram.android", "com.facebook.katana", "com.facebook.lite", "com.zhiliaoapp.musically", "com.ss.android.ugc.trill",
                "com.snapchat.android", "com.twitter.android", "com.reddit.frontpage", "com.pinterest", "com.linkedin.android",
                "com.instagram.barcelona", "com.tumblr", "com.bereal.ft", "com.discord").forEach { put(it, AppCategory.SOCIAL) }
            listOf("com.whatsapp", "com.whatsapp.w4b", "org.telegram.messenger", "org.thoughtcrime.securesms", "com.facebook.orca",
                "com.google.android.apps.messaging", "com.samsung.android.messaging", "com.google.android.gm", "com.microsoft.teams",
                "us.zoom.videomeetings", "com.viber.voip", "com.skype.raider").forEach { put(it, AppCategory.COMMUNICATION) }
            listOf("com.google.android.youtube", "com.netflix.mediaclient", "com.spotify.music", "com.disney.disneyplus",
                "tv.twitch.android.app", "com.amazon.avod.thirdpartyclient", "com.google.android.apps.youtube.music").forEach { put(it, AppCategory.ENTERTAINMENT) }
            listOf("com.amazon.mShop.android.shopping", "com.alibaba.aliexpresshd", "com.ebay.mobile", "com.einnovation.temu",
                "com.zzkko", "com.shein.android", "com.android.vending").forEach { put(it, AppCategory.SHOPPING) }
            listOf("com.android.chrome", "org.mozilla.firefox", "com.microsoft.emmx", "com.brave.browser", "com.opera.browser",
                "com.sec.android.app.sbrowser", "com.duckduckgo.mobile.android", "com.vivaldi.browser", "com.kiwibrowser.browser").forEach { put(it, AppCategory.BROWSERS) }
            listOf("com.google.android.apps.docs", "com.google.android.apps.docs.editors.docs", "com.google.android.apps.docs.editors.sheets",
                "com.microsoft.office.outlook", "com.microsoft.office.word", "com.microsoft.office.excel", "com.slack", "com.notion.id",
                "com.todoist", "com.google.android.calendar", "com.atlassian.android.jira.core").forEach { put(it, AppCategory.WORK) }
            listOf("com.duolingo", "org.khanacademy.android", "com.google.android.apps.classroom", "com.quizlet.quizletandroid",
                "org.coursera.android", "com.ted.android").forEach { put(it, AppCategory.EDUCATION) }
            listOf("com.ynet.news", "il.co.walla", "com.haaretz", "com.bbc.news", "com.cnn.mobile.android.phone",
                "com.google.android.apps.magazines", "flipboard.app").forEach { put(it, AppCategory.NEWS) }
        }
    }
}
