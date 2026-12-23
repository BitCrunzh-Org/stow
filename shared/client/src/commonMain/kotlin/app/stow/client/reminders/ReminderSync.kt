package app.stow.client.reminders

import app.stow.client.sync.ShownPlan
import app.stow.client.views.LocalSnooze
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.TimeZone
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant

/**
 * Keeps the phone's notifications in step with the shown plan (plan 004
 * "reminders/ReminderSync.kt"; spec 004 AC-9, AC-22).
 *
 * Every reschedule hands the whole list from [planReminders] to the
 * [scheduler], for the current plan, its reminder settings, the zone and
 * now read at that moment and the phone's [snoozes]; stale notifications
 * drop out because they are not in the list. While the plan is not known
 * yet (null) nothing is replaced, so the last scheduled notifications keep
 * working offline.
 */
class ReminderSync(
    private val plans: StateFlow<ShownPlan?>,
    private val scheduler: ReminderScheduler,
    private val clock: Clock,
    private val zone: () -> TimeZone = { TimeZone.currentSystemDefault() },
    private val snoozes: suspend (ShownPlan) -> List<LocalSnooze> = { emptyList() },
) {
    private val lock = Mutex()

    /** Reschedules for the current plan (app start) and for every new plan, until the job is cancelled. */
    fun start(scope: CoroutineScope): Job =
        scope.launch {
            plans.filterNotNull().collect { scheduleFor(it) }
        }

    /** Reschedules now; the shells call it on a time-zone or clock change and after a reboot. */
    suspend fun reschedule() {
        plans.value?.let { scheduleFor(it) }
    }

    /**
     * The check when an alarm goes off (AC-22, Android): true when planning
     * for the current plan just before the notification's time still gives a
     * notification with the same id at the same time. Without a plan the phone
     * knows nothing newer, so the notification fires.
     */
    suspend fun shouldFire(notification: PlannedNotification): Boolean = current(notification) != null

    /**
     * The notification as the current plan gives it when its alarm goes off: planned again just before its
     * time, with the same id at the same time, so its text key follows the current settings and task (AC-7);
     * null when it should not fire any more (AC-22). Without a plan it is [notification] as scheduled.
     */
    suspend fun current(notification: PlannedNotification): PlannedNotification? {
        val plan = plans.value ?: return notification
        val justBefore = notification.at - 1.milliseconds
        return plan(plan, justBefore).firstOrNull { it.id == notification.id && it.at == notification.at }
    }

    private suspend fun scheduleFor(plan: ShownPlan) {
        lock.withLock { scheduler.replace(plan(plan, clock.now())) }
    }

    private suspend fun plan(
        plan: ShownPlan,
        now: Instant,
    ): List<PlannedNotification> = planReminders(plan, plan.reminders, zone(), now, snoozes(plan))
}
