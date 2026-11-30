package com.avi.mikud.data.db

import androidx.room.Database
import androidx.room.RoomDatabase

@Database(
    entities = [
        ProfileEntity::class, BlockEventEntity::class, DailyUsageEntity::class, DailyDeviceEntity::class,
        FocusSessionEntity::class, CategoryOverrideEntity::class, GoalEntity::class, MoodEntity::class, AuditEntity::class,
    ],
    version = 1,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun profiles(): ProfileDao
    abstract fun events(): EventDao
    abstract fun usage(): UsageDao
    abstract fun focus(): FocusDao
    abstract fun misc(): MiscDao
}
