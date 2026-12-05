package com.avi.mikud.data.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.avi.mikud.domain.model.AppSettings
import com.avi.mikud.domain.model.PauseLog
import com.avi.mikud.domain.model.PomodoroConfig
import com.avi.mikud.domain.model.PomodoroRun
import com.avi.mikud.domain.model.QuickBlock
import com.avi.mikud.domain.model.QuickPreset
import com.avi.mikud.domain.model.StrictState
import com.avi.mikud.util.AppJson
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.KSerializer
import javax.inject.Inject
import javax.inject.Singleton

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "mikud_state")

/** Small state objects (settings, quick block, strict mode, pomodoro) persisted with DataStore as JSON. */

/** The user's own rules before they set anything (the adult filter for oneself lives in the settings, with its PIN). */
val SELF_DEFAULT = com.avi.mikud.domain.model.ParentPolicy(adultFilter = false, dailyReport = false, tamperAlerts = false, alertTimeUp = false)

@Singleton
class StateStore @Inject constructor(@ApplicationContext private val context: Context) {
    private val ds get() = context.dataStore

    private object K {
        val settings = stringPreferencesKey("settings")
        val quickBlock = stringPreferencesKey("quick_block")
        val quickPreset = stringPreferencesKey("quick_preset")
        val strict = stringPreferencesKey("strict")
        val pomodoroRun = stringPreferencesKey("pomodoro_run")
        val pomodoroConfig = stringPreferencesKey("pomodoro_config")
        val pauseLog = stringPreferencesKey("pause_log")
        val pinBlob = stringPreferencesKey("pin_blob")
        val pinFailures = intPreferencesKey("pin_failures")
        val pinLockUntil = longPreferencesKey("pin_lock_until")
        val serviceHeartbeat = longPreferencesKey("service_heartbeat")
        val lastClock = longPreferencesKey("last_clock")
        val parentPolicy = stringPreferencesKey("parent_policy")
        val selfPolicy = stringPreferencesKey("self_policy")
    }

    private fun <T> obj(key: Preferences.Key<String>, ser: KSerializer<T>, default: T): Flow<T> =
        ds.data.map { p -> p[key]?.let { runCatching { AppJson.decodeFromString(ser, it) }.getOrNull() } ?: default }.distinctUntilChanged()

    private suspend fun <T> put(key: Preferences.Key<String>, ser: KSerializer<T>, value: T?) {
        ds.edit { p -> if (value == null) p.remove(key) else p[key] = AppJson.encodeToString(ser, value) }
    }

    val settings: Flow<AppSettings> = obj(K.settings, AppSettings.serializer(), AppSettings())
    suspend fun settingsNow() = settings.first()
    suspend fun updateSettings(f: (AppSettings) -> AppSettings) {
        ds.edit { p ->
            val cur = p[K.settings]?.let { runCatching { AppJson.decodeFromString(AppSettings.serializer(), it) }.getOrNull() } ?: AppSettings()
            p[K.settings] = AppJson.encodeToString(AppSettings.serializer(), f(cur))
        }
    }

    val quickBlock: Flow<QuickBlock?> = ds.data.map { p -> p[K.quickBlock]?.let { runCatching { AppJson.decodeFromString(QuickBlock.serializer(), it) }.getOrNull() } }.distinctUntilChanged()
    suspend fun setQuickBlock(q: QuickBlock?) = put(K.quickBlock, QuickBlock.serializer(), q)

    val quickPreset: Flow<QuickPreset> = obj(K.quickPreset, QuickPreset.serializer(), QuickPreset())
    suspend fun setQuickPreset(q: QuickPreset) = put(K.quickPreset, QuickPreset.serializer(), q)

    val strict: Flow<StrictState> = obj(K.strict, StrictState.serializer(), StrictState())
    suspend fun setStrict(s: StrictState) = put(K.strict, StrictState.serializer(), s)

    val pomodoroRun: Flow<PomodoroRun?> = ds.data.map { p -> p[K.pomodoroRun]?.let { runCatching { AppJson.decodeFromString(PomodoroRun.serializer(), it) }.getOrNull() } }.distinctUntilChanged()
    suspend fun setPomodoroRun(r: PomodoroRun?) = put(K.pomodoroRun, PomodoroRun.serializer(), r)

    val pomodoroConfig: Flow<PomodoroConfig> = obj(K.pomodoroConfig, PomodoroConfig.serializer(), PomodoroConfig())
    suspend fun setPomodoroConfig(c: PomodoroConfig) = put(K.pomodoroConfig, PomodoroConfig.serializer(), c)

    val pauseLog: Flow<PauseLog> = obj(K.pauseLog, PauseLog.serializer(), PauseLog())
    suspend fun setPauseLog(l: PauseLog) = put(K.pauseLog, PauseLog.serializer(), l)

    /** Child phone: the rules the parent set (null = none / not supervised). */
    val parentPolicy: Flow<com.avi.mikud.domain.model.ParentPolicy?> = ds.data.map { p ->
        p[K.parentPolicy]?.let { runCatching { AppJson.decodeFromString(com.avi.mikud.domain.model.ParentPolicy.serializer(), it) }.getOrNull() }
    }.distinctUntilChanged()
    suspend fun parentPolicyNow() = parentPolicy.first()

    /** The user's own rules ("אני" tab). */
    val selfPolicy: Flow<com.avi.mikud.domain.model.ParentPolicy> = ds.data.map { p ->
        p[K.selfPolicy]?.let { runCatching { AppJson.decodeFromString(com.avi.mikud.domain.model.ParentPolicy.serializer(), it) }.getOrNull() }
            ?: SELF_DEFAULT
    }.distinctUntilChanged()
    suspend fun selfPolicyNow() = selfPolicy.first()
    suspend fun setSelfPolicy(p: com.avi.mikud.domain.model.ParentPolicy) = put(K.selfPolicy, com.avi.mikud.domain.model.ParentPolicy.serializer(), p)
    suspend fun setParentPolicy(p: com.avi.mikud.domain.model.ParentPolicy?) = put(K.parentPolicy, com.avi.mikud.domain.model.ParentPolicy.serializer(), p)

    // ---- PIN (hash encrypted with a Keystore key)
    val hasPin: Flow<Boolean> = ds.data.map { it[K.pinBlob] != null }.distinctUntilChanged()
    suspend fun pinHash(): String? = ds.data.first()[K.pinBlob]?.let { KeystoreCipher.decrypt(it) }
    suspend fun setPinHash(hash: String?) {
        ds.edit { p ->
            if (hash == null) p.remove(K.pinBlob) else p[K.pinBlob] = KeystoreCipher.encrypt(hash)
            p[K.pinFailures] = 0; p[K.pinLockUntil] = 0
        }
    }
    suspend fun pinFailures(): Pair<Int, Long> = ds.data.first().let { (it[K.pinFailures] ?: 0) to (it[K.pinLockUntil] ?: 0L) }
    suspend fun setPinFailures(count: Int, lockUntil: Long) = ds.edit { it[K.pinFailures] = count; it[K.pinLockUntil] = lockUntil }

    // ---- service health
    val serviceHeartbeat: Flow<Long> = ds.data.map { it[K.serviceHeartbeat] ?: 0L }.distinctUntilChanged()
    suspend fun heartbeat(now: Long) = ds.edit { it[K.serviceHeartbeat] = now }

    /** Highest wall-clock time seen, used to detect the clock being turned back. */
    suspend fun lastClock(): Long = ds.data.first()[K.lastClock] ?: 0L
    suspend fun setLastClock(t: Long) = ds.edit { it[K.lastClock] = t }

    /** Free-form small values (internal bookkeeping). */
    /** Small secrets, encrypted with the Keystore key. */
    suspend fun getSecret(name: String): String? = getString("s_$name")?.let { runCatching { KeystoreCipher.decrypt(it) }.getOrNull() }
    suspend fun putSecret(name: String, value: String?) = putString("s_$name", value?.let { KeystoreCipher.encrypt(it) })

    suspend fun getString(name: String): String? = ds.data.first()[stringPreferencesKey("x_$name")]
    suspend fun putString(name: String, value: String?) = ds.edit { p ->
        val k = stringPreferencesKey("x_$name"); if (value == null) p.remove(k) else p[k] = value
    }

    suspend fun clearAll() = ds.edit { it.clear() }
}
