package app.expressiveclock.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import app.expressiveclock.core.TimerState
import app.expressiveclock.data.ClockStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * The buttons on the notifications, and nothing else.
 *
 * Every one of these does exactly what the equivalent button in the app does, by writing the same
 * store, which is the reason the app needs no code to hear about it. `ClockStore` exposes flows,
 * the view model collects them, so pausing a timer from the shade updates the running screen
 * behind it with no broadcast, no binder and no event bus.
 */
class ClockActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        val id = intent.getLongExtra(AlarmReceiver.EXTRA_ID, -1L)
        // Older timer notifications used zero, and overlay buttons omit the ID.
        val expectedTimerId = if (id == 0L) -1L else id
        val token = intent.getStringExtra(AlarmService.EXTRA_RING_TOKEN)
        val now = SystemClock.elapsedRealtime()
        val pending = goAsync()
        CoroutineScope(Dispatchers.Main.immediate).launch {
            val store = ClockStore(app)
            try {
                when (intent.action) {
                    ACTION_SNOOZE -> if (AlarmService.finishAlarm(token)) snooze(app, store, id) else Unit
                    ACTION_DISMISS -> AlarmService.finishAlarm(token)
                    ACTION_TIMER_TOGGLE -> TimerScheduler.toggle(app, store)
                    ACTION_TIMER_PAUSE -> TimerScheduler.toggle(app, store, expectedTimerId, TimerState.RUNNING)
                    ACTION_TIMER_RESUME -> TimerScheduler.toggle(app, store, expectedTimerId, TimerState.PAUSED)
                    ACTION_TIMER_ADD -> TimerScheduler.addIncrement(app, store, background = true, expectedId = expectedTimerId)
                    ACTION_TIMER_CANCEL -> TimerScheduler.cancel(app, store, expectedTimerId)
                    ACTION_SW_TOGGLE -> StopwatchActions.toggle(app, store, now)
                    ACTION_SW_LAP -> StopwatchActions.lap(app, store, now)
                    ACTION_SW_RESET -> StopwatchActions.reset(app, store)
                }
            } finally {
                pending.finish()
            }
        }
    }

    private suspend fun snooze(context: Context, store: ClockStore, id: Long) {
        val minutes = store.settingsNow().alarms.snoozeMinutes
        val due = System.currentTimeMillis() + minutes * 60_000L
        val updated = store.updateAlarms { list -> list.map {
            // Re-arming matters for a one-shot: firing disabled it, and a snooze has to bring it
            // back or the second ring never happens.
            if (it.id == id) it.copy(snoozedUntilMillis = due, enabled = true) else it
        } }
        updated.firstOrNull { it.id == id }?.let { AlarmScheduler.schedule(context, it) }
    }

    companion object {
        const val ACTION_SNOOZE = "app.expressiveclock.SNOOZE"
        const val ACTION_DISMISS = "app.expressiveclock.DISMISS"
        const val ACTION_TIMER_TOGGLE = "app.expressiveclock.TIMER_TOGGLE"
        const val ACTION_TIMER_PAUSE = "app.expressiveclock.TIMER_PAUSE"
        const val ACTION_TIMER_RESUME = "app.expressiveclock.TIMER_RESUME"
        const val ACTION_TIMER_ADD = "app.expressiveclock.TIMER_ADD"
        const val ACTION_TIMER_CANCEL = "app.expressiveclock.TIMER_CANCEL"
        const val ACTION_SW_TOGGLE = "app.expressiveclock.SW_TOGGLE"
        const val ACTION_SW_LAP = "app.expressiveclock.SW_LAP"
        const val ACTION_SW_RESET = "app.expressiveclock.SW_RESET"
    }
}
