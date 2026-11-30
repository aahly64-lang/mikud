package com.avi.mikud.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface ProfileDao {
    @Query("SELECT * FROM profiles ORDER BY sortOrder, id")
    fun observeAll(): Flow<List<ProfileEntity>>

    @Query("SELECT * FROM profiles ORDER BY sortOrder, id")
    suspend fun getAll(): List<ProfileEntity>

    @Query("SELECT * FROM profiles WHERE id = :id")
    suspend fun get(id: Long): ProfileEntity?

    @Insert
    suspend fun insert(e: ProfileEntity): Long

    @Upsert
    suspend fun upsert(e: ProfileEntity)

    @Query("DELETE FROM profiles WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM profiles")
    suspend fun deleteAll()

    @Query("SELECT COALESCE(MAX(sortOrder), 0) FROM profiles")
    suspend fun maxOrder(): Int
}

data class PkgCount(val pkg: String, val c: Int)
data class DayCount(val day: String, val c: Int)

@Dao
interface EventDao {
    @Insert
    suspend fun insert(e: BlockEventEntity)

    @Query("SELECT COUNT(*) FROM block_events WHERE kind = :kind AND ts >= :from AND ts < :to")
    fun observeCount(kind: String, from: Long, to: Long): Flow<Int>

    @Query("SELECT COUNT(*) FROM block_events WHERE kind = :kind AND ts >= :from AND ts < :to")
    suspend fun count(kind: String, from: Long, to: Long): Int

    @Query("SELECT COUNT(*) FROM block_events WHERE pkg = :pkg AND kind = 'APP' AND ts >= :from")
    suspend fun attemptsSince(pkg: String, from: Long): Int

    @Query("SELECT pkg, COUNT(*) AS c FROM block_events WHERE ts >= :from AND ts < :to AND kind != 'NOTIFICATION' GROUP BY pkg ORDER BY c DESC")
    suspend fun attemptsByPkg(from: Long, to: Long): List<PkgCount>

    @Query("DELETE FROM block_events WHERE ts < :before")
    suspend fun prune(before: Long)

    @Query("DELETE FROM block_events")
    suspend fun deleteAll()
}

data class PkgSum(val pkg: String, val ms: Long, val opens: Int)
data class DaySum(val date: String, val ms: Long)

@Dao
interface UsageDao {
    @Upsert
    suspend fun upsert(rows: List<DailyUsageEntity>)

    @Query("DELETE FROM daily_usage WHERE date = :date")
    suspend fun deleteDate(date: String)

    @Query("SELECT pkg, SUM(foregroundMs) AS ms, SUM(opens) AS opens FROM daily_usage WHERE date >= :from AND date <= :to GROUP BY pkg ORDER BY ms DESC")
    suspend fun sumByPkg(from: String, to: String): List<PkgSum>

    @Query("SELECT date, SUM(foregroundMs) AS ms FROM daily_usage WHERE date >= :from AND date <= :to GROUP BY date ORDER BY date")
    suspend fun sumByDate(from: String, to: String): List<DaySum>

    @Query("SELECT * FROM daily_usage WHERE date >= :from AND date <= :to")
    suspend fun range(from: String, to: String): List<DailyUsageEntity>

    @Upsert
    suspend fun upsertDevice(row: DailyDeviceEntity)

    @Query("SELECT * FROM daily_device WHERE date >= :from AND date <= :to ORDER BY date")
    suspend fun deviceRange(from: String, to: String): List<DailyDeviceEntity>

    @Query("DELETE FROM daily_usage")
    suspend fun deleteAll()

    @Query("DELETE FROM daily_device")
    suspend fun deleteAllDevice()
}

@Dao
interface FocusDao {
    @Insert
    suspend fun insert(e: FocusSessionEntity)

    @Query("SELECT * FROM focus_sessions WHERE startedAt >= :from ORDER BY startedAt DESC")
    fun observeSince(from: Long): Flow<List<FocusSessionEntity>>

    @Query("SELECT * FROM focus_sessions WHERE startedAt >= :from AND startedAt < :to")
    suspend fun range(from: Long, to: Long): List<FocusSessionEntity>

    @Query("SELECT * FROM focus_sessions")
    suspend fun all(): List<FocusSessionEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(rows: List<FocusSessionEntity>)

    @Query("DELETE FROM focus_sessions")
    suspend fun deleteAll()
}

@Dao
interface MiscDao {
    @Query("SELECT * FROM category_overrides")
    fun observeOverrides(): Flow<List<CategoryOverrideEntity>>

    @Query("SELECT * FROM category_overrides")
    suspend fun overrides(): List<CategoryOverrideEntity>

    @Upsert
    suspend fun setOverride(e: CategoryOverrideEntity)

    @Query("DELETE FROM category_overrides WHERE pkg = :pkg")
    suspend fun clearOverride(pkg: String)

    @Query("SELECT * FROM goals ORDER BY id")
    fun observeGoals(): Flow<List<GoalEntity>>

    @Query("SELECT * FROM goals ORDER BY id")
    suspend fun goals(): List<GoalEntity>

    @Upsert
    suspend fun upsertGoal(e: GoalEntity)

    @Insert
    suspend fun insertGoal(e: GoalEntity): Long

    @Query("DELETE FROM goals WHERE id = :id")
    suspend fun deleteGoal(id: Long)

    @Query("SELECT * FROM moods WHERE date >= :from ORDER BY date")
    fun observeMoods(from: String): Flow<List<MoodEntity>>

    @Upsert
    suspend fun setMood(e: MoodEntity)

    @Insert
    suspend fun log(e: AuditEntity)

    @Query("SELECT * FROM audit_log ORDER BY ts DESC LIMIT :limit")
    fun observeLog(limit: Int): Flow<List<AuditEntity>>

    @Query("DELETE FROM audit_log WHERE ts < :before")
    suspend fun pruneLog(before: Long)

    @Query("DELETE FROM category_overrides")
    suspend fun deleteAllOverrides()

    @Query("DELETE FROM goals")
    suspend fun deleteAllGoals()

    @Query("DELETE FROM moods")
    suspend fun deleteAllMoods()

    @Query("DELETE FROM audit_log")
    suspend fun deleteAllLog()
}
