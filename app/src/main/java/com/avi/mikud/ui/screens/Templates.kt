package com.avi.mikud.ui.screens

import android.content.Context
import com.avi.mikud.R
import com.avi.mikud.domain.model.AppCategory
import com.avi.mikud.domain.model.ListMode
import com.avi.mikud.domain.model.Profile
import com.avi.mikud.domain.model.Schedule
import com.avi.mikud.domain.model.TimeRange
import com.avi.mikud.domain.model.UsageLimit

enum class Template(val nameRes: Int, val emoji: String) {
    WORK(R.string.tpl_work, "💼"), STUDY(R.string.tpl_study, "📚"), SLEEP(R.string.tpl_sleep, "🌙"),
    WORKOUT(R.string.tpl_workout, "🏃"), FAMILY(R.string.tpl_family, "👨‍👩‍👧"), DETOX(R.string.tpl_detox, "🌿"),
    MORNING(R.string.tpl_morning, "☀️"), WEEKEND(R.string.tpl_weekend, "🏖️"), SOCIAL_BUDGET(R.string.tpl_social_budget, "⏳");

    fun build(ctx: Context): Profile {
        val distracting = setOf(AppCategory.SOCIAL, AppCategory.GAMES, AppCategory.ENTERTAINMENT)
        val base = Profile(name = ctx.getString(nameRes), emoji = emoji)
        return when (this) {
            WORK -> base.copy(color = 0xFF4F5BD5, categories = distracting + AppCategory.SHOPPING + AppCategory.NEWS, useSchedule = true,
                schedule = Schedule(days = Schedule.SUN_TO_THU, ranges = listOf(TimeRange(8 * 60, 17 * 60))))
            STUDY -> base.copy(color = 0xFF3B8DD9, categories = distracting, useSchedule = true,
                schedule = Schedule(days = Schedule.SUN_TO_THU, ranges = listOf(TimeRange(16 * 60, 20 * 60))))
            SLEEP -> base.copy(color = 0xFF7B52C9, mode = ListMode.ALLOWLIST, useSchedule = true, blockNotifications = true,
                schedule = Schedule(ranges = listOf(TimeRange(23 * 60, 6 * 60 + 30))))
            WORKOUT -> base.copy(color = 0xFF2E9D4F, categories = distracting + AppCategory.COMMUNICATION, useSchedule = true,
                schedule = Schedule(days = (1 shl 6) or (1 shl 1) or (1 shl 3), ranges = listOf(TimeRange(18 * 60, 19 * 60 + 30))))
            FAMILY -> base.copy(color = 0xFFE0662F, categories = distracting + AppCategory.NEWS + AppCategory.SHOPPING, useSchedule = true,
                schedule = Schedule(ranges = listOf(TimeRange(18 * 60, 20 * 60))))
            DETOX -> base.copy(color = 0xFF13A89E, mode = ListMode.ALLOWLIST, blockNotifications = true)
            MORNING -> base.copy(color = 0xFFC9A227, categories = distracting + AppCategory.NEWS, useSchedule = true,
                schedule = Schedule(ranges = listOf(TimeRange(6 * 60, 8 * 60))))
            WEEKEND -> base.copy(color = 0xFFB4447A, categories = setOf(AppCategory.WORK), useSchedule = true,
                schedule = Schedule(days = Schedule.FRI_SAT))
            SOCIAL_BUDGET -> base.copy(color = 0xFFD64545, categories = setOf(AppCategory.SOCIAL), usageLimit = UsageLimit(60))
        }
    }
}
