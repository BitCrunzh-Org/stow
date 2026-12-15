package app.stow.api

import app.stow.api.ApiFixtures.MONDAY
import app.stow.api.ApiFixtures.TIME_ZONE
import app.stow.api.ApiFixtures.TUESDAY
import app.stow.api.ApiFixtures.roundTrip
import app.stow.domain.BusyBlock
import app.stow.domain.DayLimit
import app.stow.domain.DayLimits
import app.stow.domain.Occurrence
import app.stow.domain.OccurrenceStatus
import app.stow.domain.RepeatRule
import app.stow.domain.Task
import app.stow.domain.TaskId
import app.stow.domain.TaskType
import app.stow.domain.TimeMode
import app.stow.domain.UserSettings
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.serialization.builtins.ListSerializer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

/**
 * T-3 (spec 002 AC-12): the JSON types for tasks, occurrences, plan settings,
 * moves and signals survive a JSON round trip unchanged, and the mappers to
 * and from `app.stow.domain` lose nothing (domain -> DTO -> JSON -> DTO -> domain).
 */
class DtoTest {
    private fun taskThroughJson(task: Task): Task = roundTrip(TaskDto.serializer(), task.toDto()).toDomain()

    // Tasks

    @Test
    fun `AC-12 a task with every field filled survives the trip through JSON`() {
        assertEquals(ApiFixtures.fullTask, taskThroughJson(ApiFixtures.fullTask))
    }

    @Test
    fun `AC-12 an open-for-the-day task with no time and no optional fields survives the trip`() {
        val task = ApiFixtures.plainTask

        val back = taskThroughJson(task)

        assertEquals(task, back)
        assertEquals(TimeMode.OPEN_FOR_DAY, back.timeMode)
        assertNull(back.time)
        assertNull(back.doneBy)
        assertNull(back.note)
        assertNull(back.alertHelperAfter)
    }

    @Test
    fun `AC-12 a task of every task type with its type defaults survives the trip`() {
        TaskType.entries.forEach { type ->
            val task =
                Task.create(
                    id = TaskId("task-$type"),
                    title = "Opgave $type",
                    date = MONDAY,
                    type = type,
                    time = LocalTime(9, 0),
                )

            assertEquals(task, taskThroughJson(task), "task type $type")
        }
    }

    @Test
    fun `AC-12 a task with every repeat rule survives the trip`() {
        ApiFixtures.allRepeatRules.forEach { rule ->
            val task = ApiFixtures.plainTask.copy(repeat = rule)

            assertEquals(task, taskThroughJson(task), "repeat $rule")
        }
    }

    @Test
    fun `AC-12 monthly on the 31st stays distinct from monthly on the last day`() {
        val on31 = ApiFixtures.plainTask.copy(repeat = RepeatRule.MonthlyOnDay(31))
        val lastDay = ApiFixtures.plainTask.copy(repeat = RepeatRule.MonthlyLastDay)

        assertEquals(RepeatRule.MonthlyOnDay(31), taskThroughJson(on31).repeat)
        assertEquals(RepeatRule.MonthlyLastDay, taskThroughJson(lastDay).repeat)
    }

    @Test
    fun `AC-12 a task with every cancel near next repeat setting survives the trip`() {
        ApiFixtures.allCancelNearNextRepeat.forEach { setting ->
            val task = ApiFixtures.plainTask.copy(cancelNearNextRepeat = setting)

            assertEquals(task, taskThroughJson(task), "cancel near next repeat $setting")
        }
    }

    @Test
    fun `AC-12 a private task with a Done by day keeps both on the trip`() {
        val task = ApiFixtures.plainTask.copy(private = true, doneBy = LocalDate(2026, 12, 31))

        val back = taskThroughJson(task)

        assertEquals(true, back.private)
        assertEquals(LocalDate(2026, 12, 31), back.doneBy)
    }

    @Test
    fun `AC-12 a task DTO with an energy outside 1 to 3 is refused when mapped to the domain`() {
        val bad = ApiFixtures.fullTask.toDto().copy(energy = 4)

        assertFailsWith<IllegalArgumentException> { bad.toDomain() }
    }

    // Occurrences

    @Test
    fun `AC-12 an occurrence in every status survives the trip and keeps its id and repeat date`() {
        OccurrenceStatus.entries.forEach { status ->
            val occurrence =
                Occurrence(
                    taskId = TaskId("task-laundry"),
                    date = TUESDAY,
                    time = LocalTime(10, 30),
                    status = status,
                    moveCount = 2,
                    handPlaced = true,
                    notMoved = true,
                    postponedTo = LocalTime(11, 0),
                )

            val dto = roundTrip(OccurrenceDto.serializer(), occurrence.toDto(id = "occ-$status", repeatDate = MONDAY))

            assertEquals("occ-$status", dto.id, "status $status")
            assertEquals(MONDAY, dto.repeatDate, "status $status")
            assertEquals(occurrence, dto.toDomain(), "status $status")
        }
    }

    @Test
    fun `AC-12 a waiting occurrence keeps the time it started waiting on the trip`() {
        val occurrence =
            Occurrence(
                taskId = TaskId("task-laundry"),
                date = MONDAY,
                time = null,
                status = OccurrenceStatus.WAITING,
                waitingSince = LocalDateTime(2026, 12, 14, 18, 45),
            )

        val back = roundTrip(OccurrenceDto.serializer(), occurrence.toDto(id = "occ-w", repeatDate = MONDAY)).toDomain()

        assertEquals(occurrence, back)
    }

    @Test
    fun `AC-12 a moved occurrence keeps its move count and moved status on the trip`() {
        val occurrence =
            Occurrence(
                taskId = TaskId("task-laundry"),
                date = TUESDAY,
                time = null,
                status = OccurrenceStatus.MOVED,
                moveCount = 3,
            )

        val back = roundTrip(OccurrenceDto.serializer(), occurrence.toDto(id = "occ-m", repeatDate = MONDAY)).toDomain()

        assertEquals(occurrence, back)
    }

    @Test
    fun `AC-12 occurrence DTOs survive the trip unchanged`() {
        val list = listOf(ApiFixtures.occurrenceDto, ApiFixtures.waitingOccurrenceDto)

        assertEquals(list, roundTrip(ListSerializer(OccurrenceDto.serializer()), list))
    }

    // Plan settings

    @Test
    fun `AC-12 plan settings keep the user's IANA time zone on the trip`() {
        val back = roundTrip(PlanSettingsDto.serializer(), ApiFixtures.settingsDto)

        assertEquals(TIME_ZONE, back.timeZone)
        assertEquals(ApiFixtures.settingsDto, back)
    }

    @Test
    fun `AC-12 custom settings with waking hours per weekday survive the trip`() {
        val back = roundTrip(PlanSettingsDto.serializer(), ApiFixtures.settingsDto)

        assertEquals(ApiFixtures.customSettings, back.toUserSettings())
    }

    @Test
    fun `AC-12 the default settings with cancel near next repeat on survive the trip`() {
        val limits = DayLimits.everyDay(DayLimit(6, 5))
        val dto = planSettingsDto(TIME_ZONE, UserSettings.DEFAULT, limits, emptyList())

        val back = roundTrip(PlanSettingsDto.serializer(), dto)

        assertEquals(UserSettings.DEFAULT, back.toUserSettings())
        assertEquals(limits, back.toDayLimits())
        assertEquals(emptyList(), back.toBusyBlocks())
    }

    @Test
    fun `AC-12 day limits that differ per weekday survive the trip`() {
        val back = roundTrip(PlanSettingsDto.serializer(), ApiFixtures.settingsDto)

        assertEquals(ApiFixtures.customLimits, back.toDayLimits())
    }

    @Test
    fun `AC-12 busy time with rest after and a pause survives the trip`() {
        val back = roundTrip(PlanSettingsDto.serializer(), ApiFixtures.settingsDto).toBusyBlocks()

        assertEquals(ApiFixtures.customBusy.map(::busyFacts), back.map(::busyFacts))
    }

    // Moves, signals and the account

    @Test
    fun `AC-12 moves to every target for every reason by planner and user survive the trip`() {
        val moves = ApiFixtures.allMoves

        assertEquals(moves, roundTrip(ListSerializer(MoveDto.serializer()), moves))
    }

    @Test
    fun `AC-12 a move is written with ISO dates and times and an ISO UTC instant`() {
        val json = ApiFixtures.jsonObjectOf(MoveDto.serializer(), ApiFixtures.allMoves.first())

        val expected =
            StowJson.parseToJsonElement(
                """
                {"id":1,"taskId":"task-laundry","fromDate":"2026-12-14","fromTime":"10:00",
                 "to":{"type":"slot","date":"2026-12-15","time":"10:00"},
                 "reason":{"type":"automatic"},"actor":"PLANNER","madeAt":"2026-12-15T07:30:00Z"}
                """.trimIndent(),
            )
        assertEquals(expected, json)
    }

    @Test
    fun `AC-12 every move target and reason has a stable type name`() {
        val targets =
            listOf(
                MoveTargetDto.Slot(TUESDAY, null) to "slot",
                MoveTargetDto.Waiting to "waiting",
                MoveTargetDto.Cancelled to "cancelled",
                MoveTargetDto.Expired to "expired",
            )
        targets.forEach { (target, name) -> assertEquals(name, ApiFixtures.typeOf(MoveTargetDto.serializer(), target)) }

        ApiFixtures.allMoves.map { it.reason }.forEach { reason ->
            assertEquals(reasonName(reason), ApiFixtures.typeOf(MoveReasonDto.serializer(), reason))
        }
    }

    @Test
    fun `AC-47 a move postponed to another day by the user is written with reason postponed`() {
        val postponed = ApiFixtures.allMoves.single { it.id == 10L }

        val json = ApiFixtures.jsonObjectOf(MoveDto.serializer(), postponed)

        val expected =
            StowJson.parseToJsonElement(
                """
                {"id":10,"taskId":"task-laundry","fromDate":"2026-12-14","fromTime":"10:00",
                 "to":{"type":"slot","date":"2026-12-15","time":null},
                 "reason":{"type":"postponed"},"actor":"USER","madeAt":"2026-12-15T07:30:00Z"}
                """.trimIndent(),
            )
        assertEquals(expected, json)
    }

    @Test
    fun `AC-12 a signal of every kind survives the trip`() {
        val signals = ApiFixtures.allSignals

        assertEquals(signals, roundTrip(ListSerializer(SignalDto.serializer()), signals))
        assertEquals(
            setOf("ENTERED_WAITING_LIST", "DONE_BY_AT_RISK", "KEEPS_SLIDING", "EXPIRED"),
            SignalKindDto.entries.map { it.name }.toSet(),
        )
    }

    @Test
    fun `AC-12 the account survives the trip`() {
        val account = AccountDto(email = "sofie@example.org", nickname = "Sofie")

        assertEquals(account, roundTrip(AccountDto.serializer(), account))
    }

    /** Exhaustive, so a new reason fails to compile here until its wire name is pinned. */
    private fun reasonName(reason: MoveReasonDto): String =
        when (reason) {
            MoveReasonDto.Automatic -> "automatic"
            MoveReasonDto.Push -> "push"
            MoveReasonDto.ByHand -> "by_hand"
            MoveReasonDto.Undo -> "undo"
            MoveReasonDto.NextRepeatArrived -> "next_repeat_arrived"
            is MoveReasonDto.NearNextRepeat -> "near_next_repeat"
            MoveReasonDto.DoneByPassed -> "done_by_passed"
            is MoveReasonDto.MadeRoomFor -> "made_room_for"
            MoveReasonDto.Postponed -> "postponed"
        }

    /** Busy block fields compared by value; pauses as (first day, last day) so any range type compares equal. */
    private fun busyFacts(block: BusyBlock): List<Any> =
        listOf(
            block.days,
            block.start,
            block.end,
            block.energy,
            block.restAfter,
            block.pauses.map { it.start to it.endInclusive },
        )
}
