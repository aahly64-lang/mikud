package com.avi.mikud.domain.model

import kotlinx.serialization.Serializable

/** App categories used for grouping and category-wide blocking. */
@Serializable
enum class AppCategory {
    SOCIAL, GAMES, ENTERTAINMENT, NEWS, SHOPPING, COMMUNICATION, BROWSERS,
    WORK, EDUCATION, SYSTEM, OTHER
}

/** Blocklist = only listed items are blocked. Allowlist = everything except listed items is blocked. */
@Serializable
enum class ListMode { BLOCKLIST, ALLOWLIST }

/** How a profile combines its schedule with its usage / open limits. */
@Serializable
enum class Combine { AND, OR }

@Serializable
enum class LimitPeriod { HOUR, DAY, WEEK }

/**
 * A daily time window in minutes from midnight. If [endMin] <= [startMin] the window crosses
 * midnight (e.g. 22:00-06:00). startMin == endMin means the whole day.
 */
@Serializable
data class TimeRange(val startMin: Int, val endMin: Int) {
    val crossesMidnight: Boolean get() = endMin <= startMin
    fun label(): String = "${fmt(startMin)}–${fmt(endMin)}"

    companion object {
        fun fmt(min: Int): String = "%02d:%02d".format((min / 60) % 24, min % 60)
    }
}

/**
 * When a profile is "in schedule".
 * [days] is a bitmask where bit (dayOfWeek.value - 1) is set; Monday = bit 0 ... Sunday = bit 6.
 * Empty [ranges] = the whole day.
 * [startDate]/[endDate] are optional ISO dates (yyyy-MM-dd), inclusive. [dates] lists specific
 * dates; when non-empty the profile only applies on those dates (days mask is ignored).
 */
@Serializable
data class Schedule(
    val days: Int = ALL_DAYS,
    val ranges: List<TimeRange> = emptyList(),
    val startDate: String? = null,
    val endDate: String? = null,
    val dates: List<String> = emptyList(),
) {
    companion object {
        const val ALL_DAYS = 0b1111111
        /** Sunday..Thursday (Israeli work week). */
        const val SUN_TO_THU = (1 shl 6) or 0b1111
        const val FRI_SAT = (1 shl 4) or (1 shl 5)
        const val MON_TO_FRI = 0b11111
    }
}

/** Usage budget. [perApp] = every app gets its own budget, otherwise the budget is shared. */
@Serializable
data class UsageLimit(
    val minutes: Int,
    val period: LimitPeriod = LimitPeriod.DAY,
    val perApp: Boolean = false,
)

/** Maximum number of launches. */
@Serializable
data class OpenLimit(
    val opens: Int,
    val period: LimitPeriod = LimitPeriod.DAY,
)

@Serializable
data class Profile(
    val id: Long = 0,
    val name: String,
    val emoji: String = "🎯",
    val color: Long = 0xFF2F8F6B,
    val description: String = "",
    val enabled: Boolean = true,
    val mode: ListMode = ListMode.BLOCKLIST,
    /** Apps blocked (BLOCKLIST) or allowed (ALLOWLIST). */
    val apps: Set<String> = emptySet(),
    /** Whole categories blocked (BLOCKLIST) or allowed (ALLOWLIST). */
    val categories: Set<AppCategory> = emptySet(),
    /** Website rules, see [WebRule]. */
    val websites: List<String> = emptyList(),
    val useSchedule: Boolean = false,
    val schedule: Schedule = Schedule(),
    val usageLimit: UsageLimit? = null,
    val openLimit: OpenLimit? = null,
    val combine: Combine = Combine.AND,
    /** Also hide notifications from blocked apps while the profile is blocking. */
    val blockNotifications: Boolean = false,
    /** Block browsers in which website rules can't be enforced while this profile blocks websites. */
    val blockUnsupportedBrowsers: Boolean = false,
    /** Experimental in-app content rules (e.g. YouTube Shorts) – see [ContentRule]. */
    val contentRules: Set<ContentRule> = emptySet(),
    val blockMessage: String = "",
    val pausedUntil: Long = 0,
    /** Profile-level lock: editing/disabling is not possible until this time. */
    val lockedUntil: Long = 0,
    /** Profile-level lock that is released only while the phone is charging. */
    val lockUntilCharging: Boolean = false,
    val sortOrder: Int = 0,
    val createdAt: Long = 0,
    /** Where the profile applies: places (circles) and/or Wi-Fi network names. Empty = everywhere. */
    val places: List<Place> = emptyList(),
    val wifiNetworks: List<String> = emptyList(),
    val whereMode: WhereMode = WhereMode.AT,
) {
    val hasAppTargets: Boolean
        get() = mode == ListMode.ALLOWLIST || apps.isNotEmpty() || categories.isNotEmpty()
}

/** Parts of apps that can be blocked without blocking the whole app (best effort, experimental). */
@Serializable
enum class ContentRule { YOUTUBE_SHORTS, INSTAGRAM_REELS }

@Serializable
data class QuickBlock(
    val startedAt: Long,
    /** null = until manually stopped. */
    val endsAt: Long?,
    val apps: Set<String> = emptySet(),
    val categories: Set<AppCategory> = emptySet(),
    val websites: List<String> = emptyList(),
    val mode: ListMode = ListMode.BLOCKLIST,
)

/** Ways to release Strict Mode. Release is possible as soon as ANY selected method is satisfied. */
@Serializable
enum class UnlockMethod {
    TIMER,          // the strict period ends
    PIN,            // a PIN (optionally known only to a trusted person)
    CHARGER,        // phone is connected to a charger
    COOLDOWN,       // a waiting period followed by a re-confirmation
    PROFILES_ENDED, // no profile / quick block is currently blocking
}

/** What Strict Mode protects. */
@Serializable
enum class StrictLock {
    NO_PROFILE_EDIT, NO_PROFILE_DELETE, NO_SHORTEN, NO_PAUSE, NO_REMOVE_ITEMS,
    NO_EXCEPTIONS, NO_BUDGET_RESET, PROTECT_SETTINGS
}

@Serializable
data class StrictState(
    val active: Boolean = false,
    val startedAt: Long = 0,
    /** End of the strict period, null = no end time (must be released by another method). */
    val until: Long? = null,
    val methods: Set<UnlockMethod> = setOf(UnlockMethod.TIMER),
    val locks: Set<StrictLock> = StrictLock.entries.toSet(),
    /** When COOLDOWN is used: time the release request was made. */
    val releaseRequestedAt: Long = 0,
)

@Serializable
data class PomodoroConfig(
    val workMin: Int = 25,
    val shortBreakMin: Int = 5,
    val longBreakMin: Int = 15,
    val cyclesBeforeLong: Int = 4,
    val blockedApps: Set<String> = emptySet(),
    val blockedCategories: Set<AppCategory> = setOf(AppCategory.SOCIAL, AppCategory.GAMES, AppCategory.ENTERTAINMENT),
    /** Apps that are blocked during work but allowed during breaks are simply the blocked set. */
    val blockDuringBreaks: Boolean = false,
    val autoStartNext: Boolean = true,
    val sound: Boolean = true,
    val vibrate: Boolean = true,
)

@Serializable
data class PomodoroRun(
    val startedAt: Long,
    val config: PomodoroConfig,
    /** Index of the phase the run started at (0 = first work phase). */
    val startPhase: Int = 0,
)

enum class PomodoroPhaseType { WORK, SHORT_BREAK, LONG_BREAK }

data class PomodoroPhase(
    val index: Int,
    val type: PomodoroPhaseType,
    val startsAt: Long,
    val endsAt: Long,
    /** Number of work phases completed before this phase (within the run, counted from phase 0). */
    val workDone: Int,
)

/** A user goal, e.g. "less than 2h screen time a day". */
@Serializable
enum class GoalType { TOTAL_SCREEN_TIME, CATEGORY_TIME, APP_TIME, FOCUS_SESSIONS }

@Serializable
data class Goal(
    val id: Long = 0,
    val type: GoalType,
    /** Minutes (time goals) or count (focus sessions). */
    val target: Int,
    val category: AppCategory? = null,
    val packageName: String? = null,
)

@Serializable
data class Place(val name: String, val lat: Double, val lon: Double, val radiusM: Int = 150)

/** AT = only while at one of the places / on one of the networks; AWAY = only while at none of them. */
@Serializable
enum class WhereMode { AT, AWAY }

/** Where the phone is right now, as far as Mikud knows. */
data class DeviceContext(
    val lat: Double? = null,
    val lon: Double? = null,
    /** Accuracy radius in metres. */
    val accuracyM: Float = 0f,
    val locationTime: Long = 0,
    val wifiSsid: String? = null,
)
