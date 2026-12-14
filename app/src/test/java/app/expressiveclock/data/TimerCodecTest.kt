package app.expressiveclock.data

import app.expressiveclock.core.ClockTimer
import app.expressiveclock.core.TimerState
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Duration

class TimerCodecTest {
    @Test
    fun multipleTimersRoundTripWithIndependentStates() {
        val timers = listOf(
            ClockTimer(101, "Tea", Duration.ofMinutes(5), TimerState.RUNNING, deadlineElapsedMillis = 12_000),
            ClockTimer(
                102,
                "Pasta",
                Duration.ofMinutes(10),
                TimerState.PAUSED,
                pausedRemaining = Duration.ofMinutes(4),
            ),
        )

        assertEquals(timers, parseTimers(encodeTimers(timers)))
    }

    @Test
    fun legacySingleTimerRecordStillDecodes() {
        val timer = ClockTimer(103, "Legacy", Duration.ofSeconds(30), TimerState.RUNNING, 45_000)

        assertEquals(timer, parseTimer(encodeTimer(timer)))
    }
}
