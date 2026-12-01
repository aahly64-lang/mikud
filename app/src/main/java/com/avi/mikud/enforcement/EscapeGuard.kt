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

    fun labels(ctx: Context): Set<String> = setOfNotNull(
        ctx.getString(R.string.app_name),
        runCatching { ctx.applicationInfo.loadLabel(ctx.packageManager).toString() }.getOrNull(),
        "Mikud", "מיקוד",
    ).filter { it.isNotBlank() }.toSet()
}
