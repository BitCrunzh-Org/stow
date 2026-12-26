package app.stow.api

import app.stow.domain.BusyBlock
import app.stow.domain.DayLimit
import app.stow.domain.DayLimits
import app.stow.domain.MissedTasks
import app.stow.domain.TimeRange
import app.stow.domain.TimesOfDay
import app.stow.domain.UserSettings
import app.stow.domain.WakingHours
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.serialization.Serializable
import kotlin.time.Duration.Companion.minutes

/**
 * The user's plan settings: IANA [timeZone], planner settings, day limits,
 * waking hours and busy time (AC-12, AC-15). [missedTasks] has a default so
 * settings written before it existed still read (spec 003 AC-41a).
 */
@Serializable
data class PlanSettingsDto(
    val timeZone: String,
    val gracePeriodMinutes: Int,
    val wakingHours: Map<DayOfWeek, TimeRangeDto>,
    val lookAheadDays: Int,
    val autoMove: Boolean,
    val cancelNearNextRepeatDays: Int?,
    val askAfterMoves: Int,
    val lateMarkingDays: Int,
    val timesOfDay: TimesOfDayDto,
    val dayLimits: Map<DayOfWeek, DayLimitDto>,
    val busy: List<BusyBlockDto>,
    val missedTasks: MissedTasks = MissedTasks.END_OF_DAY_EXCEPT_DUE_TODAY,
)

@Serializable
data class TimeRangeDto(
    val start: LocalTime,
    val end: LocalTime,
)

@Serializable
data class TimesOfDayDto(
    val morning: TimeRangeDto,
    val afternoon: TimeRangeDto,
    val evening: TimeRangeDto,
)

@Serializable
data class DayLimitDto(
    val energy: Int,
    val tasks: Int,
)

/**
 * Busy time on the wire. [title] (optional) and [private] have defaults so busy
 * time written before they existed still reads (spec 003 AC-50); the server
 * checks the title's length.
 */
@Serializable
data class BusyBlockDto(
    val days: List<DayOfWeek>,
    val start: LocalTime,
    val end: LocalTime,
    val energy: Int,
    val restAfterMinutes: Int,
    val pauses: List<PauseDto>,
    val title: String? = null,
    val private: Boolean = false,
)

/** A pause in busy time from [first] to [last], both included. */
@Serializable
data class PauseDto(
    val first: LocalDate,
    val last: LocalDate,
)

fun planSettingsDto(
    timeZone: String,
    settings: UserSettings,
    dayLimits: DayLimits,
    busy: List<BusyBlock>,
): PlanSettingsDto =
    PlanSettingsDto(
        timeZone = timeZone,
        gracePeriodMinutes = settings.gracePeriod.toMinutes(),
        wakingHours = settings.wakingHours.byDay.mapValues { it.value.toDto() },
        lookAheadDays = settings.lookAheadDays,
        autoMove = settings.autoMove,
        cancelNearNextRepeatDays = settings.cancelNearNextRepeatDays,
        askAfterMoves = settings.askAfterMoves,
        lateMarkingDays = settings.lateMarkingDays,
        timesOfDay =
            TimesOfDayDto(
                morning = settings.timesOfDay.morning.toDto(),
                afternoon = settings.timesOfDay.afternoon.toDto(),
                evening = settings.timesOfDay.evening.toDto(),
            ),
        dayLimits = dayLimits.byDay.mapValues { DayLimitDto(it.value.energy, it.value.tasks) },
        busy = busy.map { it.toDto() },
        missedTasks = settings.missedTasks,
    )

fun PlanSettingsDto.toUserSettings(): UserSettings =
    UserSettings(
        missedTasks = missedTasks,
        gracePeriod = gracePeriodMinutes.minutes,
        wakingHours = WakingHours(wakingHours.mapValues { it.value.toDomain() }),
        lookAheadDays = lookAheadDays,
        autoMove = autoMove,
        cancelNearNextRepeatDays = cancelNearNextRepeatDays,
        askAfterMoves = askAfterMoves,
        lateMarkingDays = lateMarkingDays,
        timesOfDay =
            TimesOfDay(
                morning = timesOfDay.morning.toDomain(),
                afternoon = timesOfDay.afternoon.toDomain(),
                evening = timesOfDay.evening.toDomain(),
            ),
    )

fun PlanSettingsDto.toDayLimits(): DayLimits = DayLimits(dayLimits.mapValues { it.value.toDomain() })

private fun DayLimitDto.toDomain(): DayLimit = DayLimit(energy, tasks)

fun PlanSettingsDto.toBusyBlocks(): List<BusyBlock> =
    busy.map { block ->
        BusyBlock(
            days = block.days.toSet(),
            start = block.start,
            end = block.end,
            energy = block.energy,
            restAfter = block.restAfterMinutes.minutes,
            pauses = block.pauses.map { it.first..it.last },
            title = block.title,
            private = block.private,
        )
    }

private fun TimeRange.toDto(): TimeRangeDto = TimeRangeDto(start, end)

private fun TimeRangeDto.toDomain(): TimeRange = TimeRange(start, end)

private fun BusyBlock.toDto(): BusyBlockDto =
    BusyBlockDto(
        days = days.sorted(),
        start = start,
        end = end,
        energy = energy,
        restAfterMinutes = restAfter.toMinutes(),
        pauses = pauses.map { PauseDto(it.start, it.endInclusive) },
        title = title,
        private = private,
    )
