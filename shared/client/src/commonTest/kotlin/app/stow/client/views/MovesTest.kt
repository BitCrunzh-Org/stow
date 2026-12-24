package app.stow.client.views

import app.stow.api.Action
import app.stow.api.ActorDto
import app.stow.api.AppViewDto
import app.stow.api.MoveReasonDto
import app.stow.api.MoveTargetDto
import app.stow.api.TodayDetailsDto
import app.stow.api.ViewSettingsDto
import app.stow.api.WeekDetailsDto
import app.stow.client.views.TodayFixtures.TODAY
import app.stow.client.views.TodayFixtures.fixedTask
import app.stow.client.views.TodayFixtures.occurrenceId
import app.stow.client.views.TodayFixtures.occurrenceOf
import app.stow.client.views.TodayFixtures.openTask
import app.stow.client.views.WeekFixtures.FRIDAY
import app.stow.client.views.WeekFixtures.THURSDAY
import app.stow.client.views.WeekFixtures.WEDNESDAY
import app.stow.client.views.WeekFixtures.YESTERDAY
import app.stow.client.views.WeekFixtures.daysAgo
import app.stow.client.views.WeekFixtures.move
import app.stow.client.views.WeekFixtures.plan
import app.stow.client.views.WeekFixtures.slot
import app.stow.domain.OccurrenceStatus
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * T-13 Moved marks and move history (spec 003 AC-34, AC-38; plan 003
 * "views/Moves.kt"; Views "Week view" — Moved tasks, "Actions on a task" —
 * History; Tasks "Undo and move history").
 *
 * Intended API (names chosen here):
 * - `Moves.marks(plan, view: AppViewDto): Map<String, MovedMark>`, keyed by
 *   occurrence id; empty while that view's Moved mark detail is off (the
 *   default, also when `plan.viewSettings` is null). A Planned occurrence is
 *   marked when the task's latest move to a slot on the occurrence's date was
 *   made by the planner (`ActorDto.PLANNER`).
 * - `MovedMark(moveId, fromDate, fromTime, why: MoveWhy, undo: Action.UndoMoves)`.
 * - `Moves.history(plan, taskId, serverMoves: List<MoveDto>?): List<HistoryRow>`:
 *   online the screen passes the moves from `GET /api/tasks/{id}/moves`,
 *   offline null, and the local copy's moves are used. Only the task's
 *   moves, newest first.
 * - `HistoryRow(moveId, fromDate, fromTime, to: MoveTargetDto, why: MoveWhy,
 *   actor: ActorDto, undo: Action.UndoMoves)`.
 * - `MoveWhy(key: MoveReasonKey, nextDate: LocalDate? = null,
 *   madeRoomFor: String? = null)`: a string key per `MoveReasonDto`, the next
 *   day for Near next repeat and the shown title of the task room was made
 *   for. `MoveReasonKey` has AUTOMATIC, PUSH, BY_HAND, UNDO,
 *   NEXT_REPEAT_ARRIVED, DONE_BY_PASSED, NEAR_NEXT_REPEAT, POSTPONED,
 *   MADE_ROOM_FOR.
 *
 * Scenario: see [WeekFixtures]; today is Tuesday 15 December 2026.
 */
class MovesTest {
    private val laundry = openTask("laundry", title = "Vasketøj")
    private val dentist = fixedTask("dentist", LocalTime(9, 0), title = "Tandlæge")
    private val weekMarksOn = ViewSettingsDto(week = WeekDetailsDto(movedMark = true))

    /** Laundry was due yesterday at 10:00 and the planner moved it to Thursday. */
    private val plannerMove = move(7, laundry, YESTERDAY, slot(THURSDAY), fromTime = LocalTime(10, 0))
    private val onThursday = occurrenceOf(laundry, THURSDAY).copy(repeatDate = YESTERDAY, moveCount = 1)

    // Moved marks (AC-34)

    @Test
    fun `AC-34 shows no moved marks while the Moved mark detail is off`() {
        val plan = plan(listOf(laundry), listOf(onThursday), listOf(plannerMove))

        assertEquals(emptyMap(), Moves.marks(plan, AppViewDto.WEEK))
    }

    @Test
    fun `AC-34 follows the switch of the view that shows the mark`() {
        val todayOnly = ViewSettingsDto(today = TodayDetailsDto(movedMark = true))
        val plan = plan(listOf(laundry), listOf(onThursday), listOf(plannerMove), viewSettings = todayOnly)

        assertEquals(emptyMap(), Moves.marks(plan, AppViewDto.WEEK))
        assertEquals(setOf(onThursday.id), Moves.marks(plan, AppViewDto.TODAY).keys)
    }

    @Test
    fun `AC-34 marks a task the planner moved with where it came from and why`() {
        val plan = plan(listOf(laundry), listOf(onThursday), listOf(plannerMove), viewSettings = weekMarksOn)

        val mark = Moves.marks(plan, AppViewDto.WEEK).getValue(onThursday.id)

        assertEquals(7L, mark.moveId)
        assertEquals(YESTERDAY, mark.fromDate)
        assertEquals(LocalTime(10, 0), mark.fromTime)
        assertEquals(MoveWhy(MoveReasonKey.AUTOMATIC), mark.why)
    }

    @Test
    fun `AC-34 offers Undo of the planner's move from the mark`() {
        val plan = plan(listOf(laundry), listOf(onThursday), listOf(plannerMove), viewSettings = weekMarksOn)

        assertEquals(Action.UndoMoves("", listOf(7L)), Moves.marks(plan, AppViewDto.WEEK).getValue(onThursday.id).undo)
    }

    @Test
    fun `AC-34 does not mark a task the user moved by hand`() {
        val byHand = move(8, laundry, YESTERDAY, slot(THURSDAY), MoveReasonDto.ByHand, ActorDto.USER)
        val plan = plan(listOf(laundry), listOf(onThursday), listOf(byHand), viewSettings = weekMarksOn)

        assertEquals(emptyMap(), Moves.marks(plan, AppViewDto.WEEK))
    }

    @Test
    fun `AC-34 does not mark a task the user moved by hand after the planner moved it`() {
        val toWednesday = move(7, laundry, YESTERDAY, slot(WEDNESDAY))
        val byHand = move(8, laundry, WEDNESDAY, slot(THURSDAY), MoveReasonDto.ByHand, ActorDto.USER)
        val plan = plan(listOf(laundry), listOf(onThursday), listOf(toWednesday, byHand), viewSettings = weekMarksOn)

        assertEquals(emptyMap(), Moves.marks(plan, AppViewDto.WEEK))
    }

    @Test
    fun `AC-34 does not mark a task that is no longer Planned`() {
        val done = onThursday.copy(status = OccurrenceStatus.DONE)
        val plan = plan(listOf(laundry), listOf(done), listOf(plannerMove), viewSettings = weekMarksOn)

        assertEquals(emptyMap(), Moves.marks(plan, AppViewDto.WEEK))
    }

    @Test
    fun `AC-34 names the task the planner made room for`() {
        val madeRoom = move(9, laundry, WEDNESDAY, slot(THURSDAY), MoveReasonDto.MadeRoomFor(dentist.id))
        val plan =
            plan(
                listOf(laundry, dentist),
                listOf(onThursday, occurrenceOf(dentist, WEDNESDAY)),
                listOf(madeRoom),
                viewSettings = weekMarksOn,
            )

        assertEquals(
            MoveWhy(MoveReasonKey.MADE_ROOM_FOR, madeRoomFor = "Tandlæge"),
            Moves.marks(plan, AppViewDto.WEEK).getValue(occurrenceId(laundry, THURSDAY)).why,
        )
    }

    // History (AC-38)

    private val historyMoves =
        listOf(
            move(1, laundry, YESTERDAY, slot(WEDNESDAY), fromTime = LocalTime(10, 0)),
            move(2, dentist, TODAY, slot(FRIDAY), MoveReasonDto.ByHand, ActorDto.USER),
            move(3, laundry, WEDNESDAY, slot(THURSDAY), MoveReasonDto.ByHand, ActorDto.USER),
        )

    @Test
    fun `AC-38 lists every move of the task newest first with the old day the new day and who made it`() {
        val plan = plan(listOf(laundry, dentist), listOf(onThursday), historyMoves)

        val rows = Moves.history(plan, laundry.id, serverMoves = null)

        assertEquals(listOf(3L, 1L), rows.map { it.moveId })
        assertEquals(listOf(WEDNESDAY, YESTERDAY), rows.map { it.fromDate })
        assertEquals(listOf(slot(THURSDAY), slot(WEDNESDAY)), rows.map { it.to })
        assertEquals(listOf(ActorDto.USER, ActorDto.PLANNER), rows.map { it.actor })
        assertEquals(LocalTime(10, 0), rows.last().fromTime)
    }

    @Test
    fun `AC-38 offers Undo on each move in the history`() {
        val plan = plan(listOf(laundry, dentist), listOf(onThursday), historyMoves)

        assertEquals(
            listOf(Action.UndoMoves("", listOf(3L)), Action.UndoMoves("", listOf(1L))),
            Moves.history(plan, laundry.id, serverMoves = null).map { it.undo },
        )
    }

    @Test
    fun `AC-38 reads the server's moves when online`() {
        val plan = plan(listOf(laundry), listOf(onThursday), historyMoves)
        val fromServer =
            listOf(
                move(40, laundry, daysAgo(10), slot(YESTERDAY)),
                move(41, laundry, YESTERDAY, slot(THURSDAY)),
            )

        assertEquals(listOf(41L, 40L), Moves.history(plan, laundry.id, fromServer).map { it.moveId })
    }

    @Test
    fun `AC-38 says why in plain words for every move reason`() {
        val next = LocalDate(2026, 12, 21)
        val expected =
            listOf(
                MoveReasonDto.Automatic to MoveWhy(MoveReasonKey.AUTOMATIC),
                MoveReasonDto.Push to MoveWhy(MoveReasonKey.PUSH),
                MoveReasonDto.ByHand to MoveWhy(MoveReasonKey.BY_HAND),
                MoveReasonDto.Undo to MoveWhy(MoveReasonKey.UNDO),
                MoveReasonDto.NextRepeatArrived to MoveWhy(MoveReasonKey.NEXT_REPEAT_ARRIVED),
                MoveReasonDto.DoneByPassed to MoveWhy(MoveReasonKey.DONE_BY_PASSED),
                MoveReasonDto.NearNextRepeat(next) to MoveWhy(MoveReasonKey.NEAR_NEXT_REPEAT, nextDate = next),
                MoveReasonDto.Postponed to MoveWhy(MoveReasonKey.POSTPONED),
                MoveReasonDto.MadeRoomFor(dentist.id) to MoveWhy(MoveReasonKey.MADE_ROOM_FOR, madeRoomFor = "Tandlæge"),
            )
        val moves =
            expected.mapIndexed { index, (reason, _) ->
                move(index + 1L, laundry, YESTERDAY, MoveTargetDto.Waiting, reason)
            }
        val plan = plan(listOf(laundry, dentist), moves = moves)

        val rows = Moves.history(plan, laundry.id, serverMoves = null)

        assertEquals(expected.map { it.second }.reversed(), rows.map { it.why })
    }

    // The helper's name (slice 005 AC-41): `HistoryRow` gains `movedBy: String? = null`, last

    @Test
    fun `slice 005 AC-41 the history has the name of the helper who made a move online and offline`() {
        val byBo = move(8, laundry, YESTERDAY, slot(THURSDAY), MoveReasonDto.ByHand, ActorDto.HELPER)
        val unnamed = move(9, laundry, THURSDAY, slot(FRIDAY), MoveReasonDto.ByHand, ActorDto.HELPER)
        val moves = listOf(plannerMove, byBo.copy(movedBy = "Bo"), unnamed)
        val stored = plan(listOf(laundry), listOf(onThursday), moves)
        val empty = plan(listOf(laundry), listOf(onThursday), emptyList())

        listOf(Moves.history(stored, laundry.id, null), Moves.history(empty, laundry.id, moves)).forEach { rows ->
            assertEquals(listOf(9L to null, 8L to "Bo", 7L to null), rows.map { it.moveId to it.movedBy })
        }
    }
}
