package com.avi.mikud.engine

import com.avi.mikud.domain.engine.Pomodoro
import com.avi.mikud.domain.model.PomodoroConfig
import com.avi.mikud.domain.model.PomodoroPhaseType
import com.avi.mikud.domain.model.PomodoroRun
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PomodoroTest {
    private val min = 60_000L

    @Test fun defaultSequence() {
        val run = PomodoroRun(0, PomodoroConfig())
        assertEquals(PomodoroPhaseType.WORK, Pomodoro.phaseAt(run, 0)!!.type)
        assertEquals(PomodoroPhaseType.SHORT_BREAK, Pomodoro.phaseAt(run, 25 * min)!!.type)
        assertEquals(PomodoroPhaseType.WORK, Pomodoro.phaseAt(run, 30 * min)!!.type)
        // 4 work (100) + 3 short (15) = 115 -> long break
        val p = Pomodoro.phaseAt(run, 115 * min)!!
        assertEquals(PomodoroPhaseType.LONG_BREAK, p.type)
        assertEquals(4, p.workDone)
        assertEquals(130 * min, p.endsAt)
        assertEquals(PomodoroPhaseType.WORK, Pomodoro.phaseAt(run, 130 * min)!!.type)
        assertEquals(4, Pomodoro.completedWork(run, 129 * min))
    }

    @Test fun noAutoStartStopsAfterPhase() {
        val run = PomodoroRun(0, PomodoroConfig(autoStartNext = false))
        assertEquals(PomodoroPhaseType.WORK, Pomodoro.phaseAt(run, 10 * min)!!.type)
        assertNull(Pomodoro.phaseAt(run, 25 * min))
        assertEquals(1, Pomodoro.completedWork(run, 26 * min))
    }
}
