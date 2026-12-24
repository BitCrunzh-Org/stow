package app.stow.ui.helper

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.runComposeUiTest
import app.stow.api.RepeatRuleDto
import app.stow.api.helper.HelperEndedDto
import app.stow.api.helper.HelperPlan
import app.stow.api.helper.HelperTaskDto
import app.stow.client.helper.HelperArea
import app.stow.client.helper.HelperPlanState
import app.stow.domain.TaskType
import app.stow.ui.helper.HelperScreenFixtures.TODAY
import app.stow.ui.helper.HelperScreenFixtures.TUESDAY
import app.stow.ui.helper.HelperScreenFixtures.shown
import app.stow.ui.resources.Res
import app.stow.ui.resources.helper_statistics_about
import app.stow.ui.resources.helper_statistics_count
import app.stow.ui.resources.helper_statistics_dates
import app.stow.ui.resources.helper_statistics_days
import app.stow.ui.resources.helper_statistics_last_30_days
import app.stow.ui.resources.helper_statistics_last_7_days
import app.stow.ui.resources.helper_statistics_moved
import app.stow.ui.resources.helper_statistics_none
import app.stow.ui.resources.helper_statistics_not_allowed
import app.stow.ui.resources.helper_statistics_overall
import app.stow.ui.resources.helper_statistics_types
import app.stow.ui.resources.helper_statistics_week
import app.stow.ui.resources.helper_statistics_weeks
import app.stow.ui.resources.helper_tasks_repeating
import app.stow.ui.resources.task_form_pick_cancel
import app.stow.ui.resources.task_form_pick_ok
import app.stow.ui.resources.task_type_daily_care
import app.stow.ui.resources.task_type_household
import app.stow.ui.resources.task_type_other
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getPluralString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Slice 005 T-18, second part (AC-26, AC-20, AC-22, AC-44): the Statistics area, on Monday 14 December 2026. What
 * counts and in which order is in `CompletionStatsTest` and `HelperStatisticsViewTest`.
 *
 * API: [HelperTags] gains the choices `STATS_LAST_7`, `STATS_LAST_30` and `STATS_DATES` (selectable; the last opens a
 * date range picker with the buttons OK and Annuller of `PauseDialog`), `STATS_DAYS` (the period as dates),
 * `STATS_ABOUT` (that private tasks are left out), `STATS_OVERALL`, `STATS_NONE`, `STATS_NOT_ALLOWED`, and the rows
 * `statsWeek(monday)`, `statsType(type)` and `statsTask(taskId)`.
 *
 * Danish strings for the owner to read: `helper_statistics_about` ("Private opgaver er ikke talt med."),
 * `helper_statistics_last_7_days` ("Sidste 7 dage"), `helper_statistics_last_30_days` ("Sidste 30 dage"),
 * `helper_statistics_dates` ("Vælg datoer"), `helper_statistics_days` ("Fra %1$s til %2$s"),
 * `helper_statistics_count` ("%1$d af %2$d udført"), `helper_statistics_overall` ("I alt"),
 * `helper_statistics_weeks` ("Pr. uge"), `helper_statistics_week` ("Ugen fra %1$s"), `helper_statistics_types` ("Pr.
 * type"), plural `helper_statistics_moved` ("Flyttet %1$d gang" / "Flyttet %1$d gange"), `helper_statistics_none`
 * ("Der er ingen opgaver at tælle med i de her dage.") and `helper_statistics_not_allowed` ("Du har ikke adgang til
 * statistik lige nu."). Repeating tasks stand under the Tasks area's "Gentager sig".
 *
 * Readings:
 * - The area opens on the last 7 days. The chosen period is kept while the page is open, as the Tasks filter is.
 * - The picker opens on the period shown, with its days chosen. One day alone is a period of that day, as in a pause.
 *   Cancel keeps the period there was.
 * - A week is named by its Monday, also when the period starts later in that week.
 * - A repeating task that did not move says so with the number, "Flyttet 0 gange".
 * - Without the permission the area stays in the menu, as one of the six, with one line and nothing to choose.
 * - When nothing counts in the period there is one line in place of the numbers, no "0 af 0".
 * - A row is read as one by a screen reader. Rows are not controls: nothing opens from here.
 */
@OptIn(ExperimentalTestApi::class)
class HelperStatisticsScreenTest {
    private val fixtures = HelperScreenFixtures
    private val teeth =
        fixtures.medicine.copy(id = "teeth", title = "Børste tænder", repeat = RepeatRuleDto.Daily)
    private val laundry = fixtures.laundry.copy(repeat = RepeatRuleDto.Weekdays(listOf(TODAY.dayOfWeek)))
    private val bank = fixtures.call.copy(type = TaskType.OTHER)
    private val periods = listOf(HelperTags.STATS_LAST_7, HelperTags.STATS_LAST_30, HelperTags.STATS_DATES)

    private val thisWeek = TODAY
    private val lastWeek = LocalDate(2026, 12, 7)

    private val rows =
        listOf(thisWeek, lastWeek).map { HelperTags.statsWeek(it) } +
            listOf(TaskType.DAILY_CARE, TaskType.HOUSEHOLD, TaskType.OTHER).map { HelperTags.statsType(it) } +
            listOf(teeth, laundry).map { HelperTags.statsTask(it.id) }

    /** Teeth 5 of 7 in the last 7 days and twice before; laundry once in them and once before; the bank once. */
    private val plan =
        fixtures.plan.copy(
            tasks = listOf(teeth, laundry, bank),
            occurrences = emptyList(),
            moves = emptyList(),
            statistics =
                listOf(0, 1, 2, 3, 4, 5, 6, 10, 20).map { ended(teeth, it, done = it !in setOf(2, 5)) } +
                    ended(laundry, daysAgo = 3, moves = 2) +
                    ended(laundry, daysAgo = 10, done = false, moves = 1) +
                    ended(bank, daysAgo = 1, done = false, moves = 1),
        )

    private fun ended(
        task: HelperTaskDto,
        daysAgo: Int,
        done: Boolean = true,
        moves: Int = 0,
    ) = HelperEndedDto(task.id, TODAY.minus(daysAgo, DateTimeUnit.DAY), done, moves)

    private fun onStatistics(
        plan: HelperPlan = this.plan,
        test: ComposeUiTest.(HelperPage) -> Unit,
    ) = listOf(HelperPage.PHONE, HelperPage.WIDE).forEach { size ->
        runComposeUiTest { test(HelperPage(this, size, shown(plan)).open(HelperArea.STATISTICS)) }
    }

    private fun count(
        done: Int,
        planned: Int,
    ) = words(Res.string.helper_statistics_count, done, planned)

    private fun moved(times: Int) = runBlocking { getPluralString(Res.plurals.helper_statistics_moved, times, times) }

    private fun ComposeUiTest.assertSays(
        tag: String,
        vararg expected: String,
    ) = says(tag).let { said -> expected.forEach { assertTrue(it in said, "\"$it\" is not in: $said") } }

    private fun ComposeUiTest.assertPeriod(
        chosen: String,
        from: String,
        to: String,
    ) {
        periods.forEach { tag ->
            onNodeWithTag(tag).run { if (tag == chosen) assertIsSelected() else assertIsNotSelected() }
        }
        assertEquals(words(Res.string.helper_statistics_days, from, to), says(HelperTags.STATS_DAYS).trim())
    }

    /** [day] of December in the open date picker. */
    private fun ComposeUiTest.december(day: Int) =
        onNode(
            hasClickAction() and hasAnyAncestor(isDialog()) and
                SemanticsMatcher("$day December") {
                    val said = it.says()
                    Regex("""\b$day\b.*2026""") in said && "dec" in said.lowercase()
                },
        )

    private fun ComposeUiTest.answerPicker(button: StringResource) {
        onNodeWithText(words(button)).performClick()
        waitForIdle()
    }

    private fun ComposeUiTest.press(
        tag: String,
        key: Key,
    ) {
        onNodeWithTag(tag).performKeyInput { pressKey(key) }
        waitForIdle()
    }

    // ---- The numbers -------------------------------------------------------------

    @Test
    fun `AC-26 Statistics opens on the last 7 days with the numbers overall per week and per type`() =
        onStatistics {
            assertPeriod(HelperTags.STATS_LAST_7, "8/12", "14/12")
            assertSays(HelperTags.STATS_OVERALL, count(6, 9))
            assertSays(HelperTags.statsWeek(lastWeek), words(Res.string.helper_statistics_week, "7/12"), count(5, 8))
            assertSays(HelperTags.statsWeek(thisWeek), words(Res.string.helper_statistics_week, "14/12"), count(1, 1))
            val types =
                listOf(
                    Triple(TaskType.DAILY_CARE, Res.string.task_type_daily_care, count(5, 7)),
                    Triple(TaskType.HOUSEHOLD, Res.string.task_type_household, count(1, 1)),
                    Triple(TaskType.OTHER, Res.string.task_type_other, count(0, 1)),
                )
            types.forEach { (type, name, count) -> assertSays(HelperTags.statsType(type), words(name), count) }
            assertFalse(isShown(HelperTags.statsType(TaskType.APPOINTMENT)), "no appointment has ended")
        }

    @Test
    fun `AC-26 each repeating task says done of planned and how many times it moved`() =
        onStatistics {
            assertSays(HelperTags.statsTask("teeth"), "Børste tænder", count(5, 7), moved(0))
            assertSays(HelperTags.statsTask("laundry"), "Vask tøj", count(1, 1), moved(2))
            assertFalse(isShown(HelperTags.statsTask(bank.id)), "a single task has no row")
            assertFalse(bank.title in pageSays())
        }

    @Test
    fun `AC-26 a line says that private tasks are left out also when there is nothing to count`() =
        listOf(plan, plan.copy(statistics = emptyList())).forEach { shownPlan ->
            onStatistics(shownPlan) {
                assertEquals(words(Res.string.helper_statistics_about), says(HelperTags.STATS_ABOUT).trim())
                assertTrue("private" in says(HelperTags.STATS_ABOUT).lowercase())
            }
        }

    @Test
    fun `AC-26 the numbers are plain counts without percentages`() =
        onStatistics {
            assertTrue("7 af 10" in count(7, 10), count(7, 10))
            val said = pageSays().lowercase()
            assertEquals(emptyList(), listOf("%", "procent").filter { it in said }, said)
            // A screen reader reads a progress bar as a percentage.
            val bars = onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo))
            assertEquals(0, bars.fetchSemanticsNodes().size)
        }

    @Test
    fun `AC-26 a period in which nothing ended says so calmly in place of the numbers`() =
        onStatistics(plan.copy(statistics = listOf(ended(teeth, daysAgo = 10)))) {
            assertEquals(words(Res.string.helper_statistics_none), says(HelperTags.STATS_NONE).trim())
            assertFalse(isShown(HelperTags.STATS_OVERALL))
            assertFalse(count(0, 0) in pageSays())
            val groups = listOf(Res.string.helper_statistics_weeks, Res.string.helper_statistics_types)
            (groups + Res.string.helper_tasks_repeating).forEach { assertFalse(words(it) in pageSays(), words(it)) }

            choose(HelperTags.STATS_LAST_30)
            assertFalse(isShown(HelperTags.STATS_NONE))
            assertSays(HelperTags.STATS_OVERALL, count(1, 1))
        }

    // ---- The period --------------------------------------------------------------

    @Test
    fun `AC-26 choosing the last 30 days changes all the numbers`() =
        onStatistics {
            choose(HelperTags.STATS_LAST_30)

            assertPeriod(HelperTags.STATS_LAST_30, "15/11", "14/12")
            assertSays(HelperTags.STATS_OVERALL, count(8, 12))
            assertSays(HelperTags.statsTask("teeth"), count(7, 9), moved(0))
            assertSays(HelperTags.statsTask("laundry"), count(1, 2), moved(3))
            assertTrue(isShown(HelperTags.statsWeek(LocalDate(2026, 11, 23))))
        }

    @Test
    fun `AC-26 chosen dates are picked in a date range picker`() =
        onStatistics {
            choose(HelperTags.STATS_DATES)
            december(3).performClick()
            december(10).performClick()
            answerPicker(Res.string.task_form_pick_ok)

            assertPeriod(HelperTags.STATS_DATES, "3/12", "10/12")
            assertSays(HelperTags.STATS_OVERALL, count(3, 5))
            assertSays(HelperTags.statsTask("laundry"), count(0, 1), moved(1))

            choose(HelperTags.STATS_DATES)
            december(10).performClick()
            answerPicker(Res.string.task_form_pick_ok)
            assertPeriod(HelperTags.STATS_DATES, "10/12", "10/12")
            assertSays(HelperTags.STATS_OVERALL, count(1, 1))

            choose(HelperTags.STATS_LAST_7)
            assertPeriod(HelperTags.STATS_LAST_7, "8/12", "14/12")
        }

    @Test
    fun `AC-26 the picker starts with the days shown and Cancel keeps the period`() =
        onStatistics {
            choose(HelperTags.STATS_DATES)
            december(3).performClick()
            answerPicker(Res.string.task_form_pick_cancel)
            assertPeriod(HelperTags.STATS_LAST_7, "8/12", "14/12")

            choose(HelperTags.STATS_DATES)
            answerPicker(Res.string.task_form_pick_ok)
            assertPeriod(HelperTags.STATS_DATES, "8/12", "14/12")
            assertSays(HelperTags.STATS_OVERALL, count(6, 9))
        }

    @Test
    fun `AC-21 a new plan and a new day keep the chosen period and change the numbers`() =
        onStatistics { page ->
            choose(HelperTags.STATS_LAST_30)
            choose(HelperTags.area(HelperArea.PLAN))
            choose(HelperTags.area(HelperArea.STATISTICS))
            assertPeriod(HelperTags.STATS_LAST_30, "15/11", "14/12")

            val statistics = plan.statistics.orEmpty() + HelperEndedDto("teeth", TUESDAY, done = true, moves = 1)
            page.now = page.now.copy(date = TUESDAY)
            page.state = shown(plan.copy(today = TUESDAY, statistics = statistics))
            waitForIdle()
            assertPeriod(HelperTags.STATS_LAST_30, "16/11", "15/12")
            assertSays(HelperTags.statsTask("teeth"), count(8, 10), moved(1))
        }

    // ---- What the helper may not see ---------------------------------------------

    @Test
    fun `AC-20 without the permission there is one line and no numbers or periods`() =
        onStatistics { page ->
            page.state = shown(plan.copy(statistics = null, moves = null, waiting = null))
            waitForIdle()

            assertEquals(words(Res.string.helper_statistics_not_allowed), says(HelperTags.STATS_NOT_ALLOWED).trim())
            onNodeWithTag(HelperTags.area(HelperArea.STATISTICS)).assertIsSelected()
            val others =
                periods + HelperTags.STATS_DAYS + HelperTags.STATS_OVERALL + HelperTags.STATS_NONE + HelperTags.COMING
            assertEquals(emptyList(), others.filter { isShown(it) })
            assertFalse(teeth.title in pageSays())

            page.state = shown(plan)
            waitForIdle()
            assertFalse(isShown(HelperTags.STATS_NOT_ALLOWED))
            assertSays(HelperTags.STATS_OVERALL, count(6, 9))
        }

    @Test
    fun `AC-19 a task made private leaves the statistics`() =
        onStatistics { page ->
            val without = plan.statistics.orEmpty().filter { it.taskId != laundry.id }
            page.state = shown(plan.copy(tasks = plan.tasks - laundry, statistics = without))
            waitForIdle()

            assertFalse(laundry.title in pageSays())
            assertSays(HelperTags.STATS_OVERALL, count(5, 8))
        }

    @Test
    fun `AC-15 nothing of the statistics is left on the page during a pause`() =
        onStatistics { page ->
            page.state = HelperPlanState.Paused(TUESDAY)
            waitForIdle()

            assertFalse(isShown(HelperTags.STATS_OVERALL))
            assertFalse(teeth.title in pageSays())
        }

    // ---- Keyboard, screen readers and width --------------------------------------

    @Test
    fun `AC-44 the periods can be reached and chosen with the keyboard`() =
        onStatistics {
            onNodeWithTag(HelperTags.STATS_LAST_7).performScrollTo().requestFocus()
            press(HelperTags.STATS_LAST_7, Key.Tab)
            onNodeWithTag(HelperTags.STATS_LAST_30).assertIsFocused()
            press(HelperTags.STATS_LAST_30, Key.Enter)
            assertPeriod(HelperTags.STATS_LAST_30, "15/11", "14/12")

            press(HelperTags.STATS_LAST_30, Key.Tab)
            onNodeWithTag(HelperTags.STATS_DATES).assertIsFocused()
            press(HelperTags.STATS_DATES, Key.Enter)
            answerPicker(Res.string.task_form_pick_ok)
            assertPeriod(HelperTags.STATS_DATES, "15/11", "14/12")
            onNodeWithTag(HelperTags.STATS_DATES).assertIsFocused()
        }

    @Test
    fun `AC-44 every control has words and only the periods are controls`() =
        onStatistics {
            assertSays(HelperTags.STATS_LAST_7, words(Res.string.helper_statistics_last_7_days))
            assertSays(HelperTags.STATS_LAST_30, words(Res.string.helper_statistics_last_30_days))
            assertSays(HelperTags.STATS_DATES, words(Res.string.helper_statistics_dates))

            val known = HelperArea.entries.map { HelperTags.area(it) } + periods + HelperTags.SIGN_OUT
            val controls = onAllNodes(hasClickAction()).fetchSemanticsNodes()
            assertEquals(known.toSet(), controls.map { it.config.getOrNull(SemanticsProperties.TestTag) }.toSet())
        }

    @Test
    fun `AC-44 the groups are headings and each row is read as one`() =
        onStatistics {
            val headings =
                onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
                    .fetchSemanticsNodes()
                    .map { it.says().trim() }
            val groups =
                listOf(
                    Res.string.helper_statistics_overall,
                    Res.string.helper_statistics_weeks,
                    Res.string.helper_statistics_types,
                    Res.string.helper_tasks_repeating,
                ).map { words(it) }
            assertEquals(emptyList(), groups - headings.toSet(), "not among the headings $headings")

            val inParts = rows.filter { onNodeWithTag(it).fetchSemanticsNode().children.isNotEmpty() }
            assertEquals(emptyList(), inParts, "rows a screen reader reads in parts")
        }

    @Test
    fun `AC-22 the area fits a phone and a wide page also with a long title`() {
        val long = laundry.copy(title = "Vask tøj, hæng det op og læg det på plads i skabet i soveværelset ".repeat(3))
        onStatistics(plan.copy(tasks = listOf(teeth, long, bank))) {
            val page = onNodeWithTag(HelperTags.PAGE).fetchSemanticsNode().boundsInRoot
            val onePart = listOf(HelperTags.STATS_ABOUT, HelperTags.STATS_DAYS, HelperTags.STATS_OVERALL)
            val hasText = SemanticsMatcher.keyIsDefined(SemanticsProperties.Text)
            (periods + onePart + rows).forEach { tag ->
                val whole = onNodeWithTag(tag).fetchSemanticsNode()
                val inside = hasText and hasAnyAncestor(hasTestTag(tag))
                val texts = onAllNodes(inside, useUnmergedTree = true).fetchSemanticsNodes()
                (texts + whole).forEach {
                    val left = it.positionInRoot.x
                    val fits = it.size.width > 0 && left >= page.left && left + it.size.width <= page.right
                    assertTrue(fits, "$tag is outside the page: ${it.says()}")
                }
            }
        }
    }
}
