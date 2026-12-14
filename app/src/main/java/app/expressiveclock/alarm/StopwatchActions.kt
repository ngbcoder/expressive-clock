package app.expressiveclock.alarm

import android.content.Context
import app.expressiveclock.core.Stopwatch
import app.expressiveclock.data.ClockStore
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Serializes stopwatch edits and their notification effects across the app and receiver. */
internal object StopwatchActions {
    private val changes = Mutex()

    suspend fun toggle(context: Context, store: ClockStore, now: Long, expectedRunning: Boolean? = null) {
        changes.withLock {
            val next = store.stopwatchNow().toggled(now, expectedRunning) ?: return
            store.putStopwatch(next)
            Notifications.showStopwatch(context, next)
        }
    }

    suspend fun lap(context: Context, store: ClockStore, now: Long) {
        changes.withLock {
            val next = store.stopwatchNow().withLap(now) ?: return
            store.putStopwatch(next)
            Notifications.showStopwatch(context, next)
        }
    }

    suspend fun reset(context: Context, store: ClockStore) {
        changes.withLock {
            store.putStopwatch(Stopwatch())
            Notifications.hideStopwatch(context)
        }
    }
}
