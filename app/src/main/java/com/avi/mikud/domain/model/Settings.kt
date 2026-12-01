package com.avi.mikud.domain.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class AppSettings(
    /** Minute of the day where a new "day" begins for budgets and statistics. */
    val dayStartMinute: Int = 0,
    val weekStartsSunday: Boolean = true,
    /** Waiting period before stopping a block / releasing strict mode with the COOLDOWN method. */
    val cooldownSeconds: Int = 60,
    /** Require the cooldown also when stopping blocks outside strict mode. */
    val cooldownForStop: Boolean = true,
    val maxPausesPerDay: Int = 3,
    val maxPauseMinutesPerDay: Int = 60,
    /** Always-allowed essential apps (phone, SMS, maps, bank, 2FA...). */
    val essentialApps: Set<String> = emptySet(),
    val essentialsInitialized: Boolean = false,
    /** Profile that receives newly installed apps automatically (null = off). */
    val newAppsProfileId: Long? = null,
    val blockScreen: BlockScreenStyle = BlockScreenStyle(),
    val adultFilter: Boolean = false,
    val adultExceptions: List<String> = emptyList(),
    val adultCustomDomains: List<String> = emptyList(),
    val adultBlockUnsupportedBrowsers: Boolean = false,
    /** Close the Google Play purchase window (in-app and store purchases). */
    val purchaseProtection: Boolean = false,
    /**
     * Block protection: while anything is blocking, blocks can't be loosened, stopped or deleted, and the
     * screens that could close Mikud are guarded. Early release only with a trusted person's answer.
     */
    val blockProtection: Boolean = true,
    /** A trusted person approved loosening until this time. */
    val protectionUnlockedUntil: Long = 0,
    /** Parent mode: "" (not used), "parent" (this is the parent's phone) or "child" (this phone is supervised). */
    val familyRole: String = "",
    /** Child phone: free time approved by the parent – blocks (except the adult filter) are off until then. */
    val familyReleaseUntil: Long = 0,
    val statsExcluded: Set<String> = emptySet(),
    val trackAppUsage: Boolean = true,
    val trackWebsites: Boolean = true,
    val notifications: Map<String, Boolean> = emptyMap(),
    /** 0 = system, 1 = light, 2 = dark */
    val theme: Int = 0,
    /** Wallpaper colours. Stored under a new key so the old default (on) does not override the new design. */
    @SerialName("wallpaperColors") val dynamicColor: Boolean = false,
    val onboardingDone: Boolean = false,
)

@Serializable
data class BlockScreenStyle(
    val title: String = "",
    val message: String = "",
    /** ARGB, 0 = theme default */
    val backgroundColor: Long = 0,
    val backButtonDelaySec: Int = 0,
    val showBreathing: Boolean = true,
    val showQuote: Boolean = true,
)

/** Kinds of notifications the app can send; each can be turned on/off. */
enum class NotifKind(val defaultOn: Boolean) {
    BEFORE_BLOCK(false), BLOCK_START(true), BLOCK_END(true), BUDGET_WARNING(true), BUDGET_ENDED(true),
    PAUSE_ENDING(true), STRICT_ENDED(true), PERMISSION_MISSING(true), DAILY_REPORT(false), WEEKLY_REPORT(false), GOALS(true)
}

fun AppSettings.notifEnabled(k: NotifKind) = notifications[k.name] ?: k.defaultOn

/** Last quick-block selection, reused by the tile/widget/shortcut. */
@Serializable
data class QuickPreset(
    val apps: Set<String> = emptySet(),
    val categories: Set<AppCategory> = setOf(AppCategory.SOCIAL),
    val websites: List<String> = emptyList(),
    val mode: ListMode = ListMode.BLOCKLIST,
    /** minutes, 0 = until stopped manually */
    val minutes: Int = 25,
)

@Serializable
data class PauseLog(val date: String = "", val count: Int = 0, val totalMs: Long = 0)
