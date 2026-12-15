package app.stow.client.sync

import app.stow.api.Action
import app.stow.api.ActorDto
import app.stow.api.MoveDto
import app.stow.api.MoveReasonDto
import app.stow.api.MoveTargetDto
import app.stow.api.OccurrenceDto
import app.stow.api.RepeatRuleDto
import app.stow.api.TaskDto
import app.stow.client.store.ServerCopy
import app.stow.client.store.StoreFixtures.MONDAY
import app.stow.client.store.StoreFixtures.TUESDAY
import app.stow.client.store.StoreFixtures.WEDNESDAY
import app.stow.client.store.StoreFixtures.occurrence
import app.stow.client.store.StoreFixtures.settings
import app.stow.client.store.StoreFixtures.task
import app.stow.domain.Now
import app.stow.domain.OccurrenceStatus
import app.stow.domain.TaskType
import app.stow.domain.TimeMode
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.plus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

/**
 * T-7 local apply (plan 003 "sync/LocalApply.kt"): the server copy plus the
 * still-unsent actions, applied in the order they were made, give the plan the
 * views show at once, with or without network (AC-13, AC-16). The phone never
 * re-plans on its own: the only planner run here is the push itself (AC-18).
 *
 * Required API (named here, the plan gives none):
 * - `object LocalApply { fun shownPlan(copy: ServerCopy, unsent: List<Action>, now: Now): ShownPlan }`
 *   — pure and deterministic; [now] is the local date and time in the plan's
 *   time zone.
 * - `data class ShownPlan(tasks: List<TaskDto>, occurrences: List<OccurrenceDto>, moves: List<MoveDto>,
 *   settings: PlanSettingsDto?)` in `app.stow.client.sync`.
 *
 * Occurrences are named by task id and repeat date, as in the actions. An
 * action that no longer applies to the copy (the server would reject it) is
 * left out and the actions after it still apply.
 *
 * Scenario: the week of Monday 14 December 2026 in Copenhagen; school
 * Monday to Wednesday 08:00 to 14:00 with an hour's rest; waking 08:00 to
 * 22:00; 8 energy points and 6 tasks a day.
 */
class LocalApplyTest {
    /** Monday 15:00, after school and its rest. */
    private val mondayAfternoon = Now(MONDAY, LocalTime(15, 0))

    private val laundry = task("task-laundry", title = "Vasketøj")
    private val dishes = task("task-dishes", title = "Opvask")

    /** Medicine every evening at 20:00, Anchored. */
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

    /** Gym at 09:00, a fixed time that is not Anchored. */
    private val gym =
        task("task-gym", title = "Træning").copy(
            timeMode = TimeMode.FIXED_TIME,
            time = LocalTime(9, 0),
            energy = 2,
        )

    private fun copyOf(
        tasks: List<TaskDto>,
        occurrences: List<OccurrenceDto>,
        moves: List<MoveDto> = emptyList(),
    ): ServerCopy = ServerCopy(tasks, occurrences, moves, settings())

    /** Monday's plan: laundry and dishes open for the day, medicine at 20:00. */
    private val monday: ServerCopy =
        copyOf(
            tasks = listOf(laundry, dishes, medicine),
            occurrences =
                listOf(
                    occurrence("occ-laundry-mon", "task-laundry"),
                    occurrence("occ-dishes-mon", "task-dishes"),
                    occurrence("occ-medicine-mon", "task-medicine").copy(time = LocalTime(20, 0)),
                ),
        )

    private fun shown(
        copy: ServerCopy,
        vararg unsent: Action,
        now: Now = mondayAfternoon,
    ): ShownPlan = LocalApply.shownPlan(copy, unsent.toList(), now)

    private fun ShownPlan.occurrenceOf(
        taskId: String,
        repeatDate: LocalDate = MONDAY,
    ): OccurrenceDto = occurrences.single { it.taskId == taskId && it.repeatDate == repeatDate }

    private fun ShownPlan.taskOf(id: String): TaskDto = tasks.single { it.id == id }

    private fun days(
        from: LocalDate,
        count: Int,
    ): List<LocalDate> = (0 until count).map { from.plus(it, DateTimeUnit.DAY) }

    // AC-13: every change shows in every view at once, with or without network

    @Test
    fun `AC-13 shows the server copy unchanged when nothing waits to be sent`() {
        val plan = shown(monday)

        assertEquals(monday.tasks, plan.tasks)
        assertEquals(monday.occurrences, plan.occurrences)
        assertEquals(monday.moves, plan.moves)
        assertEquals(monday.settings, plan.settings)
    }

    @Test
    fun `AC-13 shows a task added offline on its day with the id the phone gave it`() {
        val shopping = task("task-new-on-phone", title = "Indkøb", date = TUESDAY)

        val plan = shown(monday, Action.AddTask("a1", shopping))

        assertEquals(shopping, plan.taskOf("task-new-on-phone"))
        val added = plan.occurrences.filter { it.taskId == "task-new-on-phone" }
        assertEquals(1, added.size)
        assertEquals(TUESDAY, added.single().repeatDate)
        assertEquals(TUESDAY, added.single().date)
        assertNull(added.single().time)
        assertEquals(OccurrenceStatus.PLANNED, added.single().status)
    }

    @Test
    fun `AC-13 shows a new fixed-time task at its time`() {
        val doctor = gym.copy(id = "task-doctor", title = "Læge", date = WEDNESDAY, time = LocalTime(11, 15))

        val plan = shown(monday, Action.AddTask("a1", doctor))

        val added = plan.occurrenceOf("task-doctor", WEDNESDAY)
        assertEquals(WEDNESDAY, added.date)
        assertEquals(LocalTime(11, 15), added.time)
    }

    @Test
    fun `AC-13 shows a new daily task on every day of the week from its first day on`() {
        val walk = task("task-walk", title = "Gåtur", date = WEDNESDAY).copy(repeat = RepeatRuleDto.Daily)

        val plan = shown(monday, Action.AddTask("a1", walk))

        val dates = plan.occurrences.filter { it.taskId == "task-walk" }.map { it.repeatDate }
        assertTrue(dates.containsAll(days(WEDNESDAY, 5)), "Wednesday to Sunday, got $dates")
        assertTrue(dates.none { it < WEDNESDAY }, "nothing before the first day, got $dates")
        assertEquals(dates.size, dates.toSet().size, "one occurrence per day, got $dates")
    }

    @Test
    fun `AC-13 gives the occurrences of a new task ids that clash with no other occurrence`() {
        val walk = task("task-walk", title = "Gåtur").copy(repeat = RepeatRuleDto.Daily)

        val plan = shown(monday, Action.AddTask("a1", walk))

        val ids = plan.occurrences.map { it.id }
        assertEquals(ids.size, ids.toSet().size, "occurrence ids $ids")
    }

    @Test
    fun `AC-13 shows an edited task with its new title`() {
        val edited = laundry.copy(title = "Vasketøj og tørretumbler", energy = 3)

        val plan = shown(monday, Action.EditTask("a1", edited))

        assertEquals(edited, plan.taskOf("task-laundry"))
        assertEquals(MONDAY, plan.occurrenceOf("task-laundry").date)
    }

    @Test
    fun `AC-13 hides a deleted task and its occurrences and keeps the others`() {
        val plan = shown(monday, Action.DeleteTask("a1", "task-laundry"))

        assertTrue(plan.tasks.none { it.id == "task-laundry" })
        assertTrue(plan.occurrences.none { it.taskId == "task-laundry" })
        assertEquals(OccurrenceStatus.PLANNED, plan.occurrenceOf("task-dishes").status)
    }

    @Test
    fun `AC-13 shows an occurrence marked done at once`() {
        val plan = shown(monday, Action.MarkDone("a1", "task-laundry", MONDAY))

        assertEquals(OccurrenceStatus.DONE, plan.occurrenceOf("task-laundry").status)
        assertEquals(OccurrenceStatus.PLANNED, plan.occurrenceOf("task-dishes").status)
    }

    @Test
    fun `AC-13 marks only the named occurrence of a series done`() {
        val copy =
            monday.copy(
                occurrences =
                    monday.occurrences +
                        occurrence("occ-medicine-tue", "task-medicine", date = TUESDAY).copy(time = LocalTime(20, 0)),
            )

        val plan = shown(copy, Action.MarkDone("a1", "task-medicine", MONDAY))

        assertEquals(OccurrenceStatus.DONE, plan.occurrenceOf("task-medicine", MONDAY).status)
        assertEquals(OccurrenceStatus.PLANNED, plan.occurrenceOf("task-medicine", TUESDAY).status)
    }

    @Test
    fun `AC-13 shows an occurrence skipped at once`() {
        val plan = shown(monday, Action.MarkSkipped("a1", "task-dishes", MONDAY))

        assertEquals(OccurrenceStatus.SKIPPED, plan.occurrenceOf("task-dishes").status)
    }

    @Test
    fun `AC-13 keeps the slot of a task whose reminder was postponed`() {
        val copy =
            copyOf(
                tasks = listOf(gym),
                occurrences = listOf(occurrence("occ-gym-mon", "task-gym").copy(time = LocalTime(9, 0))),
            )

        val postpone = Action.PostponeReminder("a1", "task-gym", MONDAY, minutes = 30)

        val plan = shown(copy, postpone, now = Now(MONDAY, LocalTime(9, 5)))

        val gymToday = plan.occurrenceOf("task-gym")
        assertEquals(MONDAY, gymToday.date)
        assertEquals(LocalTime(9, 0), gymToday.time)
        assertEquals(OccurrenceStatus.PLANNED, gymToday.status)
        assertNotNull(gymToday.postponedTo, "the postponed reminder time")
    }

    @Test
    fun `AC-13 shows a task moved by hand on its new day and time`() {
        val copy =
            copyOf(
                tasks = listOf(gym, laundry),
                occurrences =
                    listOf(
                        occurrence("occ-gym-mon", "task-gym").copy(time = LocalTime(9, 0)),
                        occurrence("occ-laundry-mon", "task-laundry"),
                    ),
            )

        val plan = shown(copy, Action.MoveByHand("a1", "task-gym", MONDAY, WEDNESDAY, LocalTime(17, 30)))

        val moved = plan.occurrenceOf("task-gym")
        assertEquals(WEDNESDAY, moved.date)
        assertEquals(LocalTime(17, 30), moved.time)
        assertEquals(OccurrenceStatus.PLANNED, moved.status)
        assertTrue(moved.handPlaced, "placed by hand")
    }

    @Test
    fun `AC-13 shows an open-for-the-day task moved by hand on its new day with no time`() {
        val plan = shown(monday, Action.MoveByHand("a1", "task-laundry", MONDAY, WEDNESDAY, LocalTime(17, 30)))

        val moved = plan.occurrenceOf("task-laundry")
        assertEquals(WEDNESDAY, moved.date)
        assertNull(moved.time, "open for the day keeps no time")
        assertEquals(OccurrenceStatus.PLANNED, moved.status)
        assertTrue(moved.handPlaced, "placed by hand")
    }

    @Test
    fun `AC-13 takes a waiting task off the waiting list when it is placed on a day by hand`() {
        val waiting =
            occurrence("occ-laundry-mon", "task-laundry", status = OccurrenceStatus.WAITING)
                .copy(waitingSince = LocalDateTime(2026, 12, 13, 22, 0))
        val copy = monday.copy(occurrences = listOf(waiting))

        val plan = shown(copy, Action.MoveByHand("a1", "task-laundry", MONDAY, TUESDAY, null))

        val placed = plan.occurrenceOf("task-laundry")
        assertEquals(OccurrenceStatus.PLANNED, placed.status)
        assertEquals(TUESDAY, placed.date)
        assertNull(placed.time)
        assertNull(placed.waitingSince)
    }

    @Test
    fun `AC-13 shows an unanchored task as no longer Anchored`() {
        val plan = shown(monday, Action.Unanchor("a1", "task-medicine"))

        assertFalse(plan.taskOf("task-medicine").anchored)
    }

    @Test
    fun `AC-13 moves a task by hand right after it was unanchored`() {
        val plan =
            shown(
                monday,
                Action.Unanchor("a1", "task-medicine"),
                Action.MoveByHand("a2", "task-medicine", MONDAY, TUESDAY, LocalTime(21, 0)),
            )

        val moved = plan.occurrenceOf("task-medicine")
        assertEquals(TUESDAY, moved.date)
        assertEquals(LocalTime(21, 0), moved.time)
    }

    @Test
    fun `AC-13 brings a pushed task back when its push is undone`() {
        val pushedToTuesday =
            occurrence("occ-laundry-mon", "task-laundry").copy(date = TUESDAY, moveCount = 1)
        val push =
            MoveDto(
                id = 7,
                taskId = "task-laundry",
                fromDate = MONDAY,
                fromTime = null,
                to = MoveTargetDto.Slot(TUESDAY, null),
                reason = MoveReasonDto.Push,
                actor = ActorDto.PLANNER,
                madeAt = Instant.parse("2026-12-14T13:00:00Z"),
            )
        val copy = copyOf(listOf(laundry), listOf(pushedToTuesday), listOf(push))

        val plan = shown(copy, Action.UndoMoves("a1", listOf(7L)))

        val back = plan.occurrenceOf("task-laundry")
        assertEquals(MONDAY, back.date)
        assertNull(back.time)
        assertEquals(OccurrenceStatus.PLANNED, back.status)
    }

    @Test
    fun `AC-13 changes nothing when an undo names a move the copy does not have`() {
        val plan = shown(monday, Action.UndoMoves("a1", listOf(999L)))

        assertEquals(monday.occurrences, plan.occurrences)
    }

    @Test
    fun `AC-13 puts an expired task re-planned by hand on the waiting list for this time only`() {
        val lastFriday = LocalDate(2026, 12, 11)
        val tax = task("task-tax", title = "Skat", date = lastFriday).copy(doneBy = lastFriday)
        val expired = occurrence("occ-tax", "task-tax", date = lastFriday, status = OccurrenceStatus.EXPIRED)
        val copy = copyOf(listOf(tax), listOf(expired))

        val plan = shown(copy, Action.ReplanExpired("a1", "task-tax", lastFriday))

        val replanned = plan.occurrenceOf("task-tax", lastFriday)
        assertEquals(OccurrenceStatus.WAITING, replanned.status)
        assertTrue(replanned.ignoresDoneBy, "ignores its Done by date this time")
        assertEquals(lastFriday, plan.taskOf("task-tax").doneBy, "the task keeps its Done by date")
    }

    @Test
    fun `AC-13 shows changed plan settings at once`() {
        val london = settings(timeZone = "Europe/London", energyPerDay = 5)

        val plan = shown(monday, Action.UpdatePlanSettings("a1", london))

        assertEquals(london, plan.settings)
    }

    @Test
    fun `AC-13 shows the first plan settings before the server has any`() {
        val first = settings()
        val copy = monday.copy(settings = null)

        val plan = shown(copy, Action.UpdatePlanSettings("a1", first))

        assertEquals(first, plan.settings)
    }

    @Test
    fun `AC-13 applies unsent actions in the order they were made`() {
        val shopping = task("task-new-on-phone", title = "Indkøb")

        val plan =
            shown(
                monday,
                Action.AddTask("a1", shopping),
                Action.MarkDone("a2", "task-new-on-phone", MONDAY),
            )

        assertEquals(OccurrenceStatus.DONE, plan.occurrenceOf("task-new-on-phone").status)
    }

    // AC-16 (part): the server's plan with only the still-unsent actions on top

    @Test
    fun `AC-16 applies an unsent action on top of where the server put the task`() {
        val movedByServer = occurrence("occ-laundry-mon", "task-laundry").copy(date = WEDNESDAY, moveCount = 1)
        val copy = monday.copy(occurrences = listOf(movedByServer) + monday.occurrences.drop(1))

        val plan = shown(copy, Action.MarkDone("a1", "task-laundry", MONDAY))

        val done = plan.occurrenceOf("task-laundry")
        assertEquals(WEDNESDAY, done.date)
        assertEquals(OccurrenceStatus.DONE, done.status)
    }

    @Test
    fun `AC-16 leaves out an action whose task the server deleted and still applies the next one`() {
        val plan =
            shown(
                monday,
                Action.MarkDone("a1", "task-deleted-on-server", MONDAY),
                Action.MarkDone("a2", "task-dishes", MONDAY),
            )

        assertTrue(plan.tasks.none { it.id == "task-deleted-on-server" })
        assertTrue(plan.occurrences.none { it.taskId == "task-deleted-on-server" })
        assertEquals(OccurrenceStatus.DONE, plan.occurrenceOf("task-dishes").status)
    }

    @Test
    fun `AC-16 does not bring back a task the server deleted when an unsent edit names it`() {
        val plan = shown(monday, Action.EditTask("a1", task("task-deleted-on-server", title = "Gammel")))

        assertTrue(plan.tasks.none { it.id == "task-deleted-on-server" })
    }

    @Test
    fun `AC-16 shows an added task once when the server copy already has it`() {
        val shopping = task("task-new-on-phone", title = "Indkøb")
        val fromServer = occurrence("occ-server-1", "task-new-on-phone")
        val copy = monday.copy(tasks = monday.tasks + shopping, occurrences = monday.occurrences + fromServer)

        val plan = shown(copy, Action.AddTask("a1", shopping))

        assertEquals(1, plan.tasks.count { it.id == "task-new-on-phone" })
        assertEquals(listOf(fromServer), plan.occurrences.filter { it.taskId == "task-new-on-phone" })
    }

    @Test
    fun `AC-16 gives the same shown plan for the same copy and unsent actions`() {
        val walk = task("task-walk", title = "Gåtur").copy(repeat = RepeatRuleDto.Daily)
        val unsent =
            arrayOf(
                Action.AddTask("a1", walk),
                Action.MarkDone("a2", "task-laundry", MONDAY),
                Action.PushRestOfToday("a3", MONDAY),
            )

        assertEquals(shown(monday, *unsent), shown(monday, *unsent))
    }

    // AC-18: the phone does not re-plan on its own; the push is the one planner run

    @Test
    fun `AC-18 keeps a task whose slot passed where it was until the server re-plans`() {
        val copy =
            copyOf(
                tasks = listOf(gym, laundry),
                occurrences =
                    listOf(
                        occurrence("occ-gym-mon", "task-gym").copy(time = LocalTime(9, 0)),
                        occurrence("occ-laundry-mon", "task-laundry"),
                    ),
            )

        val plan = shown(copy, Action.MarkDone("a1", "task-laundry", MONDAY), now = Now(MONDAY, LocalTime(18, 0)))

        val gymToday = plan.occurrenceOf("task-gym")
        assertEquals(MONDAY, gymToday.date)
        assertEquals(LocalTime(9, 0), gymToday.time)
        assertEquals(OccurrenceStatus.PLANNED, gymToday.status)
    }

    @Test
    fun `AC-18 keeps an undone task from yesterday on yesterday`() {
        val sunday = LocalDate(2026, 12, 13)
        val copy =
            copyOf(
                tasks = listOf(laundry.copy(date = sunday), dishes),
                occurrences =
                    listOf(
                        occurrence("occ-laundry-sun", "task-laundry", date = sunday),
                        occurrence("occ-dishes-mon", "task-dishes"),
                    ),
            )

        val plan = shown(copy, Action.MarkDone("a1", "task-dishes", MONDAY))

        val laundrySunday = plan.occurrenceOf("task-laundry", sunday)
        assertEquals(sunday, laundrySunday.date)
        assertEquals(OccurrenceStatus.PLANNED, laundrySunday.status)
    }

    @Test
    fun `AC-18 leaves a waiting task waiting even when a change makes room`() {
        val waiting =
            occurrence("occ-laundry-mon", "task-laundry", status = OccurrenceStatus.WAITING)
                .copy(waitingSince = LocalDateTime(2026, 12, 13, 22, 0))
        val copy = monday.copy(occurrences = listOf(waiting) + monday.occurrences.drop(1))

        val plan = shown(copy, Action.DeleteTask("a1", "task-dishes"))

        assertEquals(OccurrenceStatus.WAITING, plan.occurrenceOf("task-laundry").status)
    }

    @Test
    fun `AC-18 does not expire a task whose Done by day ended`() {
        val sunday = LocalDate(2026, 12, 13)
        val copy =
            copyOf(
                tasks = listOf(laundry.copy(doneBy = sunday), dishes),
                occurrences = monday.occurrences.take(2),
            )

        val plan = shown(copy, Action.MarkDone("a1", "task-dishes", MONDAY))

        assertEquals(OccurrenceStatus.PLANNED, plan.occurrenceOf("task-laundry").status)
        assertEquals(MONDAY, plan.occurrenceOf("task-laundry").date)
    }

    @Test
    fun `AC-18 leaves the other tasks on a day where they were when a task is moved there by hand over its limit`() {
        val tuesdayTasks = (1..6).map { task("task-tue-$it", title = "Opgave $it", date = TUESDAY) }
        val copy =
            copyOf(
                tasks = tuesdayTasks + laundry,
                occurrences =
                    tuesdayTasks.map { occurrence("occ-${it.id}", it.id, date = TUESDAY) } +
                        occurrence("occ-laundry-mon", "task-laundry"),
            )

        val plan = shown(copy, Action.MoveByHand("a1", "task-laundry", MONDAY, TUESDAY, null))

        assertEquals(TUESDAY, plan.occurrenceOf("task-laundry").date, "moved by hand also over capacity")
        tuesdayTasks.forEach { assertEquals(TUESDAY, plan.occurrenceOf(it.id, TUESDAY).date, it.id) }
    }

    @Test
    fun `AC-18 never moves an Anchored task by hand while it is still Anchored`() {
        val plan = shown(monday, Action.MoveByHand("a1", "task-medicine", MONDAY, TUESDAY, LocalTime(21, 0)))

        val medicineToday = plan.occurrenceOf("task-medicine")
        assertEquals(MONDAY, medicineToday.date)
        assertEquals(LocalTime(20, 0), medicineToday.time)
    }

    @Test
    fun `AC-18 pushes the rest of today on the phone to later days`() {
        val plan = shown(monday, Action.PushRestOfToday("a1", MONDAY))

        listOf("task-laundry", "task-dishes").forEach { id ->
            val pushed = plan.occurrenceOf(id)
            val offToday = pushed.date > MONDAY || pushed.status == OccurrenceStatus.WAITING
            assertTrue(offToday, "$id was pushed off today: $pushed")
        }
    }

    @Test
    fun `AC-18 keeps an Anchored task on today when the rest of today is pushed`() {
        val plan = shown(monday, Action.PushRestOfToday("a1", MONDAY))

        val medicineToday = plan.occurrenceOf("task-medicine")
        assertEquals(MONDAY, medicineToday.date)
        assertEquals(LocalTime(20, 0), medicineToday.time)
        assertEquals(OccurrenceStatus.PLANNED, medicineToday.status)
    }

    @Test
    fun `AC-18 keeps a task marked done before the push on today`() {
        val plan =
            shown(
                monday,
                Action.MarkDone("a1", "task-laundry", MONDAY),
                Action.PushRestOfToday("a2", MONDAY),
            )

        val laundryToday = plan.occurrenceOf("task-laundry")
        assertEquals(MONDAY, laundryToday.date)
        assertEquals(OccurrenceStatus.DONE, laundryToday.status)
        assertTrue(plan.occurrenceOf("task-dishes").date > MONDAY, "dishes pushed")
    }

    @Test
    fun `AC-18 moves no task on another day when the rest of today is pushed`() {
        val copy =
            monday.copy(
                tasks = monday.tasks + task("task-tue", title = "Støvsuge", date = TUESDAY),
                occurrences = monday.occurrences + occurrence("occ-tue", "task-tue", date = TUESDAY),
            )

        val plan = shown(copy, Action.PushRestOfToday("a1", MONDAY))

        assertEquals(TUESDAY, plan.occurrenceOf("task-tue", TUESDAY).date)
        assertEquals(0, plan.occurrenceOf("task-tue", TUESDAY).moveCount)
    }
}
