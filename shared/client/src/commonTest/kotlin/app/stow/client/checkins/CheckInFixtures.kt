package app.stow.client.checkins

import app.stow.api.ActorDto
import app.stow.api.CheckInDto
import app.stow.api.MoveDto
import app.stow.api.MoveReasonDto
import app.stow.api.MoveTargetDto
import app.stow.api.OccurrenceDto
import app.stow.api.PlanSettingsDto
import app.stow.api.ReminderSettingsDto
import app.stow.api.SignalDto
import app.stow.api.TaskDto
import app.stow.api.TimeRangeDto
import app.stow.client.reminders.ReminderFixtures
import app.stow.client.store.StoreFixtures
import app.stow.client.sync.ShownPlan
import app.stow.domain.FollowUpLevel
import app.stow.domain.OccurrenceStatus
import app.stow.domain.TaskType
import app.stow.domain.TimeMode
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlin.time.Instant

/**
 * Plans for the morning note and check-in tests (spec 004 T-9), built on
 * [StoreFixtures] and [ReminderFixtures]: the week of Monday 14 December 2026,
 * waking hours 08:00 to 22:00 every day, late marking within 3 days. The
 * phone is in Copenhagen (a fixed UTC+01:00, so the tests also run on Wasm).
 * The plans hold ids and numbers the tests look at, never task text that a
 * test would print.
 */
object CheckInFixtures {
    val MONDAY: LocalDate = StoreFixtures.MONDAY
    val TUESDAY: LocalDate = StoreFixtures.TUESDAY
    val WEDNESDAY: LocalDate = StoreFixtures.WEDNESDAY
    val THURSDAY: LocalDate = ReminderFixtures.THURSDAY
    val FRIDAY: LocalDate = ReminderFixtures.FRIDAY

    /** Copenhagen in winter. */
    val zone: TimeZone = ReminderFixtures.zone

    /** The instant of [hour]:[minute] on [date] in [zone]. */
    fun at(
        date: LocalDate,
        hour: Int,
        minute: Int = 0,
    ): Instant {
        val instant = ReminderFixtures.at(date, hour, minute)
        return instant
    }

    /** An appointment on [date] at [hour]:00, Anchored unless [anchored] is false. */
    fun appointment(
        id: String,
        date: LocalDate,
        hour: Int = 10,
        anchored: Boolean = true,
    ): TaskDto {
        val task = ReminderFixtures.fixedTask(id, date, hour)
        return task.copy(type = TaskType.APPOINTMENT, anchored = anchored)
    }

    /** An Anchored fixed-time daily care task (medicine) on [date] at [hour]:00. */
    fun medicine(
        id: String,
        date: LocalDate,
        hour: Int = 9,
    ): TaskDto {
        val task = ReminderFixtures.fixedTask(id, date, hour)
        return task.copy(type = TaskType.DAILY_CARE, anchored = true, timeMode = TimeMode.FIXED_TIME)
    }

    /** A household task open for the day on [date]. */
    fun openTask(
        id: String,
        date: LocalDate,
    ): TaskDto {
        val task = ReminderFixtures.openTask(id, date)
        return task
    }

    /** The occurrence of [task] on [date] (its own day by default) with [status]. */
    fun occurrenceOf(
        task: TaskDto,
        date: LocalDate = task.date,
        status: OccurrenceStatus = OccurrenceStatus.PLANNED,
    ): OccurrenceDto {
        val occurrence = ReminderFixtures.occurrenceOf(task, date = date, status = status)
        return occurrence
    }

    /** A move of [taskId] made at [madeAt], by default the planner's automatic move to Thursday. */
    @Suppress("LongParameterList") // one parameter per part of a move the tests vary
    fun move(
        id: Long,
        taskId: String,
        madeAt: Instant,
        to: MoveTargetDto = MoveTargetDto.Slot(THURSDAY, null),
        reason: MoveReasonDto = MoveReasonDto.Automatic,
        actor: ActorDto = ActorDto.PLANNER,
    ): MoveDto {
        val move = StoreFixtures.move(id, taskId = taskId, to = to, reason = reason, actor = actor)
        return move.copy(madeAt = madeAt)
    }

    /** Plan settings where [day]'s waking hours run from [start] to [end]. */
    fun hoursOn(
        day: DayOfWeek,
        start: LocalTime,
        end: LocalTime,
    ): PlanSettingsDto {
        val settings = StoreFixtures.settings()
        return settings.copy(wakingHours = settings.wakingHours + (day to TimeRangeDto(start, end)))
    }

    /** The shown plan at follow-up [level]; [occurrences] default to one Planned occurrence per task. */
    @Suppress("LongParameterList") // one parameter per part of the shown plan
    fun plan(
        level: FollowUpLevel,
        tasks: List<TaskDto> = emptyList(),
        occurrences: List<OccurrenceDto> = tasks.map { occurrenceOf(it) },
        moves: List<MoveDto> = emptyList(),
        checkIns: List<CheckInDto> = emptyList(),
        signals: List<SignalDto> = emptyList(),
        settings: PlanSettingsDto = StoreFixtures.settings(),
    ): ShownPlan {
        val plan =
            ShownPlan(
                tasks = tasks,
                occurrences = occurrences,
                moves = moves,
                settings = settings,
                reminderSettings = ReminderSettingsDto(followUp = level),
                checkIns = checkIns,
                signals = signals,
            )
        return plan
    }
}
