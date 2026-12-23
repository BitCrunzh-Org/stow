package app.stow.ui.settings

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runComposeUiTest
import app.stow.api.AppViewDto
import app.stow.api.BusyBlockDto
import app.stow.api.PauseDto
import app.stow.domain.PreferredTime
import app.stow.ui.resources.Res
import app.stow.ui.resources.settings_busy_private
import app.stow.ui.resources.settings_time_zone
import app.stow.ui.screenReaderLabel
import app.stow.ui.settings.PlanSettingsFixtures.CHOIR
import app.stow.ui.settings.PlanSettingsFixtures.SCHOOL
import app.stow.ui.settings.PlanSettingsFixtures.SETTINGS
import app.stow.ui.settings.PlanSettingsFixtures.ZONE
import app.stow.ui.shownText
import app.stow.ui.text.plainWords
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * T-28 part 1 plan settings in the settings screen (spec 003 AC-41 without the account, AC-50 UI, AC-19 time
 * zone shown, AC-43 labels) as Compose UI tests on the JVM target (CI only). The screen is stateless: it shows
 * a `PlanSettingsState` (see [PlanSettingsFlowTest]) and reports taps to `PlanSettingsActions`
 * ([RecordingPlanActions]). The settings are [PlanSettingsFixtures.SETTINGS].
 *
 * API (plan 003 `shared/ui` `settings`; names chosen by these tests), package `app.stow.ui.settings`:
 * - `@Composable fun SettingsScreen(views: ViewSettingsState, viewActions: ViewSettingsActions,
 *    planSettings: PlanSettingsState, planActions: PlanSettingsActions, onClose: () -> Unit)`: the heading and
 *   close button of T-27 and one tab per `SettingsPage`; it opens on `SettingsPage.VIEWS` (the T-27 view
 *   settings) and keeps the chosen page itself. Each page is a plain scrolling column, so every row exists and
 *   can be scrolled to. Part 2 adds the account as one more page.
 * - `enum class SettingsPage { VIEWS, DAYS, BUSY, PLANNING }`: the view settings; day limits and waking hours
 *   per weekday; busy time; the planner settings, the times of day and the time zone
 * - `interface PlanSettingsActions` with `dayLimit(day, energy, tasks)`, `wakingHours(day, start, end)`,
 *   `gracePeriod(minutes)`, `lookAheadDays(days)`, `autoMove(on)`, `cancelNearNextRepeat(days: Int?)` (null is
 *   off), `askAfterMoves(moves)`, `lateMarkingDays(days)`, `timeOfDay(part: PreferredTime, start, end)`,
 *   `addBusy()`, `editBusy(index)`, `draft(block: BusyBlockDto)`, `saveBusy()`, `cancelBusy()`,
 *   `removeBusy(index)`; each stepper reports the whole new value
 * - in `SettingsTags`: `fun page(page: SettingsPage)`; steppers have a value node and two icon buttons tagged
 *   `less(tag)` and `more(tag)` (for times: earlier and later), each with a Danish screen reader label;
 *   `energy(day)`, `tasks(day)`, `wakingStart(day)`, `wakingEnd(day)`; `GRACE`, `LOOK_AHEAD`, `CANCEL_NEAR`,
 *   `ASK_AFTER`, `LATE_MARKING`, `timeOfDayStart(part)`, `timeOfDayEnd(part)` (steppers); `AUTO_MOVE` and
 *   `CANCEL_NEAR_ON` (switch rows, tag on the toggleable row); `TIME_ZONE` (text only); `busy(index)` (a busy
 *   row showing its title, or "Optaget" without one, its days and hours, and a Private mark; tapping it opens
 *   it), `BUSY_ADD`; in the busy editor (shown on the busy page while `busyDraft` is set): `BUSY_TITLE` (text
 *   field), `BUSY_PRIVATE` (switch row), `busyDay(day)` (chips), `BUSY_START`, `BUSY_END`, `BUSY_ENERGY`,
 *   `BUSY_REST` (steppers), `pause(index)` (shows the pause's first and last day), `pauseRemove(index)` (icon
 *   button), `BUSY_ADD_PAUSE`, `BUSY_SAVE`, `BUSY_CANCEL`, `BUSY_REMOVE` (only for a block already saved);
 *   `PROBLEM` (the problem, on the open page)
 * - in `app.stow.ui.text`: `fun PlanSettingsProblem.plainWords(): StringResource`
 * - Danish strings `settings_time_zone` ("Tidszone: %1$s. Den følger telefonen.") and `settings_busy_private`
 *   ("Privat")
 *
 * Readings chosen where the spec is open: times are shown as HH:mm (08:00) as in setup; dates as day/month
 * (21/12) as in the other views. Picking a pause's dates is left to the implementer (a date range picker); the
 * tests check that the control is there and that pauses are shown and can be removed.
 */
@OptIn(ExperimentalTestApi::class)
class PlanSettingsScreenTest {
    private val actions = RecordingPlanActions()

    private val christmas = PauseDto(LocalDate(2026, 12, 21), LocalDate(2027, 1, 1))

    private val noViewActions =
        object : ViewSettingsActions {
            override fun startView(view: AppViewDto) = Unit

            override fun shown(
                view: AppViewDto,
                shown: Boolean,
            ) = Unit

            override fun calendar(on: Boolean) = Unit

            override fun detailsOf(view: AppViewDto) = Unit

            override fun subtaskProgress(on: Boolean) = Unit

            override fun detail(
                view: AppViewDto,
                detail: ViewDetail,
                on: Boolean,
            ) = Unit
        }

    private fun text(
        resource: StringResource,
        vararg args: Any,
    ): String = runBlocking { getString(resource, *args) }

    private fun ComposeUiTest.show(
        page: SettingsPage,
        state: PlanSettingsState = PlanSettingsState(settings = SETTINGS),
    ) {
        setContent {
            SettingsScreen(
                views = ViewSettingsState(),
                viewActions = noViewActions,
                planSettings = state,
                planActions = actions,
                onClose = {},
                account = AccountState(),
                accountActions = NoAccountActions,
                reminders = ReminderSettingsState(),
                reminderActions = RecordingReminderActions(),
            )
        }
        onNodeWithTag(SettingsTags.page(page)).performClick()
    }

    private fun ComposeUiTest.showEditor(
        draft: BusyDraft,
        problem: PlanSettingsProblem? = null,
    ) = show(SettingsPage.BUSY, PlanSettingsState(settings = SETTINGS, busyDraft = draft, problem = problem))

    private fun ComposeUiTest.click(tag: String) {
        onNodeWithTag(tag).performScrollTo().performClick()
    }

    private fun ComposeUiTest.shown(tag: String): String = onNodeWithTag(tag).performScrollTo().shownText()

    /** The times in the one tap reported, such as `waking SATURDAY 10:30 23:00`, as start and end. */
    private fun reportedTimes(): Pair<LocalTime, LocalTime> {
        val words = actions.taps.single().split(" ")
        return LocalTime.parse(words[words.size - 2]) to LocalTime.parse(words.last())
    }

    /** The number at the end of the one tap reported, such as `grace 75`. */
    private fun reportedNumber(): Int =
        actions.taps
            .single()
            .substringAfterLast(" ")
            .toInt()

    private fun lastDraft(): BusyBlockDto = assertNotNull(actions.drafts.lastOrNull(), "no draft was reported")

    // Pages

    @Test
    fun `AC-41 settings have a labelled tab for views days busy time and planning`() =
        runComposeUiTest {
            show(SettingsPage.VIEWS)

            SettingsPage.entries.forEach { page ->
                assertTrue(onNodeWithTag(SettingsTags.page(page)).shownText().isNotBlank(), "tab $page has no words")
            }
        }

    @Test
    fun `AC-41 the view settings are still there on their own page`() =
        runComposeUiTest {
            show(SettingsPage.DAYS)

            onNodeWithTag(SettingsTags.page(SettingsPage.VIEWS)).performClick()

            onNodeWithTag(SettingsTags.CALENDAR).performScrollTo().assertExists()
        }

    // Day limits and waking hours per weekday

    @Test
    fun `AC-41 the days page shows energy and tasks for every weekday`() =
        runComposeUiTest {
            show(SettingsPage.DAYS)

            assertTrue("5" in shown(SettingsTags.energy(DayOfWeek.MONDAY)))
            assertTrue("4" in shown(SettingsTags.tasks(DayOfWeek.MONDAY)))
            DayOfWeek.entries.drop(1).forEach { day ->
                assertTrue("8" in shown(SettingsTags.energy(day)), "energy on $day")
                assertTrue("6" in shown(SettingsTags.tasks(day)), "tasks on $day")
            }
        }

    @Test
    fun `AC-41 more energy on Monday reports Monday with one point more`() =
        runComposeUiTest {
            show(SettingsPage.DAYS)

            click(SettingsTags.more(SettingsTags.energy(DayOfWeek.MONDAY)))

            assertEquals(listOf("day limit MONDAY 6 4"), actions.taps)
        }

    @Test
    fun `AC-41 fewer tasks on Friday reports Friday with one task less`() =
        runComposeUiTest {
            show(SettingsPage.DAYS)

            click(SettingsTags.less(SettingsTags.tasks(DayOfWeek.FRIDAY)))

            assertEquals(listOf("day limit FRIDAY 8 5"), actions.taps)
        }

    @Test
    fun `AC-41 the days page shows the waking hours of every weekday`() =
        runComposeUiTest {
            show(SettingsPage.DAYS)

            assertTrue("10:00" in shown(SettingsTags.wakingStart(DayOfWeek.SATURDAY)))
            assertTrue("23:00" in shown(SettingsTags.wakingEnd(DayOfWeek.SATURDAY)))
            DayOfWeek.entries.filter { it != DayOfWeek.SATURDAY }.forEach { day ->
                assertTrue("08:00" in shown(SettingsTags.wakingStart(day)), "start on $day")
                assertTrue("22:00" in shown(SettingsTags.wakingEnd(day)), "end on $day")
            }
        }

    @Test
    fun `AC-41 a later waking start on Saturday reports a later start and the same end`() =
        runComposeUiTest {
            show(SettingsPage.DAYS)

            click(SettingsTags.more(SettingsTags.wakingStart(DayOfWeek.SATURDAY)))

            assertTrue(actions.taps.single().startsWith("waking SATURDAY "))
            val (start, end) = reportedTimes()
            assertTrue(start > LocalTime(10, 0))
            assertEquals(LocalTime(23, 0), end)
        }

    @Test
    fun `AC-41 an earlier waking end on Sunday reports the same start and an earlier end`() =
        runComposeUiTest {
            show(SettingsPage.DAYS)

            click(SettingsTags.less(SettingsTags.wakingEnd(DayOfWeek.SUNDAY)))

            assertTrue(actions.taps.single().startsWith("waking SUNDAY "))
            val (start, end) = reportedTimes()
            assertEquals(LocalTime(8, 0), start)
            assertTrue(end < LocalTime(22, 0))
        }

    @Test
    fun `AC-43 the day buttons have Danish labels for the screen reader`() =
        runComposeUiTest {
            show(SettingsPage.DAYS)

            val tags =
                listOf(
                    SettingsTags.energy(DayOfWeek.MONDAY),
                    SettingsTags.tasks(DayOfWeek.MONDAY),
                    SettingsTags.wakingStart(DayOfWeek.MONDAY),
                    SettingsTags.wakingEnd(DayOfWeek.MONDAY),
                )
            tags.flatMap { listOf(SettingsTags.less(it), SettingsTags.more(it)) }.forEach { button ->
                val label = onNodeWithTag(button).performScrollTo().screenReaderLabel()
                assertTrue(label.isNotBlank(), "$button has no label")
            }
        }

    // Busy time list

    @Test
    fun `AC-50 busy time shows its title days and hours`() =
        runComposeUiTest {
            show(SettingsPage.BUSY)

            val school = shown(SettingsTags.busy(0))
            assertTrue("Skole" in school, school)
            assertTrue("08:00" in school && "15:00" in school, school)
            assertFalse(text(Res.string.settings_busy_private) in school, school)
        }

    @Test
    fun `AC-41 busy time without a title shows as Optaget`() =
        runComposeUiTest {
            show(SettingsPage.BUSY)

            assertTrue("Optaget" in shown(SettingsTags.busy(1)))
        }

    @Test
    fun `AC-50 private busy time is marked Private`() =
        runComposeUiTest {
            show(SettingsPage.BUSY)

            assertTrue(text(Res.string.settings_busy_private) in shown(SettingsTags.busy(1)))
        }

    @Test
    fun `AC-41 tapping busy time opens it`() =
        runComposeUiTest {
            show(SettingsPage.BUSY)

            click(SettingsTags.busy(1))

            assertEquals(listOf("edit busy 1"), actions.taps)
        }

    @Test
    fun `AC-41 the add button adds busy time`() =
        runComposeUiTest {
            show(SettingsPage.BUSY)

            assertTrue(shown(SettingsTags.BUSY_ADD).isNotBlank(), "the add button has no words")
            click(SettingsTags.BUSY_ADD)

            assertEquals(listOf("add busy"), actions.taps)
        }

    // Busy time editor

    @Test
    fun `AC-50 the editor shows the title in its field`() =
        runComposeUiTest {
            showEditor(BusyDraft(0, SCHOOL))

            onNodeWithTag(SettingsTags.BUSY_TITLE).performScrollTo().assertTextContains("Skole")
        }

    @Test
    fun `AC-50 typing a title reports the draft with that title`() =
        runComposeUiTest {
            showEditor(BusyDraft(1, CHOIR))

            onNodeWithTag(SettingsTags.BUSY_TITLE).performScrollTo().performTextInput("Kor")

            assertEquals(CHOIR.copy(title = "Kor"), lastDraft())
        }

    @Test
    fun `AC-50 the Private switch reports the draft made private`() =
        runComposeUiTest {
            showEditor(BusyDraft(0, SCHOOL))

            onNodeWithTag(SettingsTags.BUSY_PRIVATE).performScrollTo().assertIsOff()
            click(SettingsTags.BUSY_PRIVATE)

            assertEquals(SCHOOL.copy(private = true), lastDraft())
        }

    @Test
    fun `AC-50 the Private switch is on for private busy time`() =
        runComposeUiTest {
            showEditor(BusyDraft(1, CHOIR))

            onNodeWithTag(SettingsTags.BUSY_PRIVATE).performScrollTo().assertIsOn()
        }

    @Test
    fun `AC-41 a weekday chip adds Saturday to the busy days`() =
        runComposeUiTest {
            showEditor(BusyDraft(0, SCHOOL))

            click(SettingsTags.busyDay(DayOfWeek.SATURDAY))

            assertEquals(SCHOOL.days.toSet() + DayOfWeek.SATURDAY, lastDraft().days.toSet())
        }

    @Test
    fun `AC-41 a chosen weekday chip takes Monday out of the busy days`() =
        runComposeUiTest {
            showEditor(BusyDraft(0, SCHOOL))

            click(SettingsTags.busyDay(DayOfWeek.MONDAY))

            assertEquals(SCHOOL.days.toSet() - DayOfWeek.MONDAY, lastDraft().days.toSet())
        }

    @Test
    fun `AC-41 the editor reports a later start and an earlier end`() =
        runComposeUiTest {
            showEditor(BusyDraft(0, SCHOOL))

            click(SettingsTags.more(SettingsTags.BUSY_START))
            assertTrue(lastDraft().start > SCHOOL.start)
            click(SettingsTags.less(SettingsTags.BUSY_END))
            assertTrue(lastDraft().end < SCHOOL.end)
        }

    @Test
    fun `AC-41 the editor reports more energy and more rest after`() =
        runComposeUiTest {
            showEditor(BusyDraft(0, SCHOOL))

            click(SettingsTags.more(SettingsTags.BUSY_ENERGY))
            assertEquals(SCHOOL.energy + 1, lastDraft().energy)
            click(SettingsTags.more(SettingsTags.BUSY_REST))
            assertTrue(lastDraft().restAfterMinutes > SCHOOL.restAfterMinutes)
        }

    @Test
    fun `AC-41 the editor shows a pause with its first and last day`() =
        runComposeUiTest {
            showEditor(BusyDraft(0, SCHOOL.copy(pauses = listOf(christmas))))

            val pause = shown(SettingsTags.pause(0))
            assertTrue("21/12" in pause && "1/1" in pause, pause)
        }

    @Test
    fun `AC-41 removing a pause reports the draft without it`() =
        runComposeUiTest {
            showEditor(BusyDraft(0, SCHOOL.copy(pauses = listOf(christmas))))

            val label = onNodeWithTag(SettingsTags.pauseRemove(0)).performScrollTo().screenReaderLabel()
            assertTrue(label.isNotBlank(), "the remove pause button has no label")
            click(SettingsTags.pauseRemove(0))

            assertEquals(SCHOOL, lastDraft())
        }

    @Test
    fun `AC-41 the editor offers to pause the busy time`() =
        runComposeUiTest {
            showEditor(BusyDraft(0, SCHOOL))

            assertTrue(shown(SettingsTags.BUSY_ADD_PAUSE).isNotBlank())
        }

    @Test
    fun `AC-41 the editor saves cancels and removes`() =
        runComposeUiTest {
            showEditor(BusyDraft(0, SCHOOL))

            click(SettingsTags.BUSY_SAVE)
            click(SettingsTags.BUSY_CANCEL)
            click(SettingsTags.BUSY_REMOVE)

            assertEquals(listOf("save busy", "cancel busy", "remove busy 0"), actions.taps)
        }

    @Test
    fun `AC-41 new busy time has nothing to remove`() =
        runComposeUiTest {
            val empty = BusyBlockDto(emptyList(), LocalTime(8, 0), LocalTime(15, 0), 4, 60, emptyList())
            showEditor(BusyDraft(null, empty))

            onNodeWithTag(SettingsTags.BUSY_SAVE).performScrollTo().assertExists()
            onNodeWithTag(SettingsTags.BUSY_REMOVE).assertDoesNotExist()
        }

    @Test
    fun `AC-41 the editor says in plain words why busy time was not saved`() =
        runComposeUiTest {
            showEditor(BusyDraft(0, SCHOOL), PlanSettingsProblem.TITLE_TOO_LONG)

            assertEquals(text(PlanSettingsProblem.TITLE_TOO_LONG.plainWords()), shown(SettingsTags.PROBLEM))
        }

    @Test
    fun `AC-41 the days page says in plain words why waking hours were not saved`() =
        runComposeUiTest {
            val state = PlanSettingsState(settings = SETTINGS, problem = PlanSettingsProblem.END_NOT_AFTER_START)
            show(SettingsPage.DAYS, state)

            assertEquals(text(PlanSettingsProblem.END_NOT_AFTER_START.plainWords()), shown(SettingsTags.PROBLEM))
        }

    @Test
    fun `AC-41 every problem has its own plain words`() {
        val words = PlanSettingsProblem.entries.associateWith { text(it.plainWords()) }

        words.forEach { (problem, text) -> assertTrue(text.isNotBlank(), "$problem has no words") }
        assertEquals(words.size, words.values.toSet().size, "two problems share the same words: $words")
    }

    // Planner settings, times of day and the time zone

    @Test
    fun `AC-41 the planning page shows the planner settings`() =
        runComposeUiTest {
            show(SettingsPage.PLANNING)

            assertTrue("60" in shown(SettingsTags.GRACE))
            assertTrue("14" in shown(SettingsTags.LOOK_AHEAD))
            assertTrue("2" in shown(SettingsTags.CANCEL_NEAR))
            assertTrue("3" in shown(SettingsTags.ASK_AFTER))
            assertTrue("7" in shown(SettingsTags.LATE_MARKING))
            onNodeWithTag(SettingsTags.AUTO_MOVE).performScrollTo().assertIsOn()
            onNodeWithTag(SettingsTags.CANCEL_NEAR_ON).performScrollTo().assertIsOn()
        }

    @Test
    fun `AC-41 a longer grace period is reported`() =
        runComposeUiTest {
            show(SettingsPage.PLANNING)

            click(SettingsTags.more(SettingsTags.GRACE))

            assertTrue(actions.taps.single().startsWith("grace "))
            assertTrue(reportedNumber() > 60)
        }

    @Test
    fun `AC-41 looking further ahead is reported`() =
        runComposeUiTest {
            show(SettingsPage.PLANNING)

            click(SettingsTags.more(SettingsTags.LOOK_AHEAD))

            assertTrue(actions.taps.single().startsWith("look ahead "))
            assertTrue(reportedNumber() > 14)
        }

    @Test
    fun `AC-41 asking after fewer moves is reported`() =
        runComposeUiTest {
            show(SettingsPage.PLANNING)

            click(SettingsTags.less(SettingsTags.ASK_AFTER))

            assertTrue(actions.taps.single().startsWith("ask after "))
            assertTrue(reportedNumber() in 0 until 3)
        }

    @Test
    fun `AC-41 more late-marking days are reported`() =
        runComposeUiTest {
            show(SettingsPage.PLANNING)

            click(SettingsTags.more(SettingsTags.LATE_MARKING))

            assertTrue(actions.taps.single().startsWith("late marking "))
            assertTrue(reportedNumber() > 7)
        }

    @Test
    fun `AC-41 more days for cancel near next repeat are reported`() =
        runComposeUiTest {
            show(SettingsPage.PLANNING)

            click(SettingsTags.more(SettingsTags.CANCEL_NEAR))

            assertTrue(actions.taps.single().startsWith("cancel near "))
            assertTrue(reportedNumber() > 2)
        }

    @Test
    fun `AC-41 the auto-move switch turns the default off`() =
        runComposeUiTest {
            show(SettingsPage.PLANNING)

            click(SettingsTags.AUTO_MOVE)

            assertEquals(listOf("auto move false"), actions.taps)
        }

    @Test
    fun `AC-41 cancel near next repeat can be switched off`() =
        runComposeUiTest {
            show(SettingsPage.PLANNING)

            click(SettingsTags.CANCEL_NEAR_ON)

            assertEquals(listOf("cancel near null"), actions.taps)
        }

    @Test
    fun `AC-41 cancel near next repeat switched on again reports a number of days`() =
        runComposeUiTest {
            val off = SETTINGS.copy(cancelNearNextRepeatDays = null)
            show(SettingsPage.PLANNING, PlanSettingsState(settings = off))

            onNodeWithTag(SettingsTags.CANCEL_NEAR_ON).performScrollTo().assertIsOff()
            click(SettingsTags.CANCEL_NEAR_ON)

            assertTrue(actions.taps.single().startsWith("cancel near "))
            assertTrue(reportedNumber() > 0)
        }

    @Test
    fun `AC-41 the planning page shows the times of day`() =
        runComposeUiTest {
            show(SettingsPage.PLANNING)

            assertTrue("08:00" in shown(SettingsTags.timeOfDayStart(PreferredTime.MORNING)))
            assertTrue("12:00" in shown(SettingsTags.timeOfDayEnd(PreferredTime.MORNING)))
            assertTrue("17:00" in shown(SettingsTags.timeOfDayEnd(PreferredTime.AFTERNOON)))
            assertTrue("22:00" in shown(SettingsTags.timeOfDayEnd(PreferredTime.EVENING)))
        }

    @Test
    fun `AC-41 an earlier morning start is reported with the same end`() =
        runComposeUiTest {
            show(SettingsPage.PLANNING)

            click(SettingsTags.less(SettingsTags.timeOfDayStart(PreferredTime.MORNING)))

            assertTrue(actions.taps.single().startsWith("time of day MORNING "))
            val (start, end) = reportedTimes()
            assertTrue(start < LocalTime(8, 0))
            assertEquals(LocalTime(12, 0), end)
        }

    @Test
    fun `AC-19 the planning page shows the plan time zone`() =
        runComposeUiTest {
            show(SettingsPage.PLANNING)

            assertEquals(text(Res.string.settings_time_zone, ZONE), shown(SettingsTags.TIME_ZONE))
        }

    @Test
    fun `AC-19 the time zone follows the phone and cannot be changed by hand`() =
        runComposeUiTest {
            show(SettingsPage.PLANNING)

            onNodeWithTag(SettingsTags.TIME_ZONE).performScrollTo().assertHasNoClickAction()
        }
}
