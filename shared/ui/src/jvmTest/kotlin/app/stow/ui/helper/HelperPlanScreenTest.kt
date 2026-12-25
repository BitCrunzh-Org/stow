package app.stow.ui.helper

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.runComposeUiTest
import app.stow.api.helper.HelperPlan
import app.stow.api.helper.HelperTaskDto
import app.stow.client.helper.HelperArea
import app.stow.client.helper.HelperPlanState
import app.stow.ui.helper.HelperScreenFixtures.LAST_DAY
import app.stow.ui.helper.HelperScreenFixtures.THURSDAY
import app.stow.ui.helper.HelperScreenFixtures.TODAY
import app.stow.ui.helper.HelperScreenFixtures.TUESDAY
import app.stow.ui.helper.HelperScreenFixtures.WEDNESDAY
import app.stow.ui.helper.HelperScreenFixtures.at
import app.stow.ui.helper.HelperScreenFixtures.call
import app.stow.ui.helper.HelperScreenFixtures.dentist
import app.stow.ui.helper.HelperScreenFixtures.evening
import app.stow.ui.helper.HelperScreenFixtures.laundry
import app.stow.ui.helper.HelperScreenFixtures.medicine
import app.stow.ui.helper.HelperScreenFixtures.plan
import app.stow.ui.helper.HelperScreenFixtures.shopping
import app.stow.ui.helper.HelperScreenFixtures.shown
import app.stow.ui.helper.HelperScreenFixtures.tidy
import app.stow.ui.helper.HelperScreenFixtures.twelvePoints
import app.stow.ui.helper.HelperScreenFixtures.walk
import app.stow.ui.helper.HelperScreenFixtures.withoutHistory
import app.stow.ui.resources.Res
import app.stow.ui.resources.day_monday
import app.stow.ui.resources.day_thursday
import app.stow.ui.resources.helper_day_empty
import app.stow.ui.resources.helper_day_energy
import app.stow.ui.resources.helper_day_energy_private
import app.stow.ui.resources.helper_day_tasks
import app.stow.ui.resources.helper_day_tasks_private
import app.stow.ui.resources.helper_history_by_user
import app.stow.ui.resources.helper_legend_private
import app.stow.ui.resources.helper_legend_shared
import app.stow.ui.resources.helper_move_made_room
import app.stow.ui.resources.helper_moved
import app.stow.ui.resources.helper_no_plan_yet
import app.stow.ui.resources.helper_plan_of
import app.stow.ui.resources.helper_points
import app.stow.ui.resources.helper_status_done
import app.stow.ui.resources.helper_status_missed
import app.stow.ui.resources.helper_status_not_marked
import app.stow.ui.resources.helper_status_planned
import app.stow.ui.resources.helper_status_skipped
import app.stow.ui.resources.history_by_planner
import app.stow.ui.resources.history_empty
import app.stow.ui.resources.history_moved
import app.stow.ui.resources.load_full
import app.stow.ui.resources.load_over
import app.stow.ui.resources.move_by_hand
import app.stow.ui.resources.moved_from
import app.stow.ui.resources.next_anchored
import app.stow.ui.resources.today_busy
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import org.jetbrains.compose.resources.getPluralString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Slice 005 T-6 (AC-24, AC-18, AC-20, AC-22, AC-44): the Plan area, over the made-up plan of
 * [HelperScreenFixtures] at 09:00. The frame and its API are in [HelperFrameScreenTest].
 *
 * API (names chosen here): [HelperTags] gains `day(date)` (a day of the week's bars), `DAY` (the chosen day's
 * panel, with its load), `task(taskId, repeatDate)`, `BUSY`, `LEGEND`, `DETAILS`, `DETAILS_CLOSE`, `HISTORY` and
 * `move(id)`. Danish strings, texts for the owner to read; `%n$d` in the order points, limit, private:
 * `helper_plan_of` ("%1$ss plan"), `helper_day_energy` ("7 af 8 point"), `helper_day_energy_private` ("7 af 8
 * point, 2 fra private opgaver"), `helper_day_tasks` ("4 af 6 opgaver"), plural `helper_day_tasks_private` by the
 * private number ("5 af 6 opgaver, 1 privat"), `helper_points` ("%1$d point"), `helper_legend_shared`,
 * `helper_legend_private`, `helper_status_*`, `helper_moved` ("Flyttet"), `helper_history_by_user` ("Flyttet af
 * %1$s"), `helper_move_made_room` ("Gav plads til en anden opgave"), `helper_day_empty`, `helper_no_plan_yet`.
 * Load levels, reasons and dates such as 13/12 are the phone's words.
 *
 * Readings: a day says its level only when it is full or over. "Flyttet af dig" and "Flyttet af Stow" on the row
 * would be wrong here: the helper is not the user, and the user may have moved it. Escape closes the details.
 */
@OptIn(ExperimentalTestApi::class)
class HelperPlanScreenTest {
    private fun onPlan(
        state: HelperPlanState = shown(),
        test: ComposeUiTest.(HelperPage) -> Unit,
    ) = runComposeUiTest { test(HelperPage(this, state = state).open(HelperArea.PLAN)) }

    private fun ComposeUiTest.row(task: HelperTaskDto) = says(HelperTags.task(task.id, TODAY))

    private fun ComposeUiTest.assertSays(
        said: String,
        vararg expected: String,
    ) = expected.forEach { assertTrue(it in said, "\"$it\" is not in: $said") }

    private fun ComposeUiTest.top(tag: String) = onNodeWithTag(tag).fetchSemanticsNode().positionInRoot.y

    private fun tasksPrivate(
        tasks: Int,
        limit: Int,
        private: Int,
    ) = runBlocking { getPluralString(Res.plurals.helper_day_tasks_private, private, tasks, limit, private) }

    // ---- The days and their load -------------------------------------------------

    @Test
    fun `AC-24 Plan shows every day from today to the look-ahead limit in order`() =
        onPlan {
            assertSays(says(HelperTags.HEADING), words(Res.string.helper_plan_of, "Sara"))
            val shown = plan.days.map { onNodeWithTag(HelperTags.day(it.date)).fetchSemanticsNode() }
            val order = shown.sortedWith(compareBy({ it.positionInRoot.y }, { it.positionInRoot.x }))
            assertEquals(shown.map { it.id }, order.map { it.id })
            assertSays(says(HelperTags.day(TODAY)), words(Res.string.day_monday).take(SHORT_DAY), "14")
            assertSays(says(HelperTags.day(THURSDAY)), words(Res.string.day_thursday).take(SHORT_DAY), "17")
            onNodeWithTag(HelperTags.day(TODAY)).assertIsSelected()
        }

    @Test
    fun `AC-18 each day says its load and private share in words`() =
        onPlan {
            assertSays(says(HelperTags.day(TODAY)), words(Res.string.helper_day_energy_private, 7, 8, 2))
            val full = says(HelperTags.day(TUESDAY))
            assertSays(full, words(Res.string.helper_day_energy, 8, 8), words(Res.string.load_full))
            assertFalse("privat" in full, "nothing is private that day: $full")
            val over = says(HelperTags.day(THURSDAY))
            assertSays(over, words(Res.string.helper_day_energy_private, 9, 8, 1), words(Res.string.load_over))
            val legend = arrayOf(Res.string.helper_legend_shared, Res.string.helper_legend_private)
            assertSays(says(HelperTags.LEGEND), *legend.map { words(it) }.toTypedArray())
        }

    @Test
    fun `AC-18 the chosen day says its points and tasks with the private share`() =
        onPlan {
            val today = arrayOf(words(Res.string.helper_day_energy_private, 7, 8, 2), tasksPrivate(5, 6, 1))
            assertSays(says(HelperTags.DAY), *today)

            choose(HelperTags.day(THURSDAY))
            assertSays(says(HelperTags.DAY), tasksPrivate(4, 6, 2), words(Res.string.load_over))

            choose(HelperTags.day(WEDNESDAY))
            val open = arrayOf(words(Res.string.helper_day_energy, 3, 8), words(Res.string.helper_day_tasks, 2, 6))
            assertSays(says(HelperTags.DAY), *open)
        }

    @Test
    fun `AC-24 choosing a day shows its tasks at both widths`() =
        listOf(HelperPage.PHONE, HelperPage.WIDE).forEach { size ->
            runComposeUiTest {
                HelperPage(this, size).open(HelperArea.PLAN)
                assertTrue(isShown(HelperTags.task(shopping.id, TODAY)))

                choose(HelperTags.day(TUESDAY))
                assertTrue(isShown(HelperTags.task(dentist.id, TODAY)))
                assertFalse(isShown(HelperTags.task(shopping.id, TODAY)))

                choose(HelperTags.day(LAST_DAY))
                onNodeWithTag(HelperTags.day(LAST_DAY)).assertIsSelected()
                assertSays(says(HelperTags.DAY), words(Res.string.helper_day_empty))
            }
        }

    // ---- The days on a phone 390 dp wide --------------------------------------------

    private fun onPhone(
        plan: HelperPlan = twelvePoints,
        test: ComposeUiTest.() -> Unit,
    ) = runComposeUiTest {
        HelperPage(this, HelperPage.PHONE_390, shown(plan)).open(HelperArea.PLAN)
        test()
    }

    private fun ComposeUiTest.day(date: LocalDate) = onNodeWithTag(HelperTags.day(date)).fetchSemanticsNode()

    /** Whether the whole width of the day is on the screen: what is scrolled away is cut off its bounds. */
    private fun ComposeUiTest.isInView(date: LocalDate) = day(date).run { boundsInRoot.width >= size.width - ROUNDING }

    @Test
    fun `AC-22 on a phone all days stand in one row with their points on one line`() {
        // A day alone has the whole width, so its points cannot break.
        var alone = 0
        onPhone(twelvePoints.copy(days = twelvePoints.days.take(1))) { alone = day(TODAY).size.height }
        onPhone {
            val days = twelvePoints.days.map { day(it.date) }
            assertEquals(1, days.map { it.positionInRoot.y }.distinct().size, "the days stand in more than one row")
            assertEquals(setOf(alone), days.map { it.size.height }.toSet(), "the words of a day break onto more lines")
        }
    }

    @Test
    fun `AC-44 on a phone the last day can be scrolled to and chosen and focus brings a day into view`() =
        onPhone {
            assertTrue(isInView(TODAY), "today is not in view at first")
            assertFalse(isInView(LAST_DAY), "all days are in view at once, so the row does not scroll")

            choose(HelperTags.day(LAST_DAY))
            onNodeWithTag(HelperTags.day(LAST_DAY)).assertIsSelected()
            assertTrue(isInView(LAST_DAY), "the chosen day is not in view")
            assertFalse(isInView(TODAY), "today is still in view beside the last day")

            onNodeWithTag(HelperTags.day(TODAY)).requestFocus()
            waitForIdle()
            assertTrue(isInView(TODAY), "the day with keyboard focus is not in view")
            onNodeWithTag(HelperTags.day(TODAY)).performKeyInput { pressKey(Key.Enter) }
            waitForIdle()
            onNodeWithTag(HelperTags.day(TODAY)).assertIsSelected()
        }

    @Test
    fun `AC-24 on a phone the first task of today is on the first screen`() =
        onPhone {
            val today = twelvePoints.occurrences.filter { it.date == TODAY }
            val rows = today.map { onNodeWithTag(HelperTags.task(it.taskId, TODAY)).fetchSemanticsNode() }
            val first = rows.minBy { it.positionInRoot.y }
            val bottom = first.positionInRoot.y + first.size.height - top(HelperPage.PAGE)
            val screen = with(density) { HelperPage.PHONE_390.height.toPx() }
            assertTrue(bottom <= screen, "the first task ends at $bottom, below the screen of $screen")
        }

    @Test
    fun `AC-21 a new plan keeps the chosen day while the plan has it`() =
        onPlan { page ->
            choose(HelperTags.day(TUESDAY))
            page.state = shown(plan.copy(tasks = plan.tasks - shopping))
            waitForIdle()
            onNodeWithTag(HelperTags.day(TUESDAY)).assertIsSelected()

            page.now = page.now.copy(date = WEDNESDAY)
            page.state = shown(plan.copy(today = WEDNESDAY, days = plan.days.filter { it.date >= WEDNESDAY }))
            waitForIdle()
            onNodeWithTag(HelperTags.day(WEDNESDAY)).assertIsSelected()
        }

    @Test
    fun `AC-24 before the user has plan settings Plan says so`() =
        onPlan(shown(plan.copy(tasks = emptyList(), occurrences = emptyList(), days = emptyList()))) {
            assertSays(pageSays(), words(Res.string.helper_no_plan_yet))
            assertFalse(isShown(HelperTags.DAY))
        }

    // ---- The tasks of a day ------------------------------------------------------

    @Test
    fun `AC-24 a task says its title time points and status`() =
        onPlan {
            val status =
                mapOf(
                    medicine to Res.string.helper_status_not_marked,
                    shopping to Res.string.helper_status_planned,
                    laundry to Res.string.helper_status_done,
                    walk to Res.string.helper_status_skipped,
                    call to Res.string.helper_status_missed,
                )
            val different = status.values.distinctBy { words(it) }
            assertEquals(status.size, different.size, "two statuses share their words")
            status.forEach { (task, word) ->
                assertSays(row(task), task.title, words(word), words(Res.string.helper_points, task.energy))
            }
            assertTrue(Regex("""\b11[.:]00\b""") in row(shopping), row(shopping))
        }

    @Test
    fun `AC-24 only an anchored task has the anchor and it has a label`() =
        onPlan {
            val anchored = words(Res.string.next_anchored)
            assertEquals(listOf(medicine), listOf(medicine, shopping, tidy).filter { anchored in row(it) })
        }

    @Test
    fun `AC-24 a moved task says from which day and why`() =
        onPlan {
            assertSays(row(tidy), words(Res.string.moved_from, "12/12"), words(Res.string.move_by_hand))
            assertFalse(words(Res.string.helper_moved) in row(shopping), row(shopping))
        }

    @Test
    fun `AC-20 without the move history a moved task has only its mark`() =
        onPlan(shown(withoutHistory)) {
            assertSays(row(tidy), words(Res.string.helper_moved))
            assertFalse("12/12" in row(tidy), row(tidy))
            assertFalse(words(Res.string.history_by_planner) in row(tidy), "Stow may not be the one who moved it")
        }

    @Test
    fun `AC-24 busy time stands among the tasks in time order`() =
        onPlan {
            val busy = says(HelperTags.BUSY)
            assertSays(busy, words(Res.string.today_busy))
            assertTrue(Regex("""\b13[.:]00\b.*\b15[.:]00\b""") in busy, busy)
            val order = listOf(shopping, evening).map { top(HelperTags.task(it.id, TODAY)) }
            assertTrue(top(HelperTags.BUSY) in order[0]..order[1], "busy time is not between 11 and 18")

            choose(HelperTags.day(WEDNESDAY))
            assertSays(says(HelperTags.BUSY), "Skole")
            choose(HelperTags.day(TUESDAY))
            assertFalse(isShown(HelperTags.BUSY))
        }

    @Test
    fun `AC-24 a task turns to not marked when its time passes without a new plan`() =
        onPlan { page ->
            page.now = at(11, 1)
            waitForIdle()

            assertSays(row(shopping), words(Res.string.helper_status_not_marked))
        }

    @Test
    fun `AC-22 there are no buttons for actions that are not built yet`() =
        onPlan {
            val areas = HelperArea.entries.map { HelperTags.area(it) }
            val today = plan.occurrences.filter { it.date == TODAY }.map { HelperTags.task(it.taskId, TODAY) }
            val movable = listOf(shopping, evening, tidy, call)
            val onCards =
                movable.map { HelperTags.rowMove(it.id, TODAY) } +
                    (movable + medicine + laundry).map { HelperTags.rowDone(it.id, TODAY) }
            val known = areas + plan.days.map { HelperTags.day(it.date) } + today + onCards + HelperTags.SIGN_OUT
            assertEquals(known.toSet(), controlTags(onAllNodes(hasClickAction()).fetchSemanticsNodes()))

            choose(HelperTags.task(medicine.id, TODAY))
            val inDetails = hasClickAction() and hasAnyAncestor(hasTestTag(HelperTags.DETAILS))
            val changes = setOf(HelperTags.TASK_EDIT, HelperTags.TASK_DELETE)
            val inSheet = changes + setOf(HelperTags.DETAILS_CLOSE, HelperTags.TASK_DONE, HelperTags.TASK_SKIP)
            assertEquals(inSheet, controlTags(onAllNodes(inDetails).fetchSemanticsNodes()))
        }

    private fun controlTags(nodes: List<SemanticsNode>) =
        nodes.map { it.config.getOrNull(SemanticsProperties.TestTag) ?: "untagged: ${it.says()}" }.toSet()

    // ---- An open task --------------------------------------------------------------

    @Test
    fun `AC-24 a task opens with its details and closes with the button and with Escape`() =
        onPlan {
            choose(HelperTags.task(shopping.id, TODAY))
            assertSays(says(HelperTags.DETAILS), "Handle ind", "Husk poser", "45")

            choose(HelperTags.DETAILS_CLOSE)
            assertFalse(isShown(HelperTags.DETAILS))

            choose(HelperTags.task(shopping.id, TODAY))
            onNodeWithTag(HelperTags.DETAILS).performKeyInput { pressKey(Key.Escape) }
            waitForIdle()
            assertFalse(isShown(HelperTags.DETAILS))
        }

    @Test
    fun `AC-24 the move history is newest first with day reason and who`() =
        onPlan {
            choose(HelperTags.task(tidy.id, TODAY))

            val byUser = words(Res.string.helper_history_by_user, "Sara")
            val byHand = arrayOf(words(Res.string.history_moved, "12/12", "14/12"), words(Res.string.move_by_hand))
            assertSays(says(HelperTags.move(2)), *byHand, byUser)
            val byStow = words(Res.string.history_by_planner)
            assertSays(says(HelperTags.move(1)), words(Res.string.history_moved, "11/12", "12/12"), byStow)
            assertTrue(top(HelperTags.move(2)) < top(HelperTags.move(1)))
        }

    @Test
    fun `AC-17 a move for a task the helper cannot see says another task`() =
        onPlan {
            choose(HelperTags.task(tidy.id, TODAY))

            assertSays(says(HelperTags.move(1)), words(Res.string.helper_move_made_room))
        }

    @Test
    fun `AC-20 the history shows only with the permission and says when there is none`() {
        onPlan {
            choose(HelperTags.task(shopping.id, TODAY))
            assertSays(says(HelperTags.HISTORY), words(Res.string.history_empty))
        }
        onPlan(shown(withoutHistory)) {
            choose(HelperTags.task(tidy.id, TODAY))
            assertTrue(isShown(HelperTags.DETAILS))
            assertFalse(isShown(HelperTags.HISTORY))
        }
    }

    @Test
    fun `AC-19 an open task closes when it leaves the plan`() =
        onPlan { page ->
            choose(HelperTags.task(tidy.id, TODAY))
            val others = plan.occurrences.filter { it.taskId != tidy.id }
            page.state = shown(plan.copy(tasks = plan.tasks - tidy, occurrences = others))
            waitForIdle()

            assertFalse(isShown(HelperTags.DETAILS))
            assertFalse(tidy.title in pageSays())
        }

    private companion object {
        /** "Man" of "Mandag". */
        const val SHORT_DAY = 3

        /** Pixels a place may be off by rounding. */
        const val ROUNDING = 1
    }
}
