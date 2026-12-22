package app.stow.client.reminders

import app.stow.api.toUserSettings
import app.stow.client.sync.ShownPlan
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
 * The plan's `viewPrefs` and `snoozes` parameters belong to waking hours,
 * postpone and snooze (T-6) and are added with that task, which uses them.
 */
fun planReminders(
    plan: ShownPlan,
    settings: ReminderSettings,
    zone: TimeZone,
    now: Instant,
): List<PlannedNotification> {
    val rules = ReminderRules(plan.settings?.toUserSettings() ?: UserSettings.DEFAULT, settings, zone)
    val tasks = plan.tasks.associateBy { it.id }
    val planned =
        plan.occurrences
            .filter { it.status == OccurrenceStatus.PLANNED }
            .mapNotNull { occurrence -> tasks[occurrence.taskId]?.let { occurrence to it } }
    val all = planned.flatMap { (occurrence, task) -> rules.forOccurrence(occurrence, task) } + rules.bundles(planned)
    val end = now + REMINDER_WINDOW
    return all
        .filter { it.at > now && it.at < end }
        .sortedWith(compareBy<PlannedNotification> { it.at }.thenBy { it.id })
        .take(MAX_PLANNED_NOTIFICATIONS)
}
