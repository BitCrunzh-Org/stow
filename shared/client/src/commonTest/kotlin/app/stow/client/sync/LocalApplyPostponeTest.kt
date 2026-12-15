package app.stow.client.sync

import app.stow.api.Action
import app.stow.api.ActorDto
import app.stow.api.MoveDto
import app.stow.api.MoveReasonDto
import app.stow.api.MoveTargetDto
import app.stow.api.OccurrenceDto
import app.stow.api.RepeatRuleDto
import app.stow.client.store.ServerCopy
import app.stow.client.store.StoreFixtures.MONDAY
import app.stow.client.store.StoreFixtures.TUESDAY
import app.stow.client.store.StoreFixtures.occurrence
import app.stow.client.store.StoreFixtures.settings
import app.stow.client.store.StoreFixtures.task
import app.stow.domain.Now
import app.stow.domain.OccurrenceStatus
import app.stow.domain.TaskType
import app.stow.domain.TimeMode
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

/**
 * T-31 local apply of `PostponeToAnotherDay` (spec 003 AC-24 "Another day",
 * AC-47; plan 003 "sync/LocalApply.kt" lists "postpone to another day
 * (`Planner.postponeToAnotherDay`)"; T-7 deferred it).
 *
 * The phone shows the postpone at once (AC-13), by the same rules the server
 * uses: the one occurrence is placed by the push rules from tomorrow, on the
 * first day with room or on the waiting list; an Anchored, Done, Skipped or
 * Expired one is left as it is (the server would reject it), and the actions
 * after it still apply (AC-16).
 *
 * API used: `LocalApply.shownPlan(copy, unsent, now)` and `ShownPlan` (T-7),
 * `Action.PostponeToAnotherDay(clientActionId, taskId, repeatDate)` and
 * `MoveReasonDto.Postponed` (T-31).
 *
 * Scenario: Monday 14 December 2026, 15:00, in Copenhagen; school Monday to
 * Wednesday 08:00 to 14:00 (3 points) with an hour's rest; waking 08:00 to
 * 22:00; 8 energy points and 6 tasks a day. Laundry and dishes (2 points
 * each) are open on Monday; medicine at 20:00 is Anchored.
 */
class LocalApplyPostponeTest {
    private val mondayAfternoon = Now(MONDAY, LocalTime(15, 0))

    private val laundry = task("task-laundry", title = "Vasketøj")
    private val dishes = task("task-dishes", title = "Opvask")

    private val medicine =
        task("task-medicine", title = "Medicin").copy(
            type = TaskType.DAILY_CARE,
            timeMode = TimeMode.FIXED_TIME,
            time = LocalTime(20, 0),
            anchored = true,
            energy = 1,
            durationMinutes = 5,
            repeat = RepeatRuleDto.Daily,
        )

    private val monday: ServerCopy =
        ServerCopy(
            tasks = listOf(laundry, dishes, medicine),
            occurrences =
                listOf(
                    occurrence("occ-laundry-mon", "task-laundry"),
                    occurrence("occ-dishes-mon", "task-dishes"),
                    occurrence("occ-medicine-mon", "task-medicine").copy(time = LocalTime(20, 0)),
                ),
            moves = emptyList(),
            settings = settings(),
        )

    private fun shown(
        copy: ServerCopy,
        vararg unsent: Action,
    ): ShownPlan = LocalApply.shownPlan(copy, unsent.toList(), mondayAfternoon)

    private fun ShownPlan.occurrenceOf(
        taskId: String,
        repeatDate: LocalDate = MONDAY,
    ): OccurrenceDto = occurrences.single { it.taskId == taskId && it.repeatDate == repeatDate }

    private fun postpone(
        id: String,
        taskId: String,
    ): Action = Action.PostponeToAnotherDay(id, taskId, MONDAY)

    @Test
    fun `AC-24 shows a task postponed to another day on tomorrow at once`() {
        val plan = shown(monday, postpone("a1", "task-laundry"))

        val postponed = plan.occurrenceOf("task-laundry")
        assertEquals(TUESDAY, postponed.date)
        assertEquals(OccurrenceStatus.PLANNED, postponed.status)
        assertEquals(1, postponed.moveCount)
    }

    @Test
    fun `AC-24 shows a postponed task on the waiting list when no day has room for it`() {
        // Each day holds 2 points; the heavy laundry needs 3.
        val heavy = laundry.copy(energy = 3)
        val copy = monday.copy(tasks = listOf(heavy, dishes, medicine), settings = settings(energyPerDay = 2))

        val plan = shown(copy, postpone("a1", "task-laundry"))

        assertEquals(OccurrenceStatus.WAITING, plan.occurrenceOf("task-laundry").status)
    }

    @Test
    fun `AC-24 moves only the postponed task and leaves the rest of today`() {
        val plan = shown(monday, postpone("a1", "task-laundry"))

        assertEquals(monday.occurrences[1], plan.occurrenceOf("task-dishes"))
        assertEquals(monday.occurrences[2], plan.occurrenceOf("task-medicine"))
    }

    @Test
    fun `AC-24 never postpones an Anchored task to another day on the phone`() {
        val plan = shown(monday, postpone("a1", "task-medicine"))

        assertEquals(monday.occurrences, plan.occurrences)
    }

    @Test
    fun `AC-24 postpones a task to another day right after it was unanchored`() {
        val callMum = task("task-call", title = "Ring til mor").copy(anchored = true, energy = 1)
        val copy =
            monday.copy(
                tasks = monday.tasks + callMum,
                occurrences = monday.occurrences + occurrence("occ-call-mon", "task-call"),
            )

        val plan = shown(copy, Action.Unanchor("a1", "task-call"), postpone("a2", "task-call"))

        val callNow = plan.occurrenceOf("task-call")
        assertEquals(OccurrenceStatus.PLANNED, callNow.status)
        assertEquals(TUESDAY, callNow.date)
    }

    @Test
    fun `AC-24 leaves out a postpone of a task already marked done and still applies the next action`() {
        val plan =
            shown(
                monday,
                Action.MarkDone("a1", "task-laundry", MONDAY),
                postpone("a2", "task-laundry"),
                postpone("a3", "task-dishes"),
            )

        val laundryToday = plan.occurrenceOf("task-laundry")
        assertEquals(MONDAY, laundryToday.date)
        assertEquals(OccurrenceStatus.DONE, laundryToday.status)
        assertEquals(TUESDAY, plan.occurrenceOf("task-dishes").date, "the next postpone still applies")
    }

    @Test
    fun `AC-24 leaves out a postpone of a task already skipped`() {
        val plan = shown(monday, Action.MarkSkipped("a1", "task-laundry", MONDAY), postpone("a2", "task-laundry"))

        val laundryToday = plan.occurrenceOf("task-laundry")
        assertEquals(MONDAY, laundryToday.date)
        assertEquals(OccurrenceStatus.SKIPPED, laundryToday.status)
    }

    @Test
    fun `AC-24 leaves out a postpone of an expired task`() {
        val expired = occurrence("occ-laundry-mon", "task-laundry", status = OccurrenceStatus.EXPIRED)
        val copy = monday.copy(occurrences = listOf(expired) + monday.occurrences.drop(1))

        val plan = shown(copy, postpone("a1", "task-laundry"))

        assertEquals(expired, plan.occurrenceOf("task-laundry"))
    }

    @Test
    fun `AC-24 leaves out a postpone of a task the server deleted and still applies the next action`() {
        val copy = monday.copy(tasks = listOf(dishes, medicine), occurrences = monday.occurrences.drop(1))

        val plan = shown(copy, postpone("a1", "task-laundry"), postpone("a2", "task-dishes"))

        assertEquals(TUESDAY, plan.occurrenceOf("task-dishes").date)
        assertEquals(emptyList(), plan.occurrences.filter { it.taskId == "task-laundry" })
    }

    @Test
    fun `AC-47 brings a postponed task back when its postpone is undone`() {
        val postponedToTuesday = occurrence("occ-laundry-mon", "task-laundry").copy(date = TUESDAY, moveCount = 1)
        val stored =
            MoveDto(
                id = 11,
                taskId = "task-laundry",
                fromDate = MONDAY,
                fromTime = null,
                to = MoveTargetDto.Slot(TUESDAY, null),
                reason = MoveReasonDto.Postponed,
                actor = ActorDto.USER,
                madeAt = Instant.parse("2026-12-14T13:00:00Z"),
            )
        val copy = ServerCopy(listOf(laundry), listOf(postponedToTuesday), listOf(stored), settings())

        val plan = shown(copy, Action.UndoMoves("a1", listOf(11L)))

        val back = plan.occurrenceOf("task-laundry")
        assertEquals(MONDAY, back.date)
        assertEquals(OccurrenceStatus.PLANNED, back.status)
    }

    @Test
    fun `AC-47 gives the same shown plan for the same copy and postpone`() {
        val unsent = arrayOf(postpone("a1", "task-laundry"), postpone("a2", "task-dishes"))

        assertEquals(shown(monday, *unsent), shown(monday, *unsent))
    }
}
