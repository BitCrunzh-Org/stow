package app.stow.ui.setup

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.runComposeUiTest
import app.stow.ui.resources.Res
import app.stow.ui.resources.setup_busy_energy_question
import app.stow.ui.resources.setup_rest_after_question
import app.stow.ui.resources.setup_rest_minutes
import app.stow.ui.resources.setup_rest_none
import app.stow.ui.resources.setup_school_or_work_question
import app.stow.ui.shownText
import app.stow.ui.text.plainWords
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalTime
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/**
 * T-19 setup screens (AC-11) as Compose UI tests on the JVM target (CI only).
 *
 * API (names chosen by these tests), package `app.stow.ui.setup`:
 * - `@Composable fun SetupScreen(state: SetupState, onEnergy: (Int) -> Unit, onTasks: (Int) -> Unit,
 *    onNext: () -> Unit, onToggleDay: (DayOfWeek) -> Unit, onHours: (LocalTime, LocalTime) -> Unit,
 *    onSkip: () -> Unit, onSave: () -> Unit)`
 * - `object SetupTags` with `ENERGY_VALUE`, `ENERGY_LESS`, `ENERGY_MORE`, `TASKS_VALUE`, `TASKS_LESS`,
 *   `TASKS_MORE`, `NEXT`, `QUESTION`, `SKIP`, `SAVE`, `PROBLEM` and `fun day(day: DayOfWeek): String`
 * - in `app.stow.ui.text`: `fun SetupProblem.plainWords(): StringResource`
 * - Danish string `setup_school_or_work_question` ("Do you go to school or work? Which days and hours?")
 *
 * T-19a (AC-11 as updated, OQ-17 (b)), the energy-and-rest step `SetupStep.SCHOOL_OR_WORK_ENERGY`:
 * - `SetupScreen` gains `onBusyEnergy: (Int) -> Unit` and `onRestAfter: (Duration) -> Unit`
 *   (tests pass every argument by name)
 * - `SetupTags.BUSY_ENERGY_QUESTION`, `SetupTags.REST_QUESTION`, `fun SetupTags.busyEnergy(points: Int)`
 *   (one choice per point, 1 to 6 only) and `fun SetupTags.rest(restAfter: Duration)` (one choice per
 *   rest; none, 30, 60, 90 minutes); the choices are selectable and the chosen one is selected;
 *   the step finishes with `SetupTags.SAVE`
 * - Danish strings `setup_busy_energy_question` ("How tiring is school or work?"),
 *   `setup_rest_after_question` ("How much rest do you need after it?"), `setup_rest_none` ("No rest")
 *   and `setup_rest_minutes` ("%1$d min."), used as the rest choices' text
 */
@OptIn(ExperimentalTestApi::class)
class SetupScreenTest {
    private val energies = mutableListOf<Int>()
    private val tasks = mutableListOf<Int>()
    private val toggled = mutableListOf<DayOfWeek>()
    private var nexts = 0
    private var skips = 0
    private var saves = 0
    private val busyEnergies = mutableListOf<Int>()
    private val rests = mutableListOf<Duration>()

    private fun text(
        resource: StringResource,
        vararg args: Any,
    ): String = runBlocking { getString(resource, *args) }

    private fun state(
        step: SetupStep,
        problem: SetupProblem? = null,
    ) = SetupState(step = step, start = LocalTime(8, 0), end = LocalTime(15, 0), problem = problem)

    private fun energyStep(
        busyEnergy: Int = 4,
        restAfter: Duration = 60.minutes,
    ) = state(SetupStep.SCHOOL_OR_WORK_ENERGY).copy(busyEnergy = busyEnergy, restAfter = restAfter)

    private val restChoices = listOf(0.minutes, 30.minutes, 60.minutes, 90.minutes)

    private fun ComposeUiTest.show(state: SetupState) =
        setContent {
            SetupScreen(
                state = state,
                onEnergy = { energies += it },
                onTasks = { tasks += it },
                onNext = { nexts++ },
                onToggleDay = { toggled += it },
                onHours = { _, _ -> },
                onBusyEnergy = { busyEnergies += it },
                onRestAfter = { rests += it },
                onSkip = { skips++ },
                onSave = { saves++ },
            )
        }

    @Test
    fun `AC-11 the day limits step shows 8 energy and 6 tasks`() =
        runComposeUiTest {
            show(state(SetupStep.DAY_LIMITS))

            assertTrue("8" in onNodeWithTag(SetupTags.ENERGY_VALUE).shownText())
            assertTrue("6" in onNodeWithTag(SetupTags.TASKS_VALUE).shownText())
        }

    @Test
    fun `AC-11 the day limits can be raised and lowered`() =
        runComposeUiTest {
            show(state(SetupStep.DAY_LIMITS))

            onNodeWithTag(SetupTags.ENERGY_MORE).performClick()
            onNodeWithTag(SetupTags.TASKS_LESS).performClick()

            assertEquals(listOf(9), energies)
            assertEquals(listOf(5), tasks)
        }

    @Test
    fun `AC-11 the day limits step has a labelled next button`() =
        runComposeUiTest {
            show(state(SetupStep.DAY_LIMITS))

            assertTrue(onNodeWithTag(SetupTags.NEXT).shownText().isNotBlank())
            onNodeWithTag(SetupTags.NEXT).performClick()
            assertEquals(1, nexts)
        }

    @Test
    fun `AC-11 the school or work step asks the question from resources`() =
        runComposeUiTest {
            show(state(SetupStep.SCHOOL_OR_WORK))

            assertEquals(text(Res.string.setup_school_or_work_question), onNodeWithTag(SetupTags.QUESTION).shownText())
        }

    @Test
    fun `AC-11 the school or work step offers every weekday`() =
        runComposeUiTest {
            show(state(SetupStep.SCHOOL_OR_WORK))

            DayOfWeek.entries.forEach { onNodeWithTag(SetupTags.day(it)).assertExists() }
            onNodeWithTag(SetupTags.day(DayOfWeek.WEDNESDAY)).performClick()
            assertEquals(listOf(DayOfWeek.WEDNESDAY), toggled)
        }

    @Test
    fun `AC-11 the school or work step can be skipped or saved with labelled buttons`() =
        runComposeUiTest {
            show(state(SetupStep.SCHOOL_OR_WORK))

            assertTrue(onNodeWithTag(SetupTags.SKIP).shownText().isNotBlank())
            assertTrue(onNodeWithTag(SetupTags.SAVE).shownText().isNotBlank())
            onNodeWithTag(SetupTags.SKIP).performClick()
            onNodeWithTag(SetupTags.SAVE).performClick()

            assertEquals(1, skips)
            assertEquals(1, saves)
        }

    @Test
    fun `AC-11 every setup problem has its own sentence and it is shown`() {
        val words = SetupProblem.entries.associateWith { text(it.plainWords()) }
        assertEquals(
            words.size,
            words.values
                .filter { it.isNotBlank() }
                .toSet()
                .size,
            "setup problem words: $words",
        )

        runComposeUiTest {
            show(state(SetupStep.SCHOOL_OR_WORK, problem = SetupProblem.NO_DAYS))

            assertEquals(words.getValue(SetupProblem.NO_DAYS), onNodeWithTag(SetupTags.PROBLEM).shownText())
        }
    }

    @Test
    fun `AC-11 the energy and rest step asks both questions from resources`() =
        runComposeUiTest {
            show(energyStep())

            assertEquals(
                text(Res.string.setup_busy_energy_question),
                onNodeWithTag(SetupTags.BUSY_ENERGY_QUESTION).shownText(),
            )
            assertEquals(
                text(Res.string.setup_rest_after_question),
                onNodeWithTag(SetupTags.REST_QUESTION).performScrollTo().shownText(),
            )
        }

    @Test
    fun `AC-11 the energy and rest step offers 1 to 6 energy points and nothing outside`() =
        runComposeUiTest {
            show(energyStep())

            (1..6).forEach {
                assertTrue("$it" in onNodeWithTag(SetupTags.busyEnergy(it)).performScrollTo().shownText())
            }
            onNodeWithTag(SetupTags.busyEnergy(0)).assertDoesNotExist()
            onNodeWithTag(SetupTags.busyEnergy(7)).assertDoesNotExist()
        }

    @Test
    fun `AC-11 the energy and rest step offers no rest and 30 60 or 90 minutes in Danish`() =
        runComposeUiTest {
            show(energyStep())

            assertEquals(
                text(Res.string.setup_rest_none),
                onNodeWithTag(SetupTags.rest(0.minutes)).performScrollTo().shownText(),
            )
            listOf(30, 60, 90).forEach {
                assertEquals(
                    text(Res.string.setup_rest_minutes, it),
                    onNodeWithTag(SetupTags.rest(it.minutes)).performScrollTo().shownText(),
                )
            }
        }

    @Test
    fun `AC-11 the energy and rest step shows 4 points and 60 minutes as chosen by default`() =
        runComposeUiTest {
            show(energyStep())

            onNodeWithTag(SetupTags.busyEnergy(4)).performScrollTo().assertIsSelected()
            (1..6).filter { it != 4 }.forEach {
                onNodeWithTag(SetupTags.busyEnergy(it)).performScrollTo().assertIsNotSelected()
            }
            onNodeWithTag(SetupTags.rest(60.minutes)).performScrollTo().assertIsSelected()
            restChoices.filter { it != 60.minutes }.forEach {
                onNodeWithTag(SetupTags.rest(it)).performScrollTo().assertIsNotSelected()
            }
        }

    @Test
    fun `AC-11 the energy and rest step shows the values chosen`() =
        runComposeUiTest {
            show(energyStep(busyEnergy = 2, restAfter = 0.minutes))

            onNodeWithTag(SetupTags.busyEnergy(2)).performScrollTo().assertIsSelected()
            onNodeWithTag(SetupTags.busyEnergy(4)).performScrollTo().assertIsNotSelected()
            onNodeWithTag(SetupTags.rest(0.minutes)).performScrollTo().assertIsSelected()
            onNodeWithTag(SetupTags.rest(60.minutes)).performScrollTo().assertIsNotSelected()
        }

    @Test
    fun `AC-11 tapping an energy and a rest choice passes them on`() =
        runComposeUiTest {
            show(energyStep())

            onNodeWithTag(SetupTags.busyEnergy(6)).performScrollTo().performClick()
            onNodeWithTag(SetupTags.rest(90.minutes)).performScrollTo().performClick()
            onNodeWithTag(SetupTags.rest(0.minutes)).performScrollTo().performClick()

            assertEquals(listOf(6), busyEnergies)
            assertEquals(listOf(90.minutes, 0.minutes), rests)
        }

    @Test
    fun `AC-11 the energy and rest step is saved with a labelled button`() =
        runComposeUiTest {
            show(energyStep())

            val save = onNodeWithTag(SetupTags.SAVE).performScrollTo()
            assertTrue(save.shownText().isNotBlank())
            save.performClick()

            assertEquals(1, saves)
            assertEquals(0, skips)
        }

    @Test
    fun `AC-11 the school or work step does not ask about energy or rest`() =
        runComposeUiTest {
            show(state(SetupStep.SCHOOL_OR_WORK))

            onNodeWithTag(SetupTags.BUSY_ENERGY_QUESTION).assertDoesNotExist()
            onNodeWithTag(SetupTags.REST_QUESTION).assertDoesNotExist()
        }
}
