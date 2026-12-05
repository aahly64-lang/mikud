package com.avi.mikud.enforcement

import android.content.Context
import com.avi.mikud.R

/** Where Mikud could be force-stopped, disabled or uninstalled. */
object EscapeGuard {
    val PACKAGES = setOf(
        "com.android.settings", "com.samsung.android.settings",
        "com.google.android.packageinstaller", "com.android.packageinstaller", "com.samsung.android.packageinstaller", "com.miui.packageinstaller",
        "com.google.android.permissioncontroller", "com.android.permissioncontroller",
        "com.miui.securitycenter", "com.miui.securitymanager", "com.coloros.safecenter", "com.oplus.safecenter",
        "com.huawei.systemmanager", "com.hihonor.systemmanager", "com.samsung.android.lool", "com.samsung.android.sm",
    )

    fun isInstaller(pkg: String) = pkg.contains("packageinstaller")

    /**
     * The installer is closed only when it is about to UNINSTALL Mikud. Installing an update over Mikud
     * ("Do you want to update this app?") must stay possible, or a protected phone can never be updated.
     */
    fun isUninstallText(text: String): Boolean {
        val t = text.lowercase()
        return listOf("uninstall", "הסר", "להסיר", "הסרה").any { t.contains(it) }
    }

    /** Words that appear only inside the phone's "Date & time" page (its switches), in English and Hebrew. */
    val CLOCK_WORDS = listOf(
        "set time automatically", "automatic date", "use network-provided time", "use network time", "set date", "set time zone",
        "date & time", "date and time",
        "תאריך ושעה אוטומטיים", "הגדרת השעה באופן אוטומטי", "הגדרה אוטומטית של השעה", "שעה אוטומטית", "תאריך ושעה אוטומטי", "הגדרת תאריך", "הגדרת שעה", "הגדר תאריך", "הגדר שעה",
    )

    /** The Date & time page: its title at the top, or one of its own switches. */
    fun isClockPage(texts: List<Pair<String, Int>>, height: Int): Boolean {
        val strong = CLOCK_WORDS.filter { !it.startsWith("date") }
        return texts.any { (t, top) ->
            val l = t.lowercase()
            strong.any { l.contains(it) } || ((l.trim() == "date & time" || l.trim() == "date and time" || l.trim() == "תאריך ושעה") && top < height * 0.2)
        }
    }

    fun labels(ctx: Context): Set<String> = setOfNotNull(
        ctx.getString(R.string.app_name),
        runCatching { ctx.applicationInfo.loadLabel(ctx.packageManager).toString() }.getOrNull(),
        "Mikud", "מיקוד",
    ).filter { it.isNotBlank() }.toSet()
}
