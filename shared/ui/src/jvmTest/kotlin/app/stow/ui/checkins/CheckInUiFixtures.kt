package app.stow.ui.checkins

import app.stow.api.Action
import app.stow.api.OccurrenceDto
import app.stow.api.ReminderSettingsDto
import app.stow.api.RepeatRuleDto
import app.stow.api.SignalDto
import app.stow.api.SignalKindDto
import app.stow.api.TaskDto
import app.stow.client.store.ServerCopy
import app.stow.domain.FollowUpLevel
import app.stow.domain.IfNotDone
import app.stow.domain.Now
import app.stow.domain.OccurrenceStatus
import app.stow.ui.next.NextFixtures.TODAY
import app.stow.ui.next.NextFixtures.copyOf
import app.stow.ui.next.NextFixtures.fixedTask
import app.stow.ui.next.NextFixtures.occurrenceOf
import app.stow.ui.next.NextFixtures.openTask
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import kotlinx.datetime.toInstant
import kotlin.time.Instant

/**
 * Plans for the check-in card tests (spec 004 T-10). Today is Tuesday 15 December 2026 in Copenhagen, with
 * the default plan settings of [app.stow.ui.next.NextFixtures]: waking hours 08:00 to 22:00 every day and
 * late marking within 7 days. Task ids are `task-<name>`, occurrence ids `occ-<name>`.
 *
 * - [dentist]: an Anchored appointment ("Tandlæge") yesterday at 10:00 that ended Missed; its If not done
 *   is "Suggest a follow-up task" (the Appointment type's default, Tasks "Task types").
 * - [vacuum]: a daily task ("Støvsugning") open for the day, Planned today, with a `KEEPS_SLIDING` signal.
 * - [letter]: a one-off task ("Brev til kommunen") open for the day, Planned today, with a `KEEPS_SLIDING`
 *   signal.
 */
object CheckInUiFixtures {
    val zone: TimeZone = TimeZone.of("Europe/Copenhagen")

    val YESTERDAY: LocalDate = TODAY.minus(1, DateTimeUnit.DAY)

    /** The local time the action queue sees (the same moment as [instant]). */
    fun now(
        hour: Int,
        minute: Int = 0,
    ): Now = Now(TODAY, LocalTime(hour, minute))

    /** [hour]:[minute] today in Copenhagen. */
    fun instant(
        hour: Int,
        minute: Int = 0,
    ): Instant = LocalDateTime(TODAY, LocalTime(hour, minute)).toInstant(zone)

    val dentist: TaskDto =
        fixedTask("dentist", "Tandlæge", LocalTime(10, 0), anchored = true)
            .copy(date = YESTERDAY, ifNotDone = IfNotDone.SUGGEST_FOLLOW_UP)

    val vacuum: TaskDto = openTask("vacuum", "Støvsugning", repeat = RepeatRuleDto.Daily)

    val letter: TaskDto = openTask("letter", "Brev til kommunen")

    /** [task]'s occurrence yesterday, Missed. */
    fun missedYesterday(task: TaskDto): OccurrenceDto =
        occurrenceOf(task, OccurrenceStatus.MISSED).copy(date = YESTERDAY, repeatDate = YESTERDAY)

    /** [task]'s occurrence today, Planned, after three moves. */
    fun slidingToday(task: TaskDto): OccurrenceDto = occurrenceOf(task).copy(moveCount = 3)

    fun keepsSliding(task: TaskDto): SignalDto = SignalDto(SignalKindDto.KEEPS_SLIDING, task.id, TODAY)

    /** A server copy of [tasks] and [occurrences] at follow-up [level], with [signals]. */
    fun copyWith(
        tasks: List<TaskDto>,
        occurrences: List<OccurrenceDto>,
        level: FollowUpLevel = FollowUpLevel.LIGHT,
        signals: List<SignalDto> = emptyList(),
    ): ServerCopy =
        copyOf().copy(
            tasks = tasks,
            occurrences = occurrences,
            reminderSettings = ReminderSettingsDto(followUp = level),
            signals = signals,
        )

    /** The missed dentist appointment, with the If not done [ifNotDone] and [private] given. */
    fun appointmentCopy(
        level: FollowUpLevel = FollowUpLevel.LIGHT,
        ifNotDone: IfNotDone = IfNotDone.SUGGEST_FOLLOW_UP,
        private: Boolean = false,
    ): ServerCopy {
        val task = dentist.copy(ifNotDone = ifNotDone, private = private)
        return copyWith(listOf(task), listOf(missedYesterday(task)), level)
    }

    /** The two sliding tasks, each with its signal. */
    fun slidingCopy(level: FollowUpLevel = FollowUpLevel.LIGHT): ServerCopy =
        copyWith(
            tasks = listOf(vacuum, letter),
            occurrences = listOf(slidingToday(vacuum), slidingToday(letter)),
            level = level,
            signals = listOf(keepsSliding(vacuum), keepsSliding(letter)),
        )

    /** Only the actions of type [T] among [actions]. */
    inline fun <reified T : Action> List<Action>.only(): List<T> = filterIsInstance<T>()
}
