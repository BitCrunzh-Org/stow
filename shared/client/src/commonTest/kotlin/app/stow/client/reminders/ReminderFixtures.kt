package app.stow.client.reminders

import app.stow.api.OccurrenceDto
import app.stow.api.OccurrenceOverridesDto
import app.stow.api.PlanSettingsDto
import app.stow.api.TaskDto
import app.stow.client.store.StoreFixtures
import app.stow.client.sync.ShownPlan
import app.stow.client.views.LocalSnooze
import app.stow.domain.OccurrenceStatus
import app.stow.domain.RemindBefore
import app.stow.domain.ReminderSettings
import app.stow.domain.TaskType
import app.stow.domain.TimeMode
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.UtcOffset
import kotlinx.datetime.asTimeZone
import kotlinx.datetime.toInstant
import kotlin.time.Instant

/**
 * Plans for the reminder planning tests (spec 004 T-5), built on
 * [StoreFixtures]: the week of Monday 14 December 2026, waking hours 08:00 to
 * 22:00 every day, a grace period of 30 minutes after the
 * task's 30 minutes. The phone is in Copenhagen,
 * which is UTC+01:00 in December; a fixed offset is used so the tests also
 * run where there is no time-zone database (Wasm). Unless a test says
 * otherwise, it is Tuesday 15 December at 07:30, before any reminder.
 */
object ReminderFixtures {
    val TUESDAY: LocalDate = StoreFixtures.TUESDAY
    val WEDNESDAY: LocalDate = StoreFixtures.WEDNESDAY
    val THURSDAY: LocalDate = LocalDate(2026, 12, 17)
    val FRIDAY: LocalDate = LocalDate(2026, 12, 18)

    /** Copenhagen in winter. */
    val zone: TimeZone = UtcOffset(hours = 1).asTimeZone()

    /** The instant of [hour]:[minute] on [date] in [zone]. */
    fun at(
        date: LocalDate,
        hour: Int,
        minute: Int = 0,
    ): Instant = LocalDateTime(date, LocalTime(hour, minute)).toInstant(zone)

    /** Tuesday 07:30, before any reminder of the day. */
    val earlyTuesday: Instant = at(TUESDAY, 7, 30)

    /** A fixed-time task (an appointment) on [date] at [hour]:[minute]. */
    fun fixedTask(
        id: String,
        date: LocalDate,
        hour: Int,
        minute: Int = 0,
        remindBefore: RemindBefore = RemindBefore.AT_TIME,
    ): TaskDto =
        StoreFixtures.task("task-$id", title = id, date = date).copy(
            type = TaskType.APPOINTMENT,
            timeMode = TimeMode.FIXED_TIME,
            time = LocalTime(hour, minute),
            remindBefore = remindBefore,
        )

    /** A household task open for the day on [date], with an optional own reminder. */
    fun openTask(
        id: String,
        date: LocalDate,
        ownReminder: LocalTime? = null,
    ): TaskDto = StoreFixtures.task("task-$id", title = id, date = date).copy(ownReminder = ownReminder)

    /** A birthday (open for the day, Anchored) on [date]. */
    fun birthdayTask(
        id: String,
        date: LocalDate,
    ): TaskDto =
        StoreFixtures.task("task-$id", title = id, date = date).copy(
            type = TaskType.BIRTHDAY,
            anchored = true,
            energy = 1,
        )

    /**
     * The occurrence of [task] with id `occ-<task id without "task-">-<date>`,
     * on [date] at [time] (by default the task's own day and time).
     */
    fun occurrenceOf(
        task: TaskDto,
        date: LocalDate = task.date,
        time: LocalTime? = task.time,
        status: OccurrenceStatus = OccurrenceStatus.PLANNED,
        overrides: OccurrenceOverridesDto? = null,
    ): OccurrenceDto =
        StoreFixtures
            .occurrence(occurrenceId(task, date), task.id, date = date, status = status)
            .copy(time = time, overrides = overrides)

    fun occurrenceId(
        task: TaskDto,
        date: LocalDate = task.date,
    ): String = "occ-${task.id.removePrefix("task-")}-$date"

    /** The shown plan holding [tasks] and [occurrences], with no moves. */
    fun plan(
        tasks: List<TaskDto>,
        occurrences: List<OccurrenceDto>,
        settings: PlanSettingsDto? = StoreFixtures.settings(),
    ): ShownPlan = ShownPlan(tasks, occurrences, emptyList(), settings)

    /** The shown plan with one Planned occurrence of each of [tasks] on its own day and time. */
    fun planOf(vararg tasks: TaskDto): ShownPlan = plan(tasks.toList(), tasks.map { occurrenceOf(it) })

    /** The notifications for [plan] at [now] in [zone] with [settings] and the phone's [snoozes] (T-6). */
    fun remind(
        plan: ShownPlan,
        now: Instant = earlyTuesday,
        settings: ReminderSettings = ReminderSettings(),
        snoozes: List<LocalSnooze> = emptyList(),
    ): List<PlannedNotification> {
        val result = planReminders(plan = plan, settings = settings, zone = zone, now = now, snoozes = snoozes)
        return result
    }

    /** The times of the notifications of [kind], in list order. */
    fun List<PlannedNotification>.timesOf(kind: NotificationKind): List<Instant> = ofKind(kind).map { it.at }

    /** The notifications of [kind], in list order. */
    fun List<PlannedNotification>.ofKind(kind: NotificationKind): List<PlannedNotification> = filter { it.kind == kind }
}
