package app.stow.ui.setup

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import app.stow.ui.resources.Res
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
 */
@OptIn(ExperimentalTestApi::class)
class SetupScreenTest {
    private val energies = mutableListOf<Int>()
    private val tasks = mutableListOf<Int>()
    private val toggled = mutableListOf<DayOfWeek>()
    private var nexts = 0
    private var skips = 0
    private var saves = 0

    private fun text(resource: StringResource): String = runBlocking { getString(resource) }

    private fun state(
        step: SetupStep,
        problem: SetupProblem? = null,
    ) = SetupState(step = step, start = LocalTime(8, 0), end = LocalTime(15, 0), problem = problem)

    private fun ComposeUiTest.show(state: SetupState) =
        setContent {
            SetupScreen(
                state = state,
                onEnergy = { energies += it },
                onTasks = { tasks += it },
                onNext = { nexts++ },
                onToggleDay = { toggled += it },
                onHours = { _, _ -> },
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
}
