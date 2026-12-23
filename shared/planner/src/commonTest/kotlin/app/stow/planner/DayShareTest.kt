package app.stow.planner

import app.stow.domain.BusyBlock
import app.stow.domain.DayLimit
import app.stow.domain.DayLimits
import app.stow.domain.Energy
import app.stow.domain.Now
import app.stow.domain.Occurrence
import app.stow.domain.OccurrenceOverrides
import app.stow.domain.OccurrenceStatus
import app.stow.domain.Task
import app.stow.domain.TaskId
import app.stow.domain.TaskType
import app.stow.domain.UserSettings
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Spec 005 T-4, AC-18 (plan 005 "Rules", `DayShare`): a day's load with the
 * part of it that comes from private tasks. The day is Friday 18 December
 * 2026 with room for 8 points and 6 tasks, as in *Helpers* "Worked example"
 * step 4.
 *
 * Contract assumed here (for the implementer), next to `Planner.dayLoad`:
 *
 *     data class DayShare(val load: DayLoad, val privateEnergy: Int, val privateCount: Int)
 *     fun Planner.dayShare(input: PlanInput, date: LocalDate): DayShare
 */
class DayShareTest {
    private val friday = LocalDate(2026, 12, 18)
    private val saturday = LocalDate(2026, 12, 19)

    private fun task(
        id: String,
        energy: Int,
        private: Boolean = false,
        date: LocalDate = friday,
    ): Task =
        Task
            .create(TaskId(id), title = "Task $id", date = date, type = TaskType.HOUSEHOLD, energy = Energy(energy))
            .copy(private = private)

    private fun Task.occurrence(
        status: OccurrenceStatus = OccurrenceStatus.PLANNED,
        overrides: OccurrenceOverrides? = null,
    ) = Occurrence(taskId = id, date = date, time = null, status = status, overrides = overrides)

    private fun shareOf(
        tasks: List<Task>,
        occurrences: List<Occurrence> = tasks.map { it.occurrence() },
        busy: List<BusyBlock> = emptyList(),
    ): DayShare =
        Planner.dayShare(
            PlanInput(
                now = Now(friday, LocalTime(7, 0)),
                tasks = tasks,
                occurrences = occurrences,
                limits = DayLimits.everyDay(DayLimit(energy = 8, tasks = 6)),
                waking = UserSettings.DEFAULT.wakingHours,
                busy = busy,
                settings = UserSettings.DEFAULT,
            ),
            friday,
        )

    @Test
    fun `AC-18 a day of 7 points with a private task of 2 has 2 points and 1 task from private tasks`() {
        val share = shareOf(listOf(task("a", 3), task("b", 2), task("p", 2, private = true)))

        // Without the private task the day would be 5 of 8 points and have room left.
        val sevenPoints = DayLoad(energy = 7, count = 3, LoadLevel.FULL)
        assertEquals(DayShare(sevenPoints, privateEnergy = 2, privateCount = 1), share)
    }

    @Test
    fun `AC-18 a day without private tasks has no private share`() {
        val share = shareOf(listOf(task("a", 3), task("p", 2, private = true, date = saturday)))

        assertEquals(DayShare(DayLoad(energy = 3, count = 1, LoadLevel.ROOM_LEFT), 0, 0), share)
    }

    @Test
    fun `AC-18 only planned private tasks are in the share as in the load`() {
        val done = task("done", 3, private = true)
        val waiting = task("waiting", 3, private = true)
        val planned = task("planned", 1, private = true)

        val share =
            shareOf(
                listOf(done, waiting, planned),
                listOf(
                    done.occurrence(OccurrenceStatus.DONE),
                    waiting.occurrence(OccurrenceStatus.WAITING),
                    planned.occurrence(),
                ),
            )

        assertEquals(DayShare(DayLoad(energy = 1, count = 1, LoadLevel.ROOM_LEFT), 1, 1), share)
    }

    @Test
    fun `AC-18 the share uses the energy changed for this one time`() {
        val task = task("p", 3, private = true)

        val share = shareOf(listOf(task), listOf(task.occurrence(overrides = OccurrenceOverrides(energy = Energy(1)))))

        assertEquals(1, share.load.energy)
        assertEquals(1, share.privateEnergy)
    }

    @Test
    fun `AC-18 busy time counts in the load but is never part of the share of private tasks`() {
        val block = BusyBlock(setOf(DayOfWeek.FRIDAY), LocalTime(9, 0), LocalTime(12, 0), energy = 4, private = true)

        val share = shareOf(listOf(task("p", 2, private = true)), busy = listOf(block))

        assertEquals(6, share.load.energy)
        assertEquals(2, share.privateEnergy)
        assertEquals(1, share.privateCount)
    }
}
