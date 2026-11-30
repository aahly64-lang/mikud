package com.avi.mikud.domain.engine

import com.avi.mikud.domain.model.PomodoroConfig
import com.avi.mikud.domain.model.PomodoroPhase
import com.avi.mikud.domain.model.PomodoroPhaseType
import com.avi.mikud.domain.model.PomodoroRun

/**
 * Pomodoro phases are derived from the start time and configuration, so no background timer is needed
 * and the state survives process death and reboots.
 * Phase sequence: W,S,W,S,...,W,L (cyclesBeforeLong work phases, last break is long), repeating.
 */
object Pomodoro {

    fun typeOf(index: Int, cfg: PomodoroConfig): PomodoroPhaseType {
        val cycleLen = cfg.cyclesBeforeLong.coerceAtLeast(1) * 2
        val i = index % cycleLen
        return when {
            i % 2 == 0 -> PomodoroPhaseType.WORK
            i == cycleLen - 1 -> PomodoroPhaseType.LONG_BREAK
            else -> PomodoroPhaseType.SHORT_BREAK
        }
    }

    fun durationMs(type: PomodoroPhaseType, cfg: PomodoroConfig): Long = 60_000L * when (type) {
        PomodoroPhaseType.WORK -> cfg.workMin
        PomodoroPhaseType.SHORT_BREAK -> cfg.shortBreakMin
        PomodoroPhaseType.LONG_BREAK -> cfg.longBreakMin
    }.coerceAtLeast(1)

    /** Phase at [now], or null if the run has finished (when auto-start is off and the phase ended). */
    fun phaseAt(run: PomodoroRun, now: Long): PomodoroPhase? {
        if (now < run.startedAt) return null
        var idx = run.startPhase
        var start = run.startedAt
        var workDone = (0 until idx).count { typeOf(it, run.config) == PomodoroPhaseType.WORK }
        var guard = 0
        while (guard++ < 10_000) {
            val type = typeOf(idx, run.config)
            val end = start + durationMs(type, run.config)
            if (now < end) return PomodoroPhase(idx, type, start, end, workDone)
            if (!run.config.autoStartNext) return null
            if (type == PomodoroPhaseType.WORK) workDone++
            idx++
            start = end
        }
        return null
    }

    /** Number of work phases fully completed between run start and [now]. */
    fun completedWork(run: PomodoroRun, now: Long): Int {
        val p = phaseAt(run, now)
        val before = (0 until run.startPhase).count { typeOf(it, run.config) == PomodoroPhaseType.WORK }
        if (p != null) return p.workDone - before
        // Finished (no auto-start): the single phase that ran is complete.
        return if (typeOf(run.startPhase, run.config) == PomodoroPhaseType.WORK) 1 else 0
    }
}
