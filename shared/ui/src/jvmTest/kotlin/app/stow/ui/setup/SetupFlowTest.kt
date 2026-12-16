package app.stow.ui.setup

import app.stow.client.setup.SetupAnswers
import app.stow.domain.BusyBlock
import app.stow.domain.DayLimit
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/**
 * T-19 first-start setup (AC-11): the state holder behind the day-limits and
 * school-or-work screens. It hands its answers to `FirstStart.finish`, which
 * enqueues the one `UpdatePlanSettings` (tested in `shared/client`).
 *
 * T-19a (AC-11 as updated, OQ-17 (b)): when the user gives school-or-work days
 * and hours, one more step asks how tiring it is (1 to 6 energy points,
 * prefilled 4) and the rest after it (none, 30, 60 or 90 minutes, prefilled 60).
 *
 * API (plan 003 `shared/ui` `setup`; names chosen by these tests), package `app.stow.ui.setup`:
 * - `data class SchoolOrWorkDefaults(energy: Int, restAfter: Duration)` and
 *   `val SCHOOL_OR_WORK_DEFAULTS = SchoolOrWorkDefaults(energy = 4, restAfter = 60.minutes)`: the prefilled
 *   answers of the energy-and-rest step.
 * - T-19a: `val SCHOOL_OR_WORK_ENERGY_RANGE: IntRange = 1..6` and
 *   `val SCHOOL_OR_WORK_REST_CHOICES: List<Duration> = listOf(0, 30, 60, 90 minutes)` (in that order).
 * - `enum class SetupStep { DAY_LIMITS, SCHOOL_OR_WORK, SCHOOL_OR_WORK_ENERGY, DONE }` (T-19a adds
 *   `SCHOOL_OR_WORK_ENERGY`, the energy-and-rest step)
 * - `enum class SetupProblem { NO_DAYS, END_NOT_AFTER_START }`
 * - `data class SetupState(step, energy = 8, tasks = 6, days: Set<DayOfWeek> = emptySet(),
 *    start: LocalTime, end: LocalTime, problem: SetupProblem? = null,
 *    busyEnergy: Int = 4, restAfter: Duration = 60.minutes)` (T-19a adds the last two)
 * - `class SetupFlow(phoneZone: TimeZone, finish: suspend (SetupAnswers, TimeZone) -> Unit)`, wired as
 *   `SetupFlow(TimeZone.currentSystemDefault(), firstStart::finish)`, with `val state: StateFlow<SetupState>`,
 *   `fun setEnergy(Int)`, `fun setTasks(Int)` (below 0 becomes 0), `fun next()`, `fun toggleDay(DayOfWeek)`,
 *   `fun setHours(start, end)`, `suspend fun skip()`, `suspend fun save()`.
 * - T-19a: `save()` on `SCHOOL_OR_WORK` checks days and hours and, when they are fine, goes on to
 *   `SCHOOL_OR_WORK_ENERGY` without sending anything; `save()` on `SCHOOL_OR_WORK_ENERGY` finishes with one
 *   busy block carrying the chosen energy and rest. `fun setBusyEnergy(Int)` keeps the value within 1..6;
 *   `fun setRestAfter(Duration)` ignores anything that is not one of `SCHOOL_OR_WORK_REST_CHOICES`.
 */
class SetupFlowTest {
    private val zone = TimeZone.of("Europe/Copenhagen")
    private val finished = mutableListOf<Pair<SetupAnswers, TimeZone>>()
    private val flow = SetupFlow(zone) { answers, phoneZone -> finished += answers to phoneZone }

    private fun state() = flow.state.value

    private val weekdays =
        listOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY)

    @Test
    fun `AC-11 setup starts with the day limits prefilled with 8 energy and 6 tasks`() {
        assertEquals(SetupStep.DAY_LIMITS, state().step)
        assertEquals(8, state().energy)
        assertEquals(6, state().tasks)
    }

    @Test
    fun `AC-11 school or work gets energy 4 and rest after 60 minutes by default`() {
        assertEquals(4, SCHOOL_OR_WORK_DEFAULTS.energy)
        assertEquals(60.minutes, SCHOOL_OR_WORK_DEFAULTS.restAfter)
    }

    @Test
    fun `AC-11 after the day limits setup asks about school or work`() {
        flow.next()

        assertEquals(SetupStep.SCHOOL_OR_WORK, state().step)
    }

    @Test
    fun `AC-11 skipping school or work finishes with the prefilled limits for every day and no busy time`() =
        runBlocking {
            flow.next()
            flow.skip()

            assertEquals(listOf(SetupAnswers(DayLimit(8, 6), emptyList()) to zone), finished)
            assertEquals(SetupStep.DONE, state().step)
        }

    @Test
    fun `AC-11 changed day limits are the one limit sent for every weekday`() =
        runBlocking {
            flow.setEnergy(5)
            flow.setTasks(3)
            flow.next()
            flow.skip()

            assertEquals(DayLimit(5, 3), finished.single().first.dayLimit)
        }

    @Test
    fun `AC-11 day limits cannot go below zero`() {
        flow.setEnergy(-1)
        flow.setTasks(-2)

        assertEquals(0, state().energy)
        assertEquals(0, state().tasks)
    }

    /** Answers school on weekdays from 8 to 15 and goes on to the energy-and-rest step. */
    private suspend fun answerSchoolOnWeekdays() {
        flow.next()
        weekdays.forEach(flow::toggleDay)
        flow.setHours(LocalTime(8, 0), LocalTime(15, 0))
        flow.save()
    }

    private fun schoolOnWeekdays(
        energy: Int,
        restAfter: Duration,
    ) = BusyBlock(
        days = weekdays.toSet(),
        start = LocalTime(8, 0),
        end = LocalTime(15, 0),
        energy = energy,
        restAfter = restAfter,
    )

    @Test
    fun `AC-11 after days and hours setup asks how tiring school or work is and sends nothing yet`() =
        runBlocking<Unit> {
            answerSchoolOnWeekdays()

            assertEquals(SetupStep.SCHOOL_OR_WORK_ENERGY, state().step)
            assertEquals(null, state().problem)
            assertTrue(finished.isEmpty())
        }

    @Test
    fun `AC-11 the energy and rest step is prefilled with 4 energy points and 60 minutes rest`() =
        runBlocking<Unit> {
            answerSchoolOnWeekdays()

            assertEquals(4, state().busyEnergy)
            assertEquals(60.minutes, state().restAfter)
        }

    @Test
    fun `AC-11 the energy and rest step offers 1 to 6 points and none 30 60 or 90 minutes rest`() {
        assertEquals(1..6, SCHOOL_OR_WORK_ENERGY_RANGE)
        assertEquals(listOf(0.minutes, 30.minutes, 60.minutes, 90.minutes), SCHOOL_OR_WORK_REST_CHOICES)
    }

    @Test
    fun `AC-11 school on weekdays 8 to 15 left as prefilled is one busy block with 4 points and 60 minutes`() =
        runBlocking<Unit> {
            answerSchoolOnWeekdays()
            flow.save()

            val expected = schoolOnWeekdays(energy = 4, restAfter = 60.minutes)
            assertEquals(listOf(SetupAnswers(DayLimit(8, 6), listOf(expected)) to zone), finished)
            assertEquals(SetupStep.DONE, state().step)
        }

    @Test
    fun `AC-11 the chosen energy and rest after are the ones in the busy block sent`() =
        runBlocking<Unit> {
            answerSchoolOnWeekdays()
            flow.setBusyEnergy(2)
            flow.setRestAfter(90.minutes)
            flow.save()

            val expected = schoolOnWeekdays(energy = 2, restAfter = 90.minutes)
            assertEquals(listOf(SetupAnswers(DayLimit(8, 6), listOf(expected)) to zone), finished)
        }

    @Test
    fun `AC-11 no rest after school or work can be chosen`() =
        runBlocking<Unit> {
            answerSchoolOnWeekdays()
            flow.setRestAfter(0.minutes)
            flow.save()

            assertEquals(
                Duration.ZERO,
                finished
                    .single()
                    .first.schoolOrWork
                    .single()
                    .restAfter,
            )
        }

    @Test
    fun `AC-11 school or work energy cannot go below 1 or above 6`() =
        runBlocking<Unit> {
            answerSchoolOnWeekdays()

            flow.setBusyEnergy(0)
            assertEquals(1, state().busyEnergy)
            flow.setBusyEnergy(7)
            assertEquals(6, state().busyEnergy)
            flow.setBusyEnergy(-3)
            assertEquals(1, state().busyEnergy)
        }

    @Test
    fun `AC-11 a rest after that is not none 30 60 or 90 minutes is not taken`() =
        runBlocking<Unit> {
            answerSchoolOnWeekdays()
            flow.setRestAfter(30.minutes)
            flow.setRestAfter(45.minutes)
            flow.setRestAfter(120.minutes)
            flow.setRestAfter((-30).minutes)

            assertEquals(30.minutes, state().restAfter)
        }

    @Test
    fun `AC-11 every energy from 1 to 6 and every rest choice can be chosen`() =
        runBlocking<Unit> {
            answerSchoolOnWeekdays()

            (1..6).forEach {
                flow.setBusyEnergy(it)
                assertEquals(it, state().busyEnergy)
            }
            listOf(0.minutes, 30.minutes, 60.minutes, 90.minutes).forEach {
                flow.setRestAfter(it)
                assertEquals(it, state().restAfter)
            }
        }

    @Test
    fun `AC-11 skipping school or work skips the energy and rest step`() =
        runBlocking<Unit> {
            flow.next()
            flow.skip()

            assertEquals(SetupStep.DONE, state().step)
            assertTrue(
                finished
                    .single()
                    .first.schoolOrWork
                    .isEmpty(),
            )
        }

    @Test
    fun `AC-11 school or work with a problem does not go on to the energy and rest step`() =
        runBlocking<Unit> {
            flow.next()
            flow.save()

            assertEquals(SetupStep.SCHOOL_OR_WORK, state().step)
            assertEquals(SetupProblem.NO_DAYS, state().problem)
        }

    @Test
    fun `AC-11 the energy and rest step sends the day limits and days and hours given before it`() =
        runBlocking<Unit> {
            flow.setEnergy(5)
            flow.setTasks(3)
            flow.next()
            flow.toggleDay(DayOfWeek.SATURDAY)
            flow.setHours(LocalTime(10, 0), LocalTime(16, 30))
            flow.save()
            flow.setBusyEnergy(6)
            flow.setRestAfter(30.minutes)
            flow.save()

            val expected =
                BusyBlock(
                    days = setOf(DayOfWeek.SATURDAY),
                    start = LocalTime(10, 0),
                    end = LocalTime(16, 30),
                    energy = 6,
                    restAfter = 30.minutes,
                )
            assertEquals(listOf(SetupAnswers(DayLimit(5, 3), listOf(expected)) to zone), finished)
        }

    @Test
    fun `AC-11 choosing energy and rest sends nothing until the step is saved`() =
        runBlocking<Unit> {
            answerSchoolOnWeekdays()
            flow.setBusyEnergy(3)
            flow.setRestAfter(0.minutes)

            assertTrue(finished.isEmpty())
            assertEquals(SetupStep.SCHOOL_OR_WORK_ENERGY, state().step)
        }

    @Test
    fun `AC-11 the energy and rest step sends its answers only once even when saved twice`() =
        runBlocking<Unit> {
            answerSchoolOnWeekdays()
            flow.save()
            flow.save()

            assertEquals(1, finished.size)
        }

    @Test
    fun `AC-11 tapping a chosen day again removes it`() {
        flow.next()
        flow.toggleDay(DayOfWeek.MONDAY)
        flow.toggleDay(DayOfWeek.TUESDAY)
        flow.toggleDay(DayOfWeek.MONDAY)

        assertEquals(setOf(DayOfWeek.TUESDAY), state().days)
    }

    @Test
    fun `AC-11 school or work without days is not saved and says so`() =
        runBlocking {
            flow.next()
            flow.setHours(LocalTime(8, 0), LocalTime(15, 0))
            flow.save()

            assertTrue(finished.isEmpty())
            assertEquals(SetupProblem.NO_DAYS, state().problem)
            assertEquals(SetupStep.SCHOOL_OR_WORK, state().step)
        }

    @Test
    fun `AC-11 school or work that ends before it starts is not saved and says so`() =
        runBlocking {
            flow.next()
            flow.toggleDay(DayOfWeek.MONDAY)
            flow.setHours(LocalTime(15, 0), LocalTime(8, 0))
            flow.save()

            assertTrue(finished.isEmpty())
            assertEquals(SetupProblem.END_NOT_AFTER_START, state().problem)
        }

    @Test
    fun `AC-11 nothing is sent while the user is still answering`() {
        flow.setEnergy(7)
        flow.next()
        flow.toggleDay(DayOfWeek.MONDAY)
        flow.setHours(LocalTime(9, 0), LocalTime(12, 0))

        assertTrue(finished.isEmpty())
    }

    @Test
    fun `AC-11 setup sends its answers only once even when finished twice`() =
        runBlocking {
            flow.next()
            flow.skip()
            flow.skip()
            flow.save()

            assertEquals(1, finished.size)
        }
}
