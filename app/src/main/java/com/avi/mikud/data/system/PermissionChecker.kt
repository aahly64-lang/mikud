package com.avi.mikud.data.system

import android.Manifest
import android.app.AlarmManager
import android.app.AppOpsManager
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.os.Process
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.avi.mikud.enforcement.BlockAccessibilityService
import com.avi.mikud.enforcement.NotificationBlockerService
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

enum class Perm { USAGE_ACCESS, ACCESSIBILITY, NOTIFICATIONS_POST, NOTIFICATION_ACCESS, BATTERY_OPTIMIZATION, EXACT_ALARMS, LOCATION }

data class PermStatus(val perm: Perm, val granted: Boolean, val required: Boolean)

@Singleton
class PermissionChecker @Inject constructor(@ApplicationContext private val context: Context) {

    fun usageAccess(): Boolean {
        val ops = context.getSystemService(AppOpsManager::class.java) ?: return false
        val mode = ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
        return if (mode == AppOpsManager.MODE_DEFAULT)
            context.checkCallingOrSelfPermission(Manifest.permission.PACKAGE_USAGE_STATS) == PackageManager.PERMISSION_GRANTED
        else mode == AppOpsManager.MODE_ALLOWED
    }

    fun accessibility(): Boolean {
        val enabled = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
        val me = ComponentName(context, BlockAccessibilityService::class.java)
        return enabled.split(':').any { ComponentName.unflattenFromString(it) == me }
    }

    /**
     * Android 13+ blocks Accessibility (and notification access) for apps installed from a file until the user
     * picks "Allow restricted settings" in App info. True while that block is (probably) still on.
     * Android 13/14 mark a blocked app with MODE_ERRORED; Android 15+ treats anything but MODE_ALLOWED as blocked
     * for apps that didn't come from a store, and Mikud never does.
     */
    fun restrictedSettingsBlocked(): Boolean {
        if (Build.VERSION.SDK_INT < 33 || accessibility()) return false
        val ops = context.getSystemService(AppOpsManager::class.java) ?: return true
        val mode = runCatching { ops.unsafeCheckOpNoThrow("android:access_restricted_settings", Process.myUid(), context.packageName) }
            .getOrNull() ?: return true
        return if (Build.VERSION.SDK_INT >= 35) mode != AppOpsManager.MODE_ALLOWED
        else mode == AppOpsManager.MODE_ERRORED || mode == AppOpsManager.MODE_IGNORED
    }

    fun notificationAccess(): Boolean {
        val enabled = Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners") ?: return false
        val me = ComponentName(context, NotificationBlockerService::class.java)
        return enabled.split(':').any { ComponentName.unflattenFromString(it) == me }
    }

    fun postNotifications(): Boolean =
        Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    fun batteryUnrestricted(): Boolean =
        context.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(context.packageName) == true

    fun exactAlarms(): Boolean =
        Build.VERSION.SDK_INT < 31 || context.getSystemService(AlarmManager::class.java)?.canScheduleExactAlarms() == true

    fun fineLocation(): Boolean = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    /** Places and Wi-Fi conditions need precise location "all the time". */
    fun location(): Boolean = fineLocation() && (Build.VERSION.SDK_INT < 29 ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED)

    fun all(): List<PermStatus> = listOf(
        PermStatus(Perm.ACCESSIBILITY, accessibility(), true),
        PermStatus(Perm.USAGE_ACCESS, usageAccess(), true),
        PermStatus(Perm.NOTIFICATIONS_POST, postNotifications(), false),
        PermStatus(Perm.BATTERY_OPTIMIZATION, batteryUnrestricted(), false),
        PermStatus(Perm.NOTIFICATION_ACCESS, notificationAccess(), false),
        PermStatus(Perm.EXACT_ALARMS, exactAlarms(), false),
        PermStatus(Perm.LOCATION, location(), false),
    )

    /** Intent that opens the right system screen for a permission. */
    fun settingsIntent(p: Perm): Intent = when (p) {
        Perm.USAGE_ACCESS -> Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)
        Perm.ACCESSIBILITY -> Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
        Perm.NOTIFICATION_ACCESS -> Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
        Perm.NOTIFICATIONS_POST -> Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        Perm.BATTERY_OPTIMIZATION -> Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}"))
        Perm.EXACT_ALARMS -> if (Build.VERSION.SDK_INT >= 31) Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${context.packageName}"))
            else Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
        Perm.LOCATION -> Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
    }.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /**
     * Opens the system page for one permission, as close to Mikud's own switch as this Android
     * version allows (Android never lets an app flip these itself). Falls back to broader pages.
     */
    fun open(p: Perm, granted: Boolean): Boolean {
        val pkgUri = Uri.parse("package:${context.packageName}")
        val candidates = buildList {
            when (p) {
                Perm.ACCESSIBILITY -> {
                    val comp = ComponentName(context, BlockAccessibilityService::class.java).flattenToString()
                    // Public since Android 13; opens Mikud's own switch (only when the caller is Mikud itself).
                    if (Build.VERSION.SDK_INT >= 33) add(Intent("android.settings.ACCESSIBILITY_DETAILS_SETTINGS").putExtra(Intent.EXTRA_COMPONENT_NAME, comp))
                    // Older versions: the list, with Mikud highlighted where the Settings app supports it.
                    add(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).putExtra(":settings:fragment_args_key", comp)
                        .putExtra(":settings:show_fragment_args", android.os.Bundle().apply { putString(":settings:fragment_args_key", comp) }))
                }
                Perm.USAGE_ACCESS -> { add(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS, pkgUri)); add(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }
                Perm.NOTIFICATION_ACCESS -> {
                    if (Build.VERSION.SDK_INT >= 30) add(Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                        .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, ComponentName(context, NotificationBlockerService::class.java).flattenToString()))
                    add(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                }
                Perm.NOTIFICATIONS_POST -> add(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
                Perm.BATTERY_OPTIMIZATION -> {
                    // The direct "allow" dialog only works for granting; turning it back off is done in the list.
                    if (!granted) add(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, pkgUri))
                    add(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                }
                Perm.EXACT_ALARMS -> if (Build.VERSION.SDK_INT >= 31) add(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, pkgUri))
                Perm.LOCATION -> {} // app info → Permissions → Location → "Allow all the time"
            }
            add(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkgUri))
        }
        for (i in candidates) {
            try { context.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); return true } catch (_: Exception) { }
        }
        return false
    }

    fun openAppDetails() { runCatching { context.startActivity(appDetailsIntent()) } }

    fun appDetailsIntent(): Intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun notificationManager(): NotificationManager = context.getSystemService(NotificationManager::class.java)
}
