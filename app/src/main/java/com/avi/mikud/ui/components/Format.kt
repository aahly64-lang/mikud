package com.avi.mikud.ui.components

import android.text.format.DateFormat
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.avi.mikud.R
import com.avi.mikud.domain.engine.BlockReason
import com.avi.mikud.domain.model.AppCategory
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** "1:05:09" with seconds, otherwise "2h 15m" style using localized units. */
@Composable
fun formatDuration(ms: Long, seconds: Boolean = false): String {
    val v = ms.coerceAtLeast(0)
    val totalSec = v / 1000
    val h = totalSec / 3600
    val m = (totalSec % 3600) / 60
    val s = totalSec % 60
    if (seconds) return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
    val days = h / 24
    return when {
        days > 0 -> stringResource(R.string.fmt_dh, days, h % 24)
        h > 0 -> stringResource(R.string.fmt_hm, h, m)
        else -> stringResource(R.string.fmt_m, m)
    }
}

fun plainDuration(ms: Long): String {
    val totalMin = ms.coerceAtLeast(0) / 60_000
    val h = totalMin / 60
    val m = totalMin % 60
    return if (h > 0) "${h}h ${m}m" else "${m}m"
}

@Composable
fun formatTime(epochMs: Long): String {
    val ctx = LocalContext.current
    val z = Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault())
    val time = if (DateFormat.is24HourFormat(ctx)) "%02d:%02d".format(z.hour, z.minute) else DateTimeFormatter.ofPattern("h:mm a").format(z)
    val today = LocalDate.now()
    return when (z.toLocalDate()) {
        today -> time
        today.plusDays(1) -> stringResource(R.string.fmt_tomorrow_at, time)
        else -> DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).format(z) + " " + time
    }
}

@Composable
fun reasonText(r: BlockReason, profile: String?): String = when (r) {
    BlockReason.QUICK_BLOCK -> stringResource(R.string.reason_quick)
    BlockReason.POMODORO -> stringResource(R.string.reason_pomodoro)
    BlockReason.SCHEDULE -> stringResource(R.string.reason_schedule, profile ?: "")
    BlockReason.USAGE_LIMIT -> stringResource(R.string.reason_usage, profile ?: "")
    BlockReason.OPEN_LIMIT -> stringResource(R.string.reason_opens, profile ?: "")
    BlockReason.ALWAYS_ON -> stringResource(R.string.reason_always, profile ?: "")
    BlockReason.WEBSITE -> if (profile != null) stringResource(R.string.reason_website_profile, profile) else stringResource(R.string.reason_website)
    BlockReason.ADULT_CONTENT -> stringResource(R.string.reason_adult)
    BlockReason.UNSUPPORTED_BROWSER -> stringResource(R.string.reason_browser, profile ?: "")
    BlockReason.CONTENT_RULE -> stringResource(R.string.reason_content, profile ?: "")
    BlockReason.STRICT_MODE -> stringResource(R.string.reason_strict)
    BlockReason.PURCHASE -> stringResource(R.string.reason_purchase)
    BlockReason.PARENT_LOCK -> stringResource(R.string.reason_parent_lock)
    BlockReason.PARENT_SCHEDULE -> if (profile != null) stringResource(R.string.reason_parent_window_named, profile) else stringResource(R.string.reason_parent_window)
    BlockReason.PARENT_LIMIT -> stringResource(R.string.reason_parent_limit)
    BlockReason.PARENT_APP -> stringResource(R.string.reason_parent_app)
    BlockReason.PARENT_NEW_APP -> stringResource(R.string.reason_parent_new_app)
    BlockReason.SHABBAT -> stringResource(R.string.reason_shabbat)
    BlockReason.SELF_LOCK -> stringResource(R.string.reason_self_lock)
    BlockReason.SELF_SCHEDULE -> if (profile != null) stringResource(R.string.reason_self_window_named, profile) else stringResource(R.string.reason_self_window)
    BlockReason.SELF_LIMIT -> stringResource(R.string.reason_self_limit)
    BlockReason.SELF_APP -> stringResource(R.string.reason_self_app)
    BlockReason.NONE -> ""
}

@Composable
fun categoryLabel(c: AppCategory): String = stringResource(
    when (c) {
        AppCategory.SOCIAL -> R.string.cat_social
        AppCategory.GAMES -> R.string.cat_games
        AppCategory.ENTERTAINMENT -> R.string.cat_entertainment
        AppCategory.NEWS -> R.string.cat_news
        AppCategory.SHOPPING -> R.string.cat_shopping
        AppCategory.COMMUNICATION -> R.string.cat_communication
        AppCategory.BROWSERS -> R.string.cat_browsers
        AppCategory.WORK -> R.string.cat_work
        AppCategory.EDUCATION -> R.string.cat_education
        AppCategory.SYSTEM -> R.string.cat_system
        AppCategory.OTHER -> R.string.cat_other
    }
)

fun categoryEmoji(c: AppCategory): String = when (c) {
    AppCategory.SOCIAL -> "💬"; AppCategory.GAMES -> "🎮"; AppCategory.ENTERTAINMENT -> "🎬"; AppCategory.NEWS -> "📰"
    AppCategory.SHOPPING -> "🛒"; AppCategory.COMMUNICATION -> "📞"; AppCategory.BROWSERS -> "🌐"; AppCategory.WORK -> "💼"
    AppCategory.EDUCATION -> "📚"; AppCategory.SYSTEM -> "⚙️"; AppCategory.OTHER -> "📦"
}
