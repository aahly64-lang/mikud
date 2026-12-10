package com.avi.mikud.domain.model

import kotlinx.serialization.Serializable

/**
 * What the parent set for one child, edited on the parent's phone ("מצב הורה" tab), stored on the
 * family server and applied on the child's phone. Times are epoch millis; [version] is when it was saved.
 */
@Serializable
data class ParentPolicy(
    val version: Long = 0,
    /** Phone locked (all but phone / SMS / essentials) until then. [FOREVER] = until the parent unlocks. */
    val lockUntil: Long = 0,
    /** Free time: time windows, daily limit, Shabbat and the child's own blocks are off until then. */
    val freeUntil: Long = 0,
    /** Lock windows (bedtime, school...). */
    val windows: List<TimeWindow> = emptyList(),
    /** Daily screen-time limit for all apps together, minutes (0 = none). */
    val dailyLimitMin: Int = 0,
    /** Extra (or fewer, if negative) minutes for [bonusDate] only (yyyy-MM-dd). */
    val bonusDate: String = "",
    val bonusMin: Int = 0,
    /** Daily limit per app, minutes. */
    val appLimits: Map<String, Int> = emptyMap(),
    /** Lock from before Shabbat / Yom Tov until after it ends. */
    val shabbat: Boolean = false,
    /** Always blocked (even in free time). */
    val blockedApps: Set<String> = emptySet(),
    /** Apps installed after [newAppsSince] are blocked until the parent approves them. 0 = off. */
    val newAppsSince: Long = 0,
    val approvedApps: Set<String> = emptySet(),
    /** Adult-site filter in the browsers (the child can't turn it off). */
    val adultFilter: Boolean = true,
    /** Network filter for all apps (local VPN that answers DNS) + safe search. */
    val netFilter: Boolean = false,
    /** Evening email with the day's numbers. */
    val dailyReport: Boolean = true,
    /** Email when the child tries to remove Mikud / turn off its permissions. */
    val tamperAlerts: Boolean = true,
    /** Free time from an approved request that started before this time no longer counts (set by lock / "end free time"). */
    val cancelRequestFree: Long = 0,
    /** Whole categories always blocked (AppCategory names). */
    val blockedCategories: Set<String> = emptySet(),
    /** All browsers blocked. */
    val blockBrowsers: Boolean = false,
    val blockShorts: Boolean = false,
    val blockReels: Boolean = false,
    /** Extra websites to block (domains). */
    val blockedSites: List<String> = emptyList(),
    /** Close the Google Play purchase window. */
    val purchaseProtection: Boolean = false,
    /** Always allowed, even when locked or out of time (unless also in [blockedApps]). */
    val allowedApps: Set<String> = emptySet(),
    /** Daily limit per app type (AppCategory name → minutes), all apps of that type together. */
    val categoryLimits: Map<String, Int> = emptyMap(),
    /** Daily limit on Friday, Saturday and Yom Tov (0 = same as [dailyLimitMin]). */
    val freeDayLimitMin: Int = 0,
    /** No internet at all (needs the network filter permission once). */
    val internetOff: Boolean = false,
    /** Close the phone's date & time settings (changing the clock to get more time). */
    val blockClockChange: Boolean = false,
    /** Tell the parent when today's time is used up. */
    val alertTimeUp: Boolean = true,
    /** The child's phone sends its last location. */
    val shareLocation: Boolean = false,
    /** Places: tell the parent when the child arrives / leaves. */
    val zones: List<Zone> = emptyList(),
    /**
     * "Release everything" (the parent's big button): nothing at all is limited on the child's phone – no block, no limit,
     * no filter, no network filter, no clock guard, and not even the guard that keeps Mikud's own settings closed –
     * until the parent chooses "normal" or "lock" again.
     */
    val releaseAll: Boolean = false,
) {
    companion object { const val FOREVER = Long.MAX_VALUE / 2 }
}

/** A place on the map ([radiusM] meters around [lat],[lon]). */
@Serializable
data class Zone(
    val id: String = "",
    val name: String = "",
    val lat: Double = 0.0,
    val lon: Double = 0.0,
    val radiusM: Int = 200,
    val onEnter: Boolean = true,
    val onLeave: Boolean = true,
)

/** [days] uses ISO numbers (1 = Monday … 7 = Sunday) of the day the window STARTS. End before start = crosses midnight. */
@Serializable
data class TimeWindow(
    val name: String = "",
    val days: Set<Int> = setOf(1, 2, 3, 4, 5, 6, 7),
    val startMin: Int = 22 * 60,
    val endMin: Int = 7 * 60,
)
