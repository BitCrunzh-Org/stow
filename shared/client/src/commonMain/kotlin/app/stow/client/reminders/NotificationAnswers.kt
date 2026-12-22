package app.stow.client.reminders

import app.stow.api.Action
import app.stow.api.OccurrenceDto
import app.stow.api.TaskDto
import app.stow.client.sync.ShownPlan
import app.stow.client.views.LocalSnooze
import app.stow.client.views.Postpone
import app.stow.client.views.PostponeEffect
import app.stow.domain.Now
import app.stow.domain.OccurrenceStatus
import kotlinx.coroutines.flow.StateFlow
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Clock

/**
 * Done and Postpone pressed on a notification (plan 004
 * "reminders/NotificationAnswers.kt"; spec 004 AC-13, AC-14).
 *
 * Done queues `MarkDone` for the notification's occurrence through [enqueue]
 * (the action queue, which works offline). Postpone follows [Postpone.later]:
 * a fixed-time reminder sends `PostponeReminder`, an open task's reminder is
 * a local snooze kept with [keepSnooze], after which the [reminders] are
 * rescheduled. A notification without the button, or for an occurrence the
 * plan no longer has as Planned, is answered with nothing (false).
 */
class NotificationAnswers(
    private val plans: StateFlow<ShownPlan?>,
    private val enqueue: suspend (Action) -> Action,
    private val keepSnooze: suspend (LocalSnooze, ShownPlan) -> Unit,
    private val reminders: ReminderSync,
    private val clock: Clock,
    private val zone: () -> TimeZone = { TimeZone.currentSystemDefault() },
) {
    /** Done: true when `MarkDone` was queued. */
    suspend fun done(notification: PlannedNotification): Boolean {
        val target = target(notification, NotificationAction.DONE) ?: return false
        val _ = enqueue(Action.MarkDone("", target.task.id, target.occurrence.repeatDate))
        return true
    }

    /** Postpone by [minutes] (15, 30 or 60): true when an action was queued or a snooze kept. */
    suspend fun postpone(
        notification: PlannedNotification,
        minutes: Int,
    ): Boolean {
        require(minutes in POSTPONE_MINUTES) { "Postpone is 15, 30 or 60 minutes" }
        val target = target(notification, NotificationAction.POSTPONE) ?: return false
        val local = clock.now().toLocalDateTime(zone())
        when (val effect = Postpone.later(target.task, target.occurrence, minutes, Now(local.date, local.time))) {
            is PostponeEffect.Send -> {
                val _ = enqueue(effect.action)
            }

            is PostponeEffect.Snooze -> {
                keepSnooze(effect.snooze, target.plan)
                reminders.reschedule()
            }
        }
        return true
    }

    private fun target(
        notification: PlannedNotification,
        action: NotificationAction,
    ): Target? {
        val plan = plans.value?.takeIf { action in notification.actions }
        val occurrence =
            plan?.occurrences?.firstOrNull {
                it.id == notification.occurrenceId && it.status == OccurrenceStatus.PLANNED
            }
        val task = occurrence?.let { found -> plan.tasks.firstOrNull { it.id == found.taskId } }
        return task?.let { Target(plan, it, occurrence) }
    }

    private class Target(
        val plan: ShownPlan,
        val task: TaskDto,
        val occurrence: OccurrenceDto,
    )

    private companion object {
        val POSTPONE_MINUTES = listOf(15, 30, 60)
    }
}
