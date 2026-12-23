package app.stow.client.reminders

import app.stow.api.toBusyBlocks
import app.stow.api.toUserSettings
import app.stow.client.sync.ShownPlan
import app.stow.client.views.LocalSnooze
import app.stow.domain.OccurrenceStatus
import app.stow.domain.ReminderSettings
import app.stow.domain.UserSettings
import kotlinx.datetime.TimeZone
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

/** How far ahead the phone plans notifications: 48 real hours (spec 004 AC-4). */
val REMINDER_WINDOW: Duration = 48.hours

/** At most this many notifications are planned; iOS allows 64 pending (spec 004 AC-4, ADR-0008). */
const val MAX_PLANNED_NOTIFICATIONS = 50

/**
 * Reminder planning (plan 004 "reminders/ReminderPlan.kt"; spec 004 AC-4,
 * AC-8): pure and deterministic, no I/O, time passed in.
 *
 * Only Planned occurrences whose task is in [plan] get notifications, on the
 * occurrence's own day and time. The grace period and waking hours come from
 * the plan settings, or [UserSettings.DEFAULT] before any are synced. The
 * result holds the notifications after [now] and within [REMINDER_WINDOW] of
 * it, the earliest [MAX_PLANNED_NOTIFICATIONS], in time order (ties by id),
 * so the order of the plan rows does not matter.
 *
 * Notifications stay inside the waking hours of their day (AC-5); a
 * postponed reminder fires at its postponed time and the phone's [snoozes]
 * move an open task's own reminder on the snoozed day (AC-6). Ids never
 * change with either. With [ReminderSettings.openTaskReminders] on, tasks
 * without a time also get one in a free slot of their day (AC-4a, see
 * [OpenTaskSlots]).
 *
 * The morning note and the check-in questions (AC-16, AC-17, AC-19; OQ-5)
 * come on top of the [MAX_PLANNED_NOTIFICATIONS] task reminders, at the
 * plan's follow-up level, in the same window (see [checkInNotifications]).
 */
fun planReminders(
    plan: ShownPlan,
    settings: ReminderSettings,
    zone: TimeZone,
    now: Instant,
    snoozes: List<LocalSnooze> = emptyList(),
): List<PlannedNotification> {
    val user = plan.settings?.toUserSettings() ?: UserSettings.DEFAULT
    val rules = ReminderRules(user, settings, zone, snoozes.associate { (it.occurrenceId to it.date) to it.until })
    val tasks = plan.tasks.associateBy { it.id }
    val planned =
        plan.occurrences
            .filter { it.status == OccurrenceStatus.PLANNED }
            .mapNotNull { occurrence -> tasks[occurrence.taskId]?.let { occurrence to it } }
    val openTasks = OpenTaskSlots(user.wakingHours, plan.settings?.toBusyBlocks().orEmpty(), settings, zone)
    val all =
        planned.flatMap { (occurrence, task) -> rules.forOccurrence(occurrence, task) } +
            rules.bundles(planned) +
            openTasks.notifications(planned, now)
    val end = now + REMINDER_WINDOW
    val order = compareBy<PlannedNotification> { it.at }.thenBy { it.id }
    val inWindow = { notification: PlannedNotification -> notification.at > now && notification.at < end }
    val reminders = all.filter(inWindow).sortedWith(order).take(MAX_PLANNED_NOTIFICATIONS)
    val checkIns = checkInNotifications(plan, settings, zone, now, end).filter(inWindow)
    return (reminders + checkIns).sortedWith(order)
}
