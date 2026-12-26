package app.stow.api

import app.stow.domain.BusyBlock
import app.stow.domain.CancelNearNextRepeat
import app.stow.domain.DayLimit
import app.stow.domain.DayLimits
import app.stow.domain.Energy
import app.stow.domain.IfNotDone
import app.stow.domain.MissedTasks
import app.stow.domain.OccurrenceStatus
import app.stow.domain.PreferredTime
import app.stow.domain.Priority
import app.stow.domain.RepeatRule
import app.stow.domain.Subtask
import app.stow.domain.Task
import app.stow.domain.TaskId
import app.stow.domain.TaskType
import app.stow.domain.TimeMode
import app.stow.domain.TimeRange
import app.stow.domain.TimesOfDay
import app.stow.domain.UserSettings
import app.stow.domain.WakingHours
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/** Shared values and helpers for the `shared/api` tests (spec 002 AC-12). */
internal object ApiFixtures {
    val MONDAY: LocalDate = LocalDate(2026, 12, 14)
    val TUESDAY: LocalDate = LocalDate(2026, 12, 15)
    val MADE_AT: Instant = Instant.parse("2026-12-15T07:30:00Z")
    const val TIME_ZONE = "Europe/Copenhagen"

    /** A task with every optional field filled, so nothing can be dropped silently (subtasks: spec 006 AC-1). */
    val fullTask: Task =
        Task(
            id = TaskId("task-dentist"),
            title = "Tandlæge",
            date = TUESDAY,
            type = TaskType.APPOINTMENT,
            timeMode = TimeMode.FIXED_TIME,
            time = LocalTime(8, 30),
            preferredTime = PreferredTime.MORNING,
            duration = 45.minutes,
            anchored = true,
            priority = Priority.HIGH,
            energy = Energy(3),
            restAfter = 15.minutes,
            repeat = RepeatRule.Weekdays(setOf(DayOfWeek.MONDAY, DayOfWeek.THURSDAY)),
            cancelNearNextRepeat = CancelNearNextRepeat.Days(2),
            doneBy = LocalDate(2026, 12, 20),
            autoMoveOff = true,
            alertHelperAfter = 90.minutes,
            ifNotDone = IfNotDone.TELL_HELPER,
            private = true,
            note = "Husk kortet",
            subtasks =
                listOf(
                    Subtask(id = "s-card", title = "Find sundhedskortet"),
                    Subtask(id = "s-bus", title = "Tag bus 5A"),
                ),
        )

    /** An open-for-the-day task with every optional field empty. */
    val plainTask: Task =
        Task.create(id = TaskId("task-laundry"), title = "Vasketøj", date = MONDAY, type = TaskType.HOUSEHOLD)

    val allRepeatRules: List<RepeatRule> =
        listOf(
            RepeatRule.None,
            RepeatRule.Daily,
            RepeatRule.Weekdays(setOf(DayOfWeek.TUESDAY, DayOfWeek.SATURDAY)),
            RepeatRule.EveryNDays(3),
            RepeatRule.MonthlyOnDay(31),
            RepeatRule.MonthlyLastDay,
            RepeatRule.Yearly,
        )

    val allCancelNearNextRepeat: List<CancelNearNextRepeat> =
        listOf(
            CancelNearNextRepeat.FollowUser,
            CancelNearNextRepeat.Off,
            CancelNearNextRepeat.Days(0),
            CancelNearNextRepeat.Days(4),
        )

    /** Settings that differ from the defaults everywhere, with a different day on Saturday. */
    val customSettings: UserSettings =
        UserSettings(
            gracePeriod = 45.minutes,
            wakingHours =
                WakingHours(
                    DayOfWeek.entries.associateWith { day ->
                        if (day == DayOfWeek.SATURDAY) {
                            TimeRange(LocalTime(10, 0), LocalTime(23, 30))
                        } else {
                            TimeRange(LocalTime(7, 0), LocalTime(21, 0))
                        }
                    },
                ),
            lookAheadDays = 21,
            autoMove = false,
            cancelNearNextRepeatDays = null,
            askAfterMoves = 5,
            lateMarkingDays = 7,
            timesOfDay =
                TimesOfDay(
                    morning = TimeRange(LocalTime(7, 0), LocalTime(11, 0)),
                    afternoon = TimeRange(LocalTime(11, 0), LocalTime(16, 0)),
                    evening = TimeRange(LocalTime(16, 0), LocalTime(21, 0)),
                ),
            missedTasks = MissedTasks.SAME_DAY,
        )

    /** Lower limits on work days than at the weekend. */
    val customLimits: DayLimits =
        DayLimits(
            DayOfWeek.entries.associateWith { day ->
                if (day == DayOfWeek.SATURDAY || day == DayOfWeek.SUNDAY) DayLimit(8, 6) else DayLimit(4, 3)
            },
        )

    /** School on weekdays with a winter holiday pause, and a Saturday job with no pause. */
    val customBusy: List<BusyBlock> =
        listOf(
            BusyBlock(
                days = setOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY),
                start = LocalTime(8, 0),
                end = LocalTime(14, 0),
                energy = 3,
                restAfter = 60.minutes,
                pauses = listOf(LocalDate(2026, 12, 21)..LocalDate(2027, 1, 3)),
            ),
            BusyBlock(
                days = setOf(DayOfWeek.SATURDAY),
                start = LocalTime(9, 30),
                end = LocalTime(12, 0),
                energy = 1,
            ),
        )

    val occurrenceDto: OccurrenceDto =
        OccurrenceDto(
            id = "occ-1",
            taskId = "task-dentist",
            repeatDate = MONDAY,
            date = TUESDAY,
            time = LocalTime(9, 0),
            status = OccurrenceStatus.PLANNED,
            moveCount = 1,
            handPlaced = false,
            waitingSince = null,
            notMoved = false,
            postponedTo = null,
        )

    val waitingOccurrenceDto: OccurrenceDto =
        occurrenceDto.copy(
            id = "occ-2",
            status = OccurrenceStatus.WAITING,
            time = null,
            waitingSince = LocalDateTime(2026, 12, 15, 10, 0),
        )

    val settingsDto: PlanSettingsDto =
        planSettingsDto(
            timeZone = TIME_ZONE,
            settings = customSettings,
            dayLimits = customLimits,
            busy = customBusy,
        )

    fun move(
        id: Long,
        to: MoveTargetDto,
        reason: MoveReasonDto,
        actor: ActorDto = ActorDto.PLANNER,
    ): MoveDto =
        MoveDto(
            id = id,
            taskId = "task-laundry",
            fromDate = MONDAY,
            fromTime = LocalTime(10, 0),
            to = to,
            reason = reason,
            actor = actor,
            madeAt = MADE_AT,
        )

    /** One move per target and per reason, made by the planner and by the user. */
    val allMoves: List<MoveDto> =
        listOf(
            move(1, MoveTargetDto.Slot(TUESDAY, LocalTime(10, 0)), MoveReasonDto.Automatic),
            move(2, MoveTargetDto.Slot(TUESDAY, null), MoveReasonDto.Push, ActorDto.USER),
            move(3, MoveTargetDto.Slot(LocalDate(2026, 12, 24), null), MoveReasonDto.ByHand, ActorDto.USER),
            move(4, MoveTargetDto.Slot(MONDAY, LocalTime(10, 0)), MoveReasonDto.Undo, ActorDto.USER),
            move(5, MoveTargetDto.Slot(TUESDAY, LocalTime(16, 0)), MoveReasonDto.MadeRoomFor("task-dentist")),
            move(6, MoveTargetDto.Waiting, MoveReasonDto.Automatic),
            move(7, MoveTargetDto.Cancelled, MoveReasonDto.NextRepeatArrived),
            move(8, MoveTargetDto.Cancelled, MoveReasonDto.NearNextRepeat(LocalDate(2026, 12, 21))),
            move(9, MoveTargetDto.Expired, MoveReasonDto.DoneByPassed),
            move(10, MoveTargetDto.Slot(TUESDAY, null), MoveReasonDto.Postponed, ActorDto.USER),
            move(11, MoveTargetDto.Waiting, MoveReasonDto.Postponed, ActorDto.USER),
        )

    val allSignals: List<SignalDto> =
        SignalKindDto.entries.map { kind -> SignalDto(kind = kind, taskId = "task-laundry", date = TUESDAY) }

    fun <T> roundTrip(
        serializer: KSerializer<T>,
        value: T,
    ): T = StowJson.decodeFromString(serializer, StowJson.encodeToString(serializer, value))

    /** The "type" discriminator [value] is written with. */
    fun <T> typeOf(
        serializer: KSerializer<T>,
        value: T,
    ): String =
        StowJson
            .parseToJsonElement(StowJson.encodeToString(serializer, value))
            .jsonObject
            .getValue("type")
            .jsonPrimitive
            .content

    fun <T> jsonObjectOf(
        serializer: KSerializer<T>,
        value: T,
    ): JsonObject = StowJson.parseToJsonElement(StowJson.encodeToString(serializer, value)).jsonObject
}
