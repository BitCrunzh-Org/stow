package app.stow.client.reminders

import app.stow.api.PlanSettingsDto
import app.stow.api.TaskDto
import app.stow.api.TimeRangeDto
import app.stow.client.reminders.ReminderFixtures.THURSDAY
import app.stow.client.reminders.ReminderFixtures.at
import app.stow.client.reminders.ReminderFixtures.occurrenceId
import app.stow.client.reminders.ReminderFixtures.ofKind
import app.stow.client.reminders.ReminderFixtures.remind
import app.stow.client.store.StoreFixtures
import app.stow.client.sync.ShownPlan
import app.stow.domain.Priority
import app.stow.domain.ReminderSettings
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlin.time.Instant

/**
 * Helpers for the T-6a tests of reminders for tasks without a time (spec 004
 * AC-4a), on top of [ReminderFixtures]. The plan settings hold school
 * (busy time) Monday to Wednesday 08:00 to 14:00 with 60 minutes of rest
 * after it, so on Tuesday and Wednesday the first free slot is 15:00;
 * Thursday has no busy time. Waking hours are 08:00 to 22:00.
 */
object OpenTaskFixtures {
    /** Reminder settings with "remind me of tasks without a time" turned on; the bundle at 10:00. */
    val ON = ReminderSettings(openTaskReminders = true)

    /** Thursday 07:30, before any slot of the day. */
    val earlyThursday: Instant = at(THURSDAY, 7, 30)

    /** A household task open for the day with [priority]. */
    fun open(
        id: String,
        date: LocalDate = THURSDAY,
        priority: Priority = Priority.NORMAL,
    ): TaskDto = ReminderFixtures.openTask(id, date).copy(priority = priority)

    /** The plan settings with waking hours [start] to [end] on [day]. */
    fun wakingOn(
        day: DayOfWeek,
        start: LocalTime,
        end: LocalTime,
        base: PlanSettingsDto = StoreFixtures.settings(),
    ): PlanSettingsDto = base.copy(wakingHours = base.wakingHours + (day to TimeRangeDto(start, end)))

    /** The reminders for [plan] with the setting on (unless [settings] says otherwise). */
    fun remindOn(
        plan: ShownPlan,
        now: Instant = earlyThursday,
        settings: ReminderSettings = ON,
    ): List<PlannedNotification> = remind(plan, now = now, settings = settings)

    /** The reminders for tasks without a time, in list order. */
    fun List<PlannedNotification>.openTaskReminders(): List<PlannedNotification> = ofKind(NotificationKind.OPEN_TASK)

    /** The time of [task]'s reminder for a task without a time on its own day, or null if it has none. */
    fun List<PlannedNotification>.slotOf(task: TaskDto): Instant? =
        openTaskReminders().singleOrNull { it.occurrenceId == occurrenceId(task) }?.at

    /** The times of the reminders of [tasks], in the order of [tasks]. */
    fun List<PlannedNotification>.slotsOf(vararg tasks: TaskDto): List<Instant?> = tasks.map { slotOf(it) }
}
