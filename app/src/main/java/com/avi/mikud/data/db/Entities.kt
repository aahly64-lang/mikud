package com.avi.mikud.data.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** A blocking profile. The full profile is stored as JSON so the schema stays stable while features grow. */
@Entity(tableName = "profiles")
data class ProfileEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sortOrder: Int,
    val json: String,
)

/** A blocked attempt / handled notification. Contains no content, only package and reason. */
@Entity(tableName = "block_events", indices = [Index("ts"), Index("pkg")])
data class BlockEventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val ts: Long,
    val pkg: String,
    /** APP, WEB, CONTENT, NOTIFICATION */
    val kind: String,
    val reason: String,
    val profileId: Long?,
)

/** Daily usage snapshot per app, so history goes beyond what Android keeps (~7-10 days of events). */
@Entity(tableName = "daily_usage", primaryKeys = ["date", "pkg"], indices = [Index("date")])
data class DailyUsageEntity(
    val date: String,
    val pkg: String,
    val foregroundMs: Long,
    val opens: Int,
)

/** Per-day device-level numbers. */
@Entity(tableName = "daily_device")
data class DailyDeviceEntity(
    @PrimaryKey val date: String,
    val unlocks: Int,
    val longestSessionMs: Long,
    val longestBreakMs: Long,
)

@Entity(tableName = "focus_sessions", indices = [Index("startedAt")])
data class FocusSessionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val startedAt: Long,
    val endedAt: Long,
    val workMinutes: Int,
    /** POMODORO, QUICK_BLOCK */
    val kind: String,
)

@Entity(tableName = "category_overrides")
data class CategoryOverrideEntity(
    @PrimaryKey val pkg: String,
    val category: String,
)

@Entity(tableName = "goals")
data class GoalEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val json: String,
)

@Entity(tableName = "moods")
data class MoodEntity(
    @PrimaryKey val date: String,
    val mood: Int,
)

/** Local audit / diagnostic log. Never stores message contents, URLs or other personal data. */
@Entity(tableName = "audit_log", indices = [Index("ts")])
data class AuditEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val ts: Long,
    val type: String,
    val message: String,
)
