package com.avi.mikud.data.repo

import android.content.Context
import android.net.Uri
import com.avi.mikud.data.db.CategoryOverrideEntity
import com.avi.mikud.data.db.DailyUsageEntity
import com.avi.mikud.data.db.FocusDao
import com.avi.mikud.data.db.FocusSessionEntity
import com.avi.mikud.data.db.GoalEntity
import com.avi.mikud.data.db.MiscDao
import com.avi.mikud.data.db.UsageDao
import com.avi.mikud.data.prefs.StateStore
import com.avi.mikud.domain.engine.BlockingEngine
import com.avi.mikud.domain.model.AppSettings
import com.avi.mikud.domain.model.Goal
import com.avi.mikud.domain.model.PomodoroConfig
import com.avi.mikud.domain.model.Profile
import com.avi.mikud.domain.model.QuickPreset
import com.avi.mikud.domain.security.BackupCrypto
import com.avi.mikud.util.AppJson
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
data class BackupFile(
    val version: Int = 1,
    val createdAt: Long,
    val profiles: List<Profile>,
    val settings: AppSettings,
    val pomodoro: PomodoroConfig,
    val quickPreset: QuickPreset,
    val goals: List<Goal>,
    val categories: Map<String, String>,
    val usage: List<UsageRow> = emptyList(),
    val focus: List<FocusRow> = emptyList(),
)

@Serializable data class UsageRow(val d: String, val p: String, val ms: Long, val o: Int)
@Serializable data class FocusRow(val s: Long, val e: Long, val m: Int, val k: String)

/** Encrypted export/import of all settings, profiles, goals and statistics (no PIN, no secrets). */
@Singleton
class BackupRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val profiles: ProfileRepository,
    private val store: StateStore,
    private val misc: MiscDao,
    private val usage: UsageDao,
    private val focus: FocusDao,
    private val rules: RuleStore,
) {
    suspend fun export(uri: Uri, password: String, includeStats: Boolean) = withContext(Dispatchers.IO) {
        val data = BackupFile(
            createdAt = System.currentTimeMillis(),
            profiles = profiles.all().map { it.copy(pausedUntil = 0, lockedUntil = 0) },
            settings = store.settings.first(),
            pomodoro = store.pomodoroConfig.first(),
            quickPreset = store.quickPreset.first(),
            goals = misc.goals().mapNotNull { runCatching { AppJson.decodeFromString(Goal.serializer(), it.json) }.getOrNull() },
            categories = misc.overrides().associate { it.pkg to it.category },
            usage = if (includeStats) usage.range("0000-01-01", "9999-12-31").map { UsageRow(it.date, it.pkg, it.foregroundMs, it.opens) } else emptyList(),
            focus = if (includeStats) focus.all().map { FocusRow(it.startedAt, it.endedAt, it.workMinutes, it.kind) } else emptyList(),
        )
        val bytes = BackupCrypto.encrypt(AppJson.encodeToString(BackupFile.serializer(), data).toByteArray(), password)
        context.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(bytes) }
    }

    /** Returns null on success or an error code. */
    suspend fun import(uri: Uri, password: String): String? = withContext(Dispatchers.IO) {
        if (rules.engine.guard(BlockingEngine.Action.IMPORT_BACKUP, rules.engineState()) != null) return@withContext "locked"
        val bytes = runCatching { context.contentResolver.openInputStream(uri)!!.use { it.readBytes() } }.getOrNull() ?: return@withContext "read"
        val plain = runCatching { BackupCrypto.decrypt(bytes, password) }.getOrNull() ?: return@withContext "password"
        val data = runCatching { AppJson.decodeFromString(BackupFile.serializer(), String(plain)) }.getOrNull() ?: return@withContext "format"
        profiles.replaceAll(data.profiles)
        store.updateSettings { data.settings.copy(onboardingDone = true) }
        store.setPomodoroConfig(data.pomodoro)
        store.setQuickPreset(data.quickPreset)
        misc.deleteAllGoals()
        data.goals.forEach { misc.insertGoal(GoalEntity(json = AppJson.encodeToString(Goal.serializer(), it.copy(id = 0)))) }
        misc.deleteAllOverrides()
        data.categories.forEach { (k, v) -> misc.setOverride(CategoryOverrideEntity(k, v)) }
        if (data.usage.isNotEmpty()) usage.upsert(data.usage.map { DailyUsageEntity(it.d, it.p, it.ms, it.o) })
        if (data.focus.isNotEmpty()) { focus.deleteAll(); focus.insertAll(data.focus.map { FocusSessionEntity(startedAt = it.s, endedAt = it.e, workMinutes = it.m, kind = it.k) }) }
        null
    }

    /** Plain JSON export of statistics (for the "export my data" right). */
    suspend fun exportCsv(uri: Uri) = withContext(Dispatchers.IO) {
        val rows = usage.range("0000-01-01", "9999-12-31")
        context.contentResolver.openOutputStream(uri, "wt")!!.bufferedWriter().use { w ->
            w.write("date,package,foreground_minutes,opens\n")
            rows.sortedBy { it.date }.forEach { w.write("${it.date},${it.pkg},${it.foregroundMs / 60000},${it.opens}\n") }
        }
    }
}
