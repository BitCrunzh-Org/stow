package app.stow.client.sync

import app.stow.api.Action
import app.stow.client.store.ServerCopy
import app.stow.client.store.StoreFixtures.MONDAY
import app.stow.client.store.StoreFixtures.TUESDAY
import app.stow.client.store.StoreFixtures.occurrence
import app.stow.client.store.StoreFixtures.settings
import app.stow.client.store.StoreFixtures.task
import app.stow.domain.Now
import app.stow.domain.RemindBefore
import app.stow.domain.TaskType
import app.stow.domain.TimeMode
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * Slice 004 T-4 (spec 004 AC-1, AC-2): an unsent add or edit shows the
 * task's reminder fields at once, and an unsent "only this time" edit shows
 * the own reminder changed for that one time, by the rules the server uses:
 * an own reminder is only for a task open for the day, so an add that gives
 * a fixed-time task one is left out, as the server would reject it.
 *
 * API used: `LocalApply.shownPlan(copy, unsent, now)` (slice 003);
 * `TaskDto.remindBefore`, `TaskDto.ownReminder`,
 * `Action.EditOccurrence(..., ownReminder = ...)` (T-1).
 *
 * Scenario: Monday 14 December 2026, 15:00 in Copenhagen; the phone has
 * laundry open on Monday and a doctor's appointment at 10:00 on Tuesday.
 */
class LocalApplyTaskRemindersTest {
    private val mondayAfternoon = Now(MONDAY, LocalTime(15, 0))

    private val laundry = task("task-laundry", title = "Vasketøj")

    private val doctor =
        task("task-doctor", title = "Læge", date = TUESDAY).copy(
            type = TaskType.APPOINTMENT,
            timeMode = TimeMode.FIXED_TIME,
            time = LocalTime(10, 0),
            anchored = true,
        )

    private val copy =
        ServerCopy(
            tasks = listOf(laundry, doctor),
            occurrences =
                listOf(
                    occurrence("occ-laundry-mon", "task-laundry"),
                    occurrence("occ-doctor-tue", "task-doctor", date = TUESDAY).copy(time = LocalTime(10, 0)),
                ),
            moves = emptyList(),
            settings = settings(),
        )

    private fun shown(vararg unsent: Action): ShownPlan = LocalApply.shownPlan(copy, unsent.toList(), mondayAfternoon)

    private fun ShownPlan.task(id: String) = tasks.single { it.id == id }

    @Test
    fun `AC-1 an unsent new fixed-time task shows its remind before at once`() {
        val dentist = doctor.copy(id = "task-dentist", title = "Tandlæge", remindBefore = RemindBefore.MIN_15)

        val plan = shown(Action.AddTask("a1", dentist))

        assertEquals(RemindBefore.MIN_15, plan.task("task-dentist").remindBefore)
    }

    @Test
    fun `AC-1 an unsent new task open for the day shows its own reminder at once`() {
        val shopping = task("task-shopping", title = "Indkøb").copy(ownReminder = LocalTime(16, 30))

        val plan = shown(Action.AddTask("a1", shopping))

        assertEquals(LocalTime(16, 30), plan.task("task-shopping").ownReminder)
    }

    @Test
    fun `AC-1 an unsent new fixed-time task with an own reminder is left out as the server would refuse it`() {
        val wrong = doctor.copy(id = "task-dentist", ownReminder = LocalTime(9, 0))

        val plan = shown(Action.AddTask("a1", wrong))

        assertEquals(copy.tasks, plan.tasks)
    }

    @Test
    fun `AC-1 an unsent edit of the remind before shows at once`() {
        val plan = shown(Action.EditTask("a1", doctor.copy(remindBefore = RemindBefore.MIN_60)))

        assertEquals(RemindBefore.MIN_60, plan.task("task-doctor").remindBefore)
    }

    @Test
    fun `AC-1 an unsent edit that removes the own reminder shows at once`() {
        val withReminder = copy.copy(tasks = listOf(laundry.copy(ownReminder = LocalTime(17, 0)), doctor))

        val plan = LocalApply.shownPlan(withReminder, listOf(Action.EditTask("a1", laundry)), mondayAfternoon)

        assertNull(plan.task("task-laundry").ownReminder)
    }

    @Test
    fun `AC-2 an unsent own reminder for only this time shows on that time and not on the series`() {
        val plan = shown(Action.EditOccurrence("a1", "task-laundry", MONDAY, ownReminder = LocalTime(18, 0)))

        assertEquals(
            LocalTime(18, 0),
            plan.occurrences
                .single { it.id == "occ-laundry-mon" }
                .overrides
                ?.ownReminder,
        )
        assertNull(plan.task("task-laundry").ownReminder)
    }
}
