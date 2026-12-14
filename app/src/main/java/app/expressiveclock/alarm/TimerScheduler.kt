package app.expressiveclock.alarm

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.core.content.getSystemService
import app.expressiveclock.core.ClockTimer
import app.expressiveclock.core.TimerState
import app.expressiveclock.data.ClockStore
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Keeps each timer's expiry alarm and notification in step with its persisted state.
 *
 * Alarms use elapsed time because changing the wall clock must not shorten a countdown.
 */
object TimerScheduler {

    private val changes = Mutex()

    internal suspend fun start(context: Context, store: ClockStore, timer: ClockTimer) {
        changes.withLock {
            store.updateTimers { it + timer }
            sync(context, timer)
        }
    }

    internal suspend fun toggle(
        context: Context,
        store: ClockStore,
        expectedId: Long = -1L,
        expectedState: TimerState? = null,
    ) {
        changes.withLock {
            val current = store.timersNow().selectTimer(expectedId) ?: return
            if (expectedState != null && current.state != expectedState) return
            val now = SystemClock.elapsedRealtime()
            val next = when (current.state) {
                TimerState.RUNNING -> {
                    val remaining = current.remaining(now)
                    if (remaining.isZero) return
                    current.copy(state = TimerState.PAUSED, pausedRemaining = remaining)
                }
                TimerState.PAUSED -> current.copy(state = TimerState.RUNNING,
                    deadlineElapsedMillis = now + current.pausedRemaining.toMillis())
                else -> return
            }
            store.updateTimers { timers -> timers.map { if (it.id == current.id) next else it } }
            sync(context, next)
        }
    }

    internal suspend fun cancel(context: Context, store: ClockStore, expectedId: Long = -1L) {
        changes.withLock {
            val current = store.timersNow().selectTimer(expectedId) ?: return
            store.updateTimers { timers -> timers.filterNot { it.id == current.id } }
            AlarmService.finishTimer(current.id)
            cancelSchedule(context, current.id)
            Notifications.hideTimer(context, current.id)
        }
    }

    internal suspend fun addIncrement(
        context: Context,
        store: ClockStore,
        background: Boolean,
        expectedId: Long = -1L,
    ) {
        changes.withLock {
            val current = store.timersNow().selectTimer(expectedId) ?: return
            if (current.state == TimerState.FINISHED) return
            val timer = store.addTimerIncrement(current.id, background) ?: return
            sync(context, timer)
        }
    }

    internal suspend fun expire(context: Context, store: ClockStore, id: Long) {
        changes.withLock {
            val timer = store.timersNow().firstOrNull { it.id == id } ?: return
            if (timer.state != TimerState.RUNNING) return
            if (!timer.remaining(SystemClock.elapsedRealtime()).isZero) {
                sync(context, timer)
                return
            }
            val finished = timer.copy(state = TimerState.FINISHED)
            store.updateTimers { timers -> timers.map { if (it.id == id) finished else it } }
            Notifications.hideTimer(context, id)
            ContextCompat.startForegroundService(
                context,
                Intent(context, AlarmService::class.java)
                    .setAction(AlarmService.ACTION_START_TIMER)
                    .putExtra(AlarmReceiver.EXTRA_ID, id),
            )
        }
    }

    internal suspend fun refreshIncrementLabel(context: Context, store: ClockStore) {
        changes.withLock {
            val increment = store.settingsNow().timers.backgroundIncrementSeconds
            store.timersNow().filter { it.state != TimerState.FINISHED }
                .forEach { Notifications.showTimer(context, it, increment) }
        }
    }

    internal fun clearLegacySchedule(context: Context) {
        val am = context.getSystemService<AlarmManager>() ?: return
        val legacy = PendingIntent.getBroadcast(
            context,
            900,
            Intent(context, AlarmReceiver::class.java).setAction(AlarmReceiver.ACTION_TIMER_EXPIRED),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        am.cancel(legacy)
        legacy.cancel()
        Notifications.hideLegacyTimer(context)
    }

    suspend fun sync(context: Context, timer: ClockTimer) {
        val am = context.getSystemService<AlarmManager>() ?: return
        val pi = expiryIntent(context, timer.id)
        am.cancel(pi)

        if (timer.state == TimerState.FINISHED) {
            Notifications.hideTimer(context, timer.id)
            return
        }
        if (timer.state == TimerState.RUNNING) {
            val at = timer.deadlineElapsedMillis
            if (at > SystemClock.elapsedRealtime()) {
                // setAlarmClock is not quota-limited like setExactAndAllowWhileIdle.
                val inMillis = at - SystemClock.elapsedRealtime()
                val show = Notifications.openApp(context, Notifications.TAB_TIMERS)
                am.setAlarmClock(
                    AlarmManager.AlarmClockInfo(System.currentTimeMillis() + inMillis, show),
                    pi,
                )
            }
        }
        val increment = ClockStore(context).settingsNow().timers.backgroundIncrementSeconds
        Notifications.showTimer(context, timer, increment)
    }

    private fun cancelSchedule(context: Context, id: Long) {
        val am = context.getSystemService<AlarmManager>() ?: return
        am.cancel(expiryIntent(context, id))
    }

    private fun expiryIntent(context: Context, id: Long): PendingIntent = PendingIntent.getBroadcast(
        context,
        id.toInt(),
        Intent(context, AlarmReceiver::class.java)
            .setAction(AlarmReceiver.ACTION_TIMER_EXPIRED)
            .setData(android.net.Uri.parse("expressiveclock://timer-expired/$id"))
            .putExtra(AlarmReceiver.EXTRA_ID, id),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun List<ClockTimer>.selectTimer(id: Long): ClockTimer? =
        if (id == -1L) {
            firstOrNull { it.state == TimerState.RUNNING }
                ?: firstOrNull { it.state == TimerState.PAUSED }
                ?: firstOrNull()
        }
        else firstOrNull { it.id == id }
}
