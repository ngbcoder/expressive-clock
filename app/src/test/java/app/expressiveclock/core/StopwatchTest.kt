package app.expressiveclock.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration

class StopwatchTest {
    @Test fun firstStartUsesTheTapTimestamp() {
        val running = requireNotNull(Stopwatch().toggled(now = 1_000, expectedRunning = false))

        assertTrue(running.running)
        assertEquals(1_000L, running.startedAtElapsed)
        assertEquals(Duration.ZERO, running.elapsed(990))
        assertEquals(Duration.ofMillis(250), running.elapsed(1_250))
    }

    @Test fun staleStartCannotPauseOrRestartAnAlreadyRunningStopwatch() {
        val restored = Stopwatch(running = true, startedAtElapsed = 1_000)

        assertNull(restored.toggled(now = 1_500, expectedRunning = false))
        assertEquals(Duration.ofMillis(750), restored.elapsed(1_750))
    }

    @Test fun firstResumeUsesPersistedTimeAndLaps() {
        val running = Stopwatch(running = true, startedAtElapsed = 1_000)
        val withLap = requireNotNull(running.withLap(1_250))
        val paused = requireNotNull(withLap.toggled(now = 1_500, expectedRunning = true))
        val resumed = requireNotNull(paused.toggled(now = 5_000, expectedRunning = false))
        val secondLap = requireNotNull(resumed.withLap(5_200))

        assertFalse(paused.running)
        assertNull(paused.withLap(2_000))
        assertEquals(Duration.ofMillis(700), secondLap.elapsed(5_200))
        assertEquals(listOf(Duration.ofMillis(450), Duration.ofMillis(250)), secondLap.laps.map { it.split })
    }
}
