package app.stow.ui.helper

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocusable
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.runComposeUiTest
import app.stow.api.Action
import app.stow.api.helper.HelperPlan
import app.stow.api.helper.HelperProposalDto
import app.stow.client.helper.HelperArea
import app.stow.client.helper.HelperPlanState
import app.stow.client.helper.HelperSendResult
import app.stow.client.helper.HelperTaskList
import app.stow.domain.Priority
import app.stow.domain.TaskType
import app.stow.ui.helper.HelperScreenFixtures.THURSDAY
import app.stow.ui.helper.HelperScreenFixtures.TODAY
import app.stow.ui.helper.HelperScreenFixtures.TUESDAY
import app.stow.ui.helper.HelperScreenFixtures.shown
import app.stow.ui.resources.Res
import app.stow.ui.resources.day_thursday
import app.stow.ui.resources.expired_none_match
import app.stow.ui.resources.helper_form_ask_first
import app.stow.ui.resources.helper_points
import app.stow.ui.resources.helper_proposed
import app.stow.ui.resources.helper_tasks_expired
import app.stow.ui.resources.helper_tasks_waiting
import app.stow.ui.resources.helper_waits_approval
import app.stow.ui.resources.next_due_today
import app.stow.ui.resources.task_form_save
import app.stow.ui.resources.task_type_appointment
import app.stow.ui.resources.task_type_household
import app.stow.ui.task.TaskFormTags
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Slice 005 T-16, second part (AC-13): "Ask me first" on the helper's page, at 09:00 on Monday 14 December. The
 * sending is in `HelperActionSenderTest`, what the filter does in `HelperTasksViewTest`, and one task from the form to
 * the user's yes in [HelperAppTest].
 *
 * API: `HelperSendResult.Proposed` in `app.stow.client.helper`. [HelperTags] gains `FORM_ASK_FIRST` (the line in the
 * form), `PROPOSED` (what is said once it is sent), `PROPOSALS` (the group with its heading) and
 * `proposal(id: Long)` (a row in it).
 *
 * New Danish strings for the owner to read, the first two with the user's nickname: `helper_form_ask_first` ("%1$s
 * godkender opgaven, før den kommer i planen."), `helper_proposed` ("Sendt. Opgaven venter på, at %1$s godkender
 * den.") and `helper_waits_approval` ("Venter på godkendelse"), the group's heading and also in each row.
 *
 * Readings:
 * - The line is in the form for a new task only, above Save and always in view, and follows the newest plan.
 * - `Proposed` closes the form as `Done` does. What the server answered decides what is said, not `askFirst`, which
 *   may be old: `Done` says nothing more, also when the form had the line.
 * - What is said is read out without taking the focus, which goes back to "Tilføj opgave". It goes by itself after
 *   `MESSAGE_TIME`, as `push_undone` does, since the row stays and says the same. It goes at once when a form is
 *   opened or there is no plan any more.
 * - The group is in the list "Alle" only, above the tasks of the plan. "Venteliste" is for tasks without room.
 * - There is no search in the Tasks area. The filter holds for the group as in every list, so a page filtered to
 *   appointments shows no housework. With a match only there, the page does not say that nothing matches.
 * - A row is read as one thing and has nothing to press. The keyboard goes past it.
 */
@OptIn(ExperimentalTestApi::class)
class HelperProposalsScreenTest {
    private val fixtures = HelperScreenFixtures
    private val choir =
        fixtures.dentist.copy(id = "choir", title = "Korprøve", date = THURSDAY, energy = 3, addedByHelper = true)
    private val stamps = fixtures.tidy.copy(id = "stamps", title = "Køb frimærker", addedByHelper = true)

    /** The older one is for a later day. */
    private val plan =
        fixtures.plan.copy(
            askFirst = true,
            proposals =
                listOf(
                    HelperProposalDto(3, fixtures.FETCHED - 5.minutes, choir),
                    HelperProposalDto(5, fixtures.FETCHED, stamps),
                ),
        )
    private val choirRow = HelperTags.proposal(3)
    private val stampsRow = HelperTags.proposal(5)
    private val approval = words(Res.string.helper_waits_approval)

    private fun onTasks(
        plan: HelperPlan = this.plan,
        test: ComposeUiTest.(HelperPage) -> Unit,
    ) = listOf(HelperPage.PHONE, HelperPage.WIDE).forEach { size ->
        runComposeUiTest { test(HelperPage(this, size, shown(plan)).open(HelperArea.TASKS)) }
    }

    private fun ComposeUiTest.top(tag: String) = onNodeWithTag(tag).fetchSemanticsNode().positionInRoot.y

    private fun ComposeUiTest.show(
        page: HelperPage,
        plan: HelperPlan,
    ) {
        page.state = shown(plan)
        waitForIdle()
    }

    private fun ComposeUiTest.addStamps() {
        choose(HelperTags.TASK_ADD)
        onNodeWithTag(TaskFormTags.TITLE).performTextInput(stamps.title)
        choose(TaskFormTags.SAVE)
    }

    @Test
    fun `AC-13 tasks that wait for approval stand first oldest first with the day and time wished`() =
        onTasks { page ->
            val heading = SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)
            onNode(heading and hasText(approval) and hasAnyAncestor(hasTestTag(HelperTags.PROPOSALS))).assertExists()
            val expected =
                mapOf(
                    choirRow to
                        listOf(
                            choir.title,
                            words(Res.string.task_type_appointment),
                            words(Res.string.day_thursday),
                            "17/12",
                            "10:00",
                            words(Res.string.helper_points, 3),
                            approval,
                        ),
                    stampsRow to
                        listOf(
                            stamps.title,
                            words(Res.string.task_type_household),
                            words(Res.string.next_due_today),
                            words(Res.string.helper_points, 2),
                            approval,
                        ),
                )
            expected.forEach { (row, all) ->
                val said = says(row)
                all.forEach { assertTrue(it in said, "\"$it\" is not in: $said") }
            }
            val tops = listOf(choirRow, stampsRow, HelperTags.listed("medicine")).map { top(it) }
            assertEquals(tops.sorted().distinct(), tops, "the group is first and its oldest row is first in it")

            show(page, plan.copy(proposals = emptyList()))
            assertFalse(isShown(HelperTags.PROPOSALS))
            assertFalse(approval in pageSays())
        }

    @Test
    fun `AC-13 a task that waits for approval is in no count no other list and no other area`() =
        onTasks {
            val counted =
                mapOf(
                    HelperTaskList.WAITING to Res.string.helper_tasks_waiting,
                    HelperTaskList.EXPIRED to Res.string.helper_tasks_expired,
                )
            counted.forEach { (list, words) ->
                assertEquals(words(words, 0), says(HelperTags.taskList(list)).trim())
                choose(HelperTags.taskList(list))
                assertTrue(isShown(HelperTags.TASKS_NONE), "$list")
                assertFalse(isShown(HelperTags.PROPOSALS), "$list")
            }

            (HelperArea.entries - HelperArea.TASKS).forEach { area ->
                choose(HelperTags.area(area))
                if (area == HelperArea.PLAN) choose(HelperTags.day(THURSDAY))
                val said = pageSays()
                listOf(choir.title, stamps.title, approval).forEach { assertFalse(it in said, "\"$it\" in $area") }
            }
        }

    @Test
    fun `AC-13 AC-44 a waiting row is read as one thing and the keyboard goes past it as there is nothing to do`() =
        onTasks {
            listOf(choirRow, stampsRow).forEach {
                val row = onNodeWithTag(it).fetchSemanticsNode()
                assertTrue(row.config.isMergingSemanticsOfDescendants, "$it is read in pieces")
            }
            val inGroup = hasAnyAncestor(hasTestTag(HelperTags.PROPOSALS))
            val controls = onAllNodes(inGroup and (hasClickAction() or isFocusable()), useUnmergedTree = true)
            assertEquals(0, controls.fetchSemanticsNodes().size)

            val lastFilter = HelperTags.filterPriority(Priority.entries.last())
            onNodeWithTag(lastFilter).performScrollTo().requestFocus()
            onNodeWithTag(lastFilter).performKeyInput { pressKey(Key.Tab) }
            waitForIdle()
            onNodeWithTag(HelperTags.listed("medicine")).assertIsFocused()
        }

    @Test
    fun `AC-13 the filter holds for the group and a match only there is not called none`() =
        onTasks(plan.copy(tasks = emptyList(), occurrences = emptyList(), moves = emptyList())) { page ->
            assertFalse(isShown(HelperTags.TASKS_NONE), "two tasks show")

            choose(HelperTags.filterType(TaskType.APPOINTMENT))
            assertTrue(isShown(choirRow))
            assertFalse(isShown(stampsRow) || isShown(HelperTags.TASKS_NONE))

            choose(HelperTags.filterPriority(Priority.LOW))
            assertFalse(isShown(HelperTags.PROPOSALS))
            assertEquals(words(Res.string.expired_none_match), says(HelperTags.TASKS_NONE).trim())

            choose(HelperTags.FILTER_CLEAR)
            assertTrue(isShown(choirRow) && isShown(stampsRow))
            show(page, page.shownPlan().copy(proposals = emptyList()))
            assertTrue(isShown(HelperTags.TASKS_NONE))
        }

    private fun HelperPage.shownPlan() = assertIs<HelperPlanState.Shown>(state).plan

    @Test
    fun `AC-13 AC-15 an approved task is an ordinary one a declined one just goes and a pause shows nothing`() =
        onTasks { page ->
            val planned = plan.occurrences.first { it.taskId == fixtures.tidy.id }
            val approved =
                plan.copy(
                    tasks = plan.tasks + stamps,
                    occurrences = plan.occurrences + planned.copy(taskId = stamps.id, moved = false),
                    proposals = plan.proposals.take(1),
                )
            show(page, approved)
            assertFalse(isShown(stampsRow))
            assertFalse(approval in says(HelperTags.listed(stamps.id)))
            choose(HelperTags.listed(stamps.id))
            assertTrue(isShown(HelperTags.TASK_EDIT), "it can be edited as any other")
            choose(HelperTags.DETAILS_CLOSE)

            page.state = HelperPlanState.Paused(TUESDAY)
            waitForIdle()
            assertFalse(choir.title in pageSays() || approval in pageSays())

            show(page, approved.copy(proposals = emptyList()))
            assertFalse(choir.title in pageSays() || approval in pageSays())
            assertFalse(isShown(HelperTags.PROPOSED) || isShown(HelperTags.SEND_PROBLEM_OK), "nothing is said of it")
        }

    @Test
    fun `AC-13 AC-30 the form says that the user approves a new task first and only while that is so`() =
        onTasks { page ->
            choose(HelperTags.TASK_ADD)
            assertEquals(words(Res.string.helper_form_ask_first, "Sara"), says(HelperTags.FORM_ASK_FIRST).trim())
            assertEquals(words(Res.string.task_form_save), says(TaskFormTags.SAVE).trim())
            val line = onNodeWithTag(HelperTags.FORM_ASK_FIRST).fetchSemanticsNode().boundsInRoot
            val save = onNodeWithTag(TaskFormTags.SAVE).fetchSemanticsNode().boundsInRoot
            assertTrue(line.height > 0 && line.bottom <= save.top, "in view above Save: $line, $save")

            show(page, plan.copy(askFirst = false))
            assertFalse(isShown(HelperTags.FORM_ASK_FIRST))
            show(page, plan)
            assertTrue(isShown(HelperTags.FORM_ASK_FIRST), "switched on while the form is open")
            choose(TaskFormTags.CLOSE)

            choose(HelperTags.listed(fixtures.tidy.id))
            choose(HelperTags.TASK_EDIT)
            assertTrue(isShown(TaskFormTags.TITLE))
            assertFalse(isShown(HelperTags.FORM_ASK_FIRST), "an edit does not wait")
        }

    @Test
    fun `AC-13 what the server answered decides whether a new task is told as sent for approval`() {
        for (askFirst in listOf(true, false)) {
            onTasks(plan.copy(askFirst = askFirst, proposals = emptyList())) { page ->
                page.answer = { HelperSendResult.Done }
                addStamps()
                assertFalse(isShown(TaskFormTags.TITLE))
                assertFalse(isShown(HelperTags.PROPOSED), "it is in the plan, askFirst $askFirst")

                page.answer = { HelperSendResult.Proposed }
                addStamps()
                assertFalse(isShown(TaskFormTags.TITLE), "the form is still open, askFirst $askFirst")
                assertEquals(words(Res.string.helper_proposed, "Sara"), says(HelperTags.PROPOSED).trim())
                assertFalse(isShown(HelperTags.SEND_PROBLEM))
                assertEquals(
                    2,
                    page.sent
                        .map { assertIs<Action.AddTask>(it.single()).task.id }
                        .distinct()
                        .size,
                )
            }
        }
    }

    @Test
    fun `AC-13 AC-44 that it is sent is read out and goes by itself or with the next form or the plan`() =
        onTasks { page ->
            page.answer = { HelperSendResult.Proposed }
            addStamps()
            val said = onNodeWithTag(HelperTags.PROPOSED).fetchSemanticsNode()
            assertEquals(LiveRegionMode.Polite, said.config.getOrNull(SemanticsProperties.LiveRegion))
            onNodeWithTag(HelperTags.TASK_ADD).assertIsFocused()

            mainClock.advanceTimeBy(10.seconds.inWholeMilliseconds)
            waitForIdle()
            assertFalse(isShown(HelperTags.PROPOSED))

            addStamps()
            assertTrue(isShown(HelperTags.PROPOSED), "said again for the next one")
            choose(HelperTags.TASK_ADD)
            choose(TaskFormTags.CLOSE)
            assertFalse(isShown(HelperTags.PROPOSED), "it is about the one before")

            addStamps()
            page.state = HelperPlanState.Paused(TUESDAY)
            waitForIdle()
            show(page, plan)
            assertFalse(isShown(HelperTags.PROPOSED))
        }
}
