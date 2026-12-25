package app.stow.client.store

import app.stow.api.ActorDto
import app.stow.api.BeforeDoneDto
import app.stow.api.BusyBlockDto
import app.stow.api.CancelNearNextRepeatDto
import app.stow.api.ChangeFeed
import app.stow.api.CheckInDto
import app.stow.api.DayLimitDto
import app.stow.api.MoveDto
import app.stow.api.MoveReasonDto
import app.stow.api.MoveTargetDto
import app.stow.api.OccurrenceDto
import app.stow.api.OccurrenceOverridesDto
import app.stow.api.PauseDto
import app.stow.api.PlanSettingsDto
import app.stow.api.ReminderSettingsDto
import app.stow.api.RepeatRuleDto
import app.stow.api.SignalDto
import app.stow.api.TaskDto
import app.stow.api.TimeRangeDto
import app.stow.api.TimesOfDayDto
import app.stow.api.Tombstone
import app.stow.api.ViewSettingsDto
import app.stow.domain.IfNotDone
import app.stow.domain.OccurrenceStatus
import app.stow.domain.PreferredTime
import app.stow.domain.Priority
import app.stow.domain.TaskType
import app.stow.domain.TimeMode
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlin.test.assertEquals
import kotlin.time.Instant

/** Plan data for the store tests: the week of Monday 14 December 2026. */
object StoreFixtures {
    val MONDAY: LocalDate = LocalDate(2026, 12, 14)
    val TUESDAY: LocalDate = LocalDate(2026, 12, 15)
    val WEDNESDAY: LocalDate = LocalDate(2026, 12, 16)

    /** Monday 08:00 in Copenhagen. */
    val FIRST_PULL: Instant = Instant.parse("2026-12-14T07:00:00Z")

    /** Monday 08:05 in Copenhagen. */
    val SECOND_PULL: Instant = Instant.parse("2026-12-14T07:05:00Z")

    /** An open-for-the-day household task with every optional field empty. */
    fun task(
        id: String,
        title: String = "Vasketøj",
        date: LocalDate = MONDAY,
    ): TaskDto =
        TaskDto(
            id = id,
            title = title,
            date = date,
            type = TaskType.HOUSEHOLD,
            timeMode = TimeMode.OPEN_FOR_DAY,
            time = null,
            preferredTime = PreferredTime.ANY,
            durationMinutes = 30,
            anchored = false,
            priority = Priority.NORMAL,
            energy = 2,
            restAfterMinutes = 0,
            repeat = RepeatRuleDto.None,
            cancelNearNextRepeat = CancelNearNextRepeatDto.FollowUser,
            doneBy = null,
            autoMoveOff = false,
            alertHelperAfterMinutes = null,
            ifNotDone = IfNotDone.NOTHING,
            private = false,
            note = null,
        )

    /** A private, Anchored dentist appointment with every optional field filled. */
    val fullTask: TaskDto =
        TaskDto(
            id = "task-dentist",
            title = "Tandlæge",
            date = TUESDAY,
            type = TaskType.APPOINTMENT,
            timeMode = TimeMode.FIXED_TIME,
            time = LocalTime(8, 30),
            preferredTime = PreferredTime.MORNING,
            durationMinutes = 45,
            anchored = true,
            priority = Priority.HIGH,
            energy = 3,
            restAfterMinutes = 15,
            repeat = RepeatRuleDto.Weekdays(listOf(DayOfWeek.MONDAY, DayOfWeek.THURSDAY)),
            cancelNearNextRepeat = CancelNearNextRepeatDto.Days(2),
            doneBy = LocalDate(2026, 12, 20),
            autoMoveOff = true,
            alertHelperAfterMinutes = 90,
            ifNotDone = IfNotDone.TELL_HELPER,
            private = true,
            note = "Husk kortet",
        )

    /** One task per repeat rule, so every rule is stored and read back. */
    val tasksWithEveryRepeatRule: List<TaskDto> =
        listOf(
            RepeatRuleDto.None,
            RepeatRuleDto.Daily,
            RepeatRuleDto.Weekdays(listOf(DayOfWeek.TUESDAY, DayOfWeek.SATURDAY)),
            RepeatRuleDto.EveryNDays(3),
            RepeatRuleDto.MonthlyOnDay(31),
            RepeatRuleDto.MonthlyLastDay,
            RepeatRuleDto.Yearly,
        ).mapIndexed { index, rule ->
            task("task-repeat-$index").copy(repeat = rule, cancelNearNextRepeat = CancelNearNextRepeatDto.Off)
        }

    fun occurrence(
        id: String,
        taskId: String,
        date: LocalDate = MONDAY,
        status: OccurrenceStatus = OccurrenceStatus.PLANNED,
    ): OccurrenceDto =
        OccurrenceDto(
            id = id,
            taskId = taskId,
            repeatDate = date,
            date = date,
            time = null,
            status = status,
            moveCount = 0,
            handPlaced = false,
            waitingSince = null,
            notMoved = false,
            postponedTo = null,
        )

    /** A waiting occurrence with every optional field filled, also the values changed for this time (AC-48). */
    val fullOccurrence: OccurrenceDto =
        OccurrenceDto(
            id = "occ-full",
            taskId = "task-dentist",
            repeatDate = MONDAY,
            date = TUESDAY,
            time = LocalTime(9, 0),
            status = OccurrenceStatus.WAITING,
            moveCount = 3,
            handPlaced = true,
            waitingSince = LocalDateTime(2026, 12, 15, 10, 0),
            notMoved = true,
            postponedTo = LocalTime(9, 30),
            ignoresDoneBy = true,
            overrides =
                OccurrenceOverridesDto(
                    title = "Tandlæge – tag bussen",
                    energy = 2,
                    durationMinutes = 90,
                    note = "Husk kortet",
                ),
            // T-42 (AC-39a).
            beforeDone = BeforeDoneDto(OccurrenceStatus.WAITING, LocalDateTime(2026, 12, 15, 10, 0)),
            takenBackAt = LocalDateTime(2026, 12, 15, 14, 0, 30),
        )

    fun move(
        id: Long,
        taskId: String = "task-laundry",
        to: MoveTargetDto = MoveTargetDto.Slot(TUESDAY, null),
        reason: MoveReasonDto = MoveReasonDto.Automatic,
        actor: ActorDto = ActorDto.PLANNER,
    ): MoveDto =
        MoveDto(
            id = id,
            taskId = taskId,
            fromDate = MONDAY,
            fromTime = LocalTime(10, 0),
            to = to,
            reason = reason,
            actor = actor,
            madeAt = FIRST_PULL,
        )

    /** One move per target and per reason, by the planner and by the user. */
    val movesOfEveryKind: List<MoveDto> =
        listOf(
            move(101, to = MoveTargetDto.Slot(TUESDAY, LocalTime(10, 0)), reason = MoveReasonDto.Automatic),
            move(102, reason = MoveReasonDto.Push, actor = ActorDto.USER),
            move(103, to = MoveTargetDto.Slot(WEDNESDAY, null), reason = MoveReasonDto.ByHand, actor = ActorDto.USER),
            move(104, reason = MoveReasonDto.Undo, actor = ActorDto.USER),
            move(105, reason = MoveReasonDto.MadeRoomFor("task-dentist")),
            move(106, to = MoveTargetDto.Waiting),
            move(107, to = MoveTargetDto.Cancelled, reason = MoveReasonDto.NextRepeatArrived),
            move(108, to = MoveTargetDto.Cancelled, reason = MoveReasonDto.NearNextRepeat(LocalDate(2026, 12, 21))),
            move(109, to = MoveTargetDto.Expired, reason = MoveReasonDto.DoneByPassed),
            move(110, reason = MoveReasonDto.Postponed, actor = ActorDto.USER),
            move(111, to = MoveTargetDto.Waiting, reason = MoveReasonDto.Postponed, actor = ActorDto.USER),
        )

    private fun range(
        startHour: Int,
        endHour: Int,
    ): TimeRangeDto = TimeRangeDto(LocalTime(startHour, 0), LocalTime(endHour, 0))

    /** Plan settings in Copenhagen with school on weekdays and a winter-holiday pause. */
    fun settings(
        timeZone: String = "Europe/Copenhagen",
        energyPerDay: Int = 8,
    ): PlanSettingsDto =
        PlanSettingsDto(
            timeZone = timeZone,
            gracePeriodMinutes = 60,
            wakingHours = DayOfWeek.entries.associateWith { range(8, 22) },
            lookAheadDays = 14,
            autoMove = true,
            cancelNearNextRepeatDays = 2,
            askAfterMoves = 3,
            lateMarkingDays = 3,
            timesOfDay = TimesOfDayDto(range(8, 12), range(12, 17), range(17, 22)),
            dayLimits = DayOfWeek.entries.associateWith { DayLimitDto(energy = energyPerDay, tasks = 6) },
            busy =
                listOf(
                    BusyBlockDto(
                        days = listOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY),
                        start = LocalTime(8, 0),
                        end = LocalTime(14, 0),
                        energy = 3,
                        restAfterMinutes = 60,
                        pauses = listOf(PauseDto(LocalDate(2026, 12, 21), LocalDate(2027, 1, 3))),
                    ),
                ),
        )

    @Suppress("LongParameterList") // one parameter per part of the feed
    fun feed(
        cursor: Long,
        tasks: List<TaskDto> = emptyList(),
        occurrences: List<OccurrenceDto> = emptyList(),
        moves: List<MoveDto> = emptyList(),
        settings: PlanSettingsDto? = null,
        tombstones: List<Tombstone> = emptyList(),
        viewSettings: ViewSettingsDto? = null,
        reminderSettings: ReminderSettingsDto? = null,
        checkIns: List<CheckInDto> = emptyList(),
        signals: List<SignalDto> = emptyList(),
    ): ChangeFeed =
        ChangeFeed(
            cursor = cursor,
            tasks = tasks,
            occurrences = occurrences,
            moves = moves,
            settings = settings,
            tombstones = tombstones,
            viewSettings = viewSettings,
            reminderSettings = reminderSettings,
            checkIns = checkIns,
            signals = signals,
        )

    /**
     * Monday's plan: laundry and the dentist, three occurrences, two moves and
     * the plan settings, at cursor 10.
     */
    val mondaySnapshot: ChangeFeed =
        feed(
            cursor = 10,
            tasks = listOf(task("task-laundry"), fullTask),
            occurrences =
                listOf(
                    occurrence("occ-laundry-mon", "task-laundry"),
                    occurrence("occ-dentist-tue", "task-dentist", date = TUESDAY),
                    occurrence("occ-dentist-wed", "task-dentist", date = WEDNESDAY),
                ),
            moves = listOf(move(1), move(2, taskId = "task-dentist")),
            settings = settings(),
        )
}

/** Compares the server copy with [expected] without caring about row order. */
fun assertCopyEquals(
    expected: ChangeFeed,
    actual: ServerCopy,
) {
    assertEquals(expected.tasks.sortedBy { it.id }, actual.tasks.sortedBy { it.id }, "tasks")
    assertEquals(expected.occurrences.sortedBy { it.id }, actual.occurrences.sortedBy { it.id }, "occurrences")
    assertEquals(expected.moves.sortedBy { it.id }, actual.moves.sortedBy { it.id }, "moves")
    assertEquals(expected.settings, actual.settings, "plan settings")
    assertEquals(expected.viewSettings, actual.viewSettings, "view settings")
    // Slice 004 T-4: the copy also keeps reminder settings, check-ins and signals.
    assertEquals(expected.reminderSettings, actual.reminderSettings, "reminder settings")
    assertEquals(expected.checkIns.toSet(), actual.checkIns.toSet(), "check-ins")
    assertEquals(expected.signals.toSet(), actual.signals.toSet(), "signals")
}
