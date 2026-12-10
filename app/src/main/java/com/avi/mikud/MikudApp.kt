package com.avi.mikud

import android.app.Application
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import com.avi.mikud.data.system.AppsRepository
import com.avi.mikud.work.ClockGuard
import com.avi.mikud.work.Scheduler
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltAndroidApp
class MikudApp : Application(), Configuration.Provider {
    @Inject lateinit var workerFactory: HiltWorkerFactory
    @Inject lateinit var scheduler: Scheduler
    @Inject lateinit var apps: AppsRepository
    @Inject lateinit var clock: ClockGuard
    @Inject lateinit var profiles: com.avi.mikud.data.repo.ProfileRepository
    @Inject lateinit var parentControl: com.avi.mikud.enforcement.ParentControl

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().setWorkerFactory(workerFactory).build()

    override fun onCreate() {
        super.onCreate()
        // A child's phone keeps checking for the parent's rules as long as Mikud runs (not only via the accessibility service).
        parentControl.startLoop()
        appScope.launch {
            // Profiles were removed from the app (1.6): old ones are deleted so nothing hidden can block.
            runCatching { profiles.replaceAll(emptyList()) }
            apps.refresh()
            clock.anchor()
            scheduler.ensurePeriodicWork()
            scheduler.reschedule()
        }
    }
}
