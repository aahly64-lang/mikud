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

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().setWorkerFactory(workerFactory).build()

    override fun onCreate() {
        super.onCreate()
        appScope.launch {
            apps.refresh()
            clock.anchor()
            scheduler.ensurePeriodicWork()
            scheduler.reschedule()
        }
    }
}
