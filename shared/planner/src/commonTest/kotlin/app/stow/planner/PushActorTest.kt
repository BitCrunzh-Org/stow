package app.stow.planner

import app.stow.domain.DayLimit
import app.stow.domain.Now
import app.stow.domain.Priority
import app.stow.domain.TaskId
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * T-15 push moves name who pushed (AC-20, AC-21; spec 001 "Answered
 * questions" item 14, answer 5, owner 2026-12-23): a push move is recorded
 * with the person who pushed (the user, or a helper with permission) as
 * actor, not the planner. The *Tasks* spec: "Every move is logged with the
 * old day, the new day, why (automatic, push or by hand) and who did it."
 *
 * Expected API (Moves.kt / Planner.kt). The planner does no I/O and keeps no
 * state, so it cannot know who pushed; the caller passes the actor in:
 *
 *     enum class Actor { PLANNER, USER, HELPER }      // USER and HELPER are new
 *     fun Planner.pushRestOfDay(input: PlanInput, actor: Actor): PlanResult
 *
 * Existing callers pass no actor; whether `actor` gets a default (the user is
 * the one who pushes in every existing call) is left to the implementer.
 *
 * Reading taken for moves made to make room during a push (answer 8: "A push
 * may move lower-priority tasks aside on later days, the same way re-planning
 * makes room"): they keep reason made room for the pushed task, and carry the
 * one who pushed as actor too, because they happen only because that person
 * pushed. Automatic re-planning, including the room it makes, stays the
 * planner's.
 *
 * The days: Tuesday 15 December 2026 onward. It is Tuesday at 15:00 and the
 * user feels drained. Each day holds 8 energy points and 4 tasks.
 */
class PushActorTest {
    private val tuesday = LocalDate(2026, 12, 15)
    private val wednesday = LocalDate(2026, 12, 16)
    private val thursday = LocalDate(2026, 12, 17)

    private val tuesdayAfternoon = Now(tuesday, LocalTime(15, 0))
    private val endOfTuesday = Now(tuesday, LocalTime(22, 0))
    private val eightPointsFourTasks = DayLimit(energy = 8, tasks = 4)

    private fun scenario(now: Now = tuesdayAfternoon): PlanScenario = PlanScenario(now, eightPointsFourTasks)

    /** Tuesday afternoon: Laundry and Shopping are still open today, the evening medicine is Anchored. */
    private class Afternoon(
        val scenario: PlanScenario,
        val laundry: TaskId,
        val shopping: TaskId,
        val medicine: TaskId,
    )

    private fun afternoon(): Afternoon {
        val scenario = scenario()
        val laundry = scenario.chore("Laundry", tuesday, energy = 2)
        val shopping = scenario.chore("Shopping", tuesday, energy = 2)
        val medicine = scenario.anchored("Evening medicine", tuesday)
        return Afternoon(scenario, laundry, shopping, medicine)
    }

    /**
     * As in RoomTest: Wednesday holds 3 Anchored tasks and the Low task Sort old
     * photos, so it is full; Thursday is full of Anchored tasks; Friday is
     * empty. The High task Housing form is open on Tuesday, so its nearest slot
     * is Friday, 3 days away, and it may move the Low task aside.
     */
    private class RoomNeeded(
        val scenario: PlanScenario,
        val photos: TaskId,
        val form: TaskId,
    )

    private fun roomNeeded(now: Now = tuesdayAfternoon): RoomNeeded {
        val scenario = scenario(now)
        scenario.anchoredTasks("Wednesday anchored", wednesday, count = 3)
        val photos = scenario.chore("Sort old photos", wednesday, priority = Priority.LOW)
        scenario.anchoredTasks("Thursday anchored", thursday, count = 4)
        val form = scenario.chore("Housing form", tuesday, priority = Priority.HIGH)
        return RoomNeeded(scenario, photos, form)
    }

    private fun PlanScenario.pushBy(actor: Actor): PlanResult = Planner.pushRestOfDay(input(), actor)

    // ------------------------------------------------------------ push moves name who pushed

    @Test
    fun `AC-21 a push by the user names the user on every push move`() {
        val day = afternoon()

        val result = day.scenario.pushBy(Actor.USER)

        assertEquals(setOf(day.laundry, day.shopping), result.moves.map { it.taskId }.toSet())
        result.moves.forEach { move ->
            assertEquals(MoveReason.Push, move.reason, "${move.taskId.value} reason")
            assertEquals(Actor.USER, move.actor, "${move.taskId.value} was pushed by the user")
        }
    }

    @Test
    fun `AC-21 a push by a helper with permission names the helper on every push move`() {
        val day = afternoon()

        val result = day.scenario.pushBy(Actor.HELPER)

        assertEquals(setOf(day.laundry, day.shopping), result.moves.map { it.taskId }.toSet())
        result.moves.forEach { move ->
            assertEquals(MoveReason.Push, move.reason, "${move.taskId.value} reason")
            assertEquals(Actor.HELPER, move.actor, "${move.taskId.value} was pushed by the helper")
        }
    }

    @Test
    fun `AC-21 no push move names the planner`() {
        val day = afternoon()

        val moves = day.scenario.pushBy(Actor.USER).moves

        assertTrue(moves.isNotEmpty(), "precondition: the push moves something")
        assertTrue(moves.none { it.actor == Actor.PLANNER }, "push moves by the planner: $moves")
    }

    @Test
    fun `AC-21 who pushed changes only the actor and not where the tasks go`() {
        val day = afternoon()

        val byUser = day.scenario.pushBy(Actor.USER)
        val byHelper = day.scenario.pushBy(Actor.HELPER)

        assertEquals(byUser.occurrences, byHelper.occurrences)
        assertEquals(byUser.signals, byHelper.signals)
        assertEquals(byUser.moves.map { it.copy(actor = Actor.HELPER) }, byHelper.moves)
    }

    @Test
    fun `AC-22 a push by the same person gives the same result twice`() {
        val day = afternoon()

        assertEquals(day.scenario.pushBy(Actor.HELPER), day.scenario.pushBy(Actor.HELPER))
    }

    // ------------------------------------------------------------ room made during a push

    @Test
    fun `AC-21 a task moved aside to make room during a push names the user who pushed`() {
        val room = roomNeeded()

        val result = room.scenario.pushBy(Actor.USER)

        assertEquals(wednesday, Replanned(result.occurrences).dateOf(room.form), "precondition: room was made")
        val aside = result.moves.single { it.taskId == room.photos }
        assertEquals(MoveReason.MadeRoomFor(room.form), aside.reason)
        assertEquals(Actor.USER, aside.actor)
        val pushed = result.moves.single { it.taskId == room.form }
        assertEquals(MoveReason.Push to Actor.USER, pushed.reason to pushed.actor)
    }

    @Test
    fun `AC-21 a task moved aside to make room during a push names the helper who pushed`() {
        val room = roomNeeded()

        val result = room.scenario.pushBy(Actor.HELPER)

        val aside = result.moves.single { it.taskId == room.photos }
        assertEquals(MoveReason.MadeRoomFor(room.form) to Actor.HELPER, aside.reason to aside.actor)
    }

    // ------------------------------------------------------------ Anchored tasks never move

    @Test
    fun `AC-20 a push by the user leaves the Anchored evening medicine where it is and makes no move for it`() {
        val day = afternoon()
        val before = day.scenario.occurrence(day.medicine)

        val result = day.scenario.pushBy(Actor.USER)

        Replanned(result.occurrences).assertUntouched(before)
        assertTrue(result.moves.none { it.taskId == day.medicine }, "a move of an Anchored task: ${result.moves}")
    }

    @Test
    fun `AC-20 a push by a helper leaves the Anchored evening medicine where it is and makes no move for it`() {
        val day = afternoon()
        val before = day.scenario.occurrence(day.medicine)

        val result = day.scenario.pushBy(Actor.HELPER)

        Replanned(result.occurrences).assertUntouched(before)
        assertTrue(result.moves.none { it.taskId == day.medicine }, "a move of an Anchored task: ${result.moves}")
    }

    // ------------------------------------------------------------ automatic re-planning stays the planner's

    @Test
    fun `AC-21 automatic re-planning still names the planner on its moves and on the room it makes`() {
        val room = roomNeeded(endOfTuesday)

        val result = Planner.replan(room.scenario.input())

        val pushedAside = result.moves.single { it.taskId == room.photos }
        assertEquals(MoveReason.MadeRoomFor(room.form) to Actor.PLANNER, pushedAside.reason to pushedAside.actor)
        val moved = result.moves.single { it.taskId == room.form }
        assertEquals(MoveReason.Automatic to Actor.PLANNER, moved.reason to moved.actor)
    }
}
