package app.stow.ui.week

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import app.stow.client.views.DayPlace
import app.stow.client.views.Today
import app.stow.client.views.TodayRow
import app.stow.domain.Priority
import app.stow.ui.resources.Res
import app.stow.ui.resources.day_thursday
import app.stow.ui.resources.week_back
import app.stow.ui.screenReaderLabel
import app.stow.ui.shownText
import app.stow.ui.today.PushScreenState
import app.stow.ui.today.RecordingTodayActions
import app.stow.ui.today.TodayState
import app.stow.ui.today.TodayTags
import app.stow.ui.week.WeekUiFixtures.THURSDAY
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalTime
import org.jetbrains.compose.resources.getString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * T-23 a day tapped in the Week view opens in the Today layout (spec 003 AC-30), as Compose UI tests on the
 * JVM target (CI only). Thursday 17 December 2026: the doctor at 10:00 and the car wash open for the day.
 *
 * API (names chosen here), package `app.stow.ui.week`:
 * - `@Composable fun OpenDayScreen(state: TodayState, push: PushScreenState, actions: TodayActions,
 *    onBack: () -> Unit)`: a top line with the day's name (`WeekTags.DAY_TITLE`, from `state.today.day`) and a
 *   back button (`WeekTags.DAY_BACK`, labelled `week_back` "Tilbage til ugen", as text or as its screen reader
 *   label when it is an icon), over the Today view (`TodayScreen`) of that day. The app fills `state` from a
 *   `TodayFlow` with `day` set (see `TodayFlowDayTest`).
 * - Danish string: `week_back` ("Tilbage til ugen").
 */
@OptIn(ExperimentalTestApi::class)
class OpenDayScreenTest {
    private val actions = RecordingTodayActions()
    private var backs = 0

    private fun row(
        name: String,
        title: String,
        time: LocalTime? = null,
    ) = TodayRow("occ-$name", "task-$name", THURSDAY, THURSDAY, time, title, 2, 30, null, Priority.NORMAL, false)

    private val doctor = row("doctor", "Læge", LocalTime(10, 0))
    private val car = row("car", "Vaske bil")

    private val thursday =
        Today(
            withTime = listOf(doctor),
            anyTime = listOf(car),
            done = emptyList(),
            earlierNotMarked = emptyList(),
            calendarOn = true,
            calendar = null,
            load = null,
            showPush = false,
            day = THURSDAY,
            place = DayPlace.LATER,
        )

    private fun ComposeUiTest.show() {
        setContent { OpenDayScreen(TodayState(thursday), PushScreenState(), actions) { backs++ } }
    }

    @Test
    fun `AC-30 an opened day shows its name and its tasks in the Today layout`() =
        runComposeUiTest {
            show()

            val name = runBlocking { getString(Res.string.day_thursday) }
            assertTrue(name in onNodeWithTag(WeekTags.DAY_TITLE).shownText())
            onNodeWithTag(TodayTags.GROUP_WITH_TIME).assertExists()
            onNodeWithTag(TodayTags.row(doctor.occurrenceId)).assertExists()
            onNodeWithTag(TodayTags.row(car.occurrenceId)).assertExists()
        }

    @Test
    fun `AC-30 an opened day has a labelled way back to the week`() =
        runComposeUiTest {
            show()

            val back = onNodeWithTag(WeekTags.DAY_BACK)
            val label = back.screenReaderLabel().ifEmpty { back.shownText() }
            assertEquals(runBlocking { getString(Res.string.week_back) }, label)
            back.performClick()

            assertEquals(1, backs)
        }

    @Test
    fun `AC-40 an opened day has its way back to the week and no arrows or way to today`() =
        runComposeUiTest {
            show()

            onNodeWithTag(WeekTags.DAY_BACK).assertExists()
            listOf(TodayTags.DAY_BEFORE, TodayTags.DAY_AFTER, TodayTags.BACK_TO_TODAY, TodayTags.DAY_TITLE).forEach {
                onNodeWithTag(it).assertDoesNotExist()
            }
        }

    @Test
    fun `AC-30 ticking a task on an opened day works as in Today`() =
        runComposeUiTest {
            show()

            onNodeWithTag(TodayTags.tick(car.occurrenceId)).performClick()

            assertEquals(listOf("tick ${car.occurrenceId}"), actions.taps)
        }
}
