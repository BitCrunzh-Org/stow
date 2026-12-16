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
import kotlin.time.Duration.Companion.minutes

/**
 * T-19 first-start setup (AC-11): the state holder behind the day-limits and
 * school-or-work screens. It hands its answers to `FirstStart.finish`, which
 * enqueues the one `UpdatePlanSettings` (tested in `shared/client`).
 *
 * API (plan 003 `shared/ui` `setup`; names chosen by these tests), package `app.stow.ui.setup`:
 * - `data class SchoolOrWorkDefaults(energy: Int, restAfter: Duration)` and
 *   `val SCHOOL_OR_WORK_DEFAULTS = SchoolOrWorkDefaults(energy = 4, restAfter = 60.minutes)`: the busy
 *   block setup makes. Setup asks only days and hours; both numbers can be changed later in plan settings.
 *   (The owner is being asked; 4 and 60 are the spec's examples, the recommended default.)
 * - `enum class SetupStep { DAY_LIMITS, SCHOOL_OR_WORK, DONE }`
 * - `enum class SetupProblem { NO_DAYS, END_NOT_AFTER_START }`
 * - `data class SetupState(step, energy = 8, tasks = 6, days: Set<DayOfWeek> = emptySet(),
 *    start: LocalTime, end: LocalTime, problem: SetupProblem? = null)`
 * - `class SetupFlow(phoneZone: TimeZone, finish: suspend (SetupAnswers, TimeZone) -> Unit)`, wired as
 *   `SetupFlow(TimeZone.currentSystemDefault(), firstStart::finish)`, with `val state: StateFlow<SetupState>`,
 *   `fun setEnergy(Int)`, `fun setTasks(Int)` (below 0 becomes 0), `fun next()`, `fun toggleDay(DayOfWeek)`,
 *   `fun setHours(start, end)`, `suspend fun skip()`, `suspend fun save()`.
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

    @Test
    fun `AC-11 school on weekdays from 8 to 15 becomes one busy block with the default energy and rest`() =
        runBlocking {
            flow.next()
            weekdays.forEach(flow::toggleDay)
            flow.setHours(LocalTime(8, 0), LocalTime(15, 0))
            flow.save()

            val expected =
                BusyBlock(
                    days = weekdays.toSet(),
                    start = LocalTime(8, 0),
                    end = LocalTime(15, 0),
                    energy = SCHOOL_OR_WORK_DEFAULTS.energy,
                    restAfter = SCHOOL_OR_WORK_DEFAULTS.restAfter,
                )
            assertEquals(listOf(SetupAnswers(DayLimit(8, 6), listOf(expected)) to zone), finished)
            assertEquals(SetupStep.DONE, state().step)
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
