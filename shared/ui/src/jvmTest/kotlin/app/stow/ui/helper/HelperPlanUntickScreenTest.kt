package app.stow.ui.helper

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.runComposeUiTest
import app.stow.api.Action
import app.stow.api.AppViewDto
import app.stow.api.RejectReason
import app.stow.api.helper.HelperTaskDto
import app.stow.client.helper.HelperArea
import app.stow.client.helper.HelperPlanState
import app.stow.client.helper.HelperSendResult
import app.stow.client.helper.formOccurrenceId
import app.stow.domain.OccurrenceStatus
import app.stow.domain.helper.PermissionPreset
import app.stow.ui.TickChecks.assertTick
import app.stow.ui.TickChecks.has
import app.stow.ui.helper.HelperScreenFixtures.TODAY
import app.stow.ui.helper.HelperScreenFixtures.laundry
import app.stow.ui.helper.HelperScreenFixtures.medicine
import app.stow.ui.helper.HelperScreenFixtures.shown
import app.stow.ui.helper.HelperScreenFixtures.tidy
import app.stow.ui.resources.Res
import app.stow.ui.resources.helper_send_no_answer
import app.stow.ui.resources.helper_send_refused
import app.stow.ui.today.TodayTags
import kotlinx.coroutines.CompletableDeferred
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

/**
 * Slice 003 T-43 in the helper's Plan (slice 005 AC-49, with AC-22, AC-25, AC-29, AC-34 and AC-44; slice 003 AC-39a):
 * a tick on a card is shown checked and can be taken back. "Vask tøj" is done. What a helper may take back is in
 * `HelperUnmarkTest` (`shared/client`), and that the ticks are turned off on the user's phone in
 * [app.stow.ui.helpers.SeenByHelperScreenTest].
 *
 * API: nothing new. The tick keeps the tag [HelperTags.rowDone], and has the role, state and names of the phone's.
 *
 * Readings:
 * - The tick follows `HelperMarks`, so it is also checked when Done is pressed in the opened task, and not for a Skip.
 * - A task shows as the helper left it from the press until the next plan has come, as a subtask does (AC-47): the
 *   answer comes before the plan, and in between the tick would jump back. When it is not done, it goes back at once.
 * - The mark on a second card sends the first one at once, as before. Pressing the first again then sends
 *   `UnmarkDone` after it.
 * - The words of the status and the Move button follow the plan.
 */
@OptIn(ExperimentalTestApi::class)
class HelperPlanUntickScreenTest {
    private val plan = HelperScreenFixtures.plan
    private val refused = HelperSendResult.Refused(RejectReason.TOO_LATE)

    private fun onPlan(test: ComposeUiTest.(HelperPage) -> Unit) =
        listOf(HelperPage.PHONE, HelperPage.WIDE).forEach { size ->
            runComposeUiTest { test(HelperPage(this, size).open(HelperArea.PLAN)) }
        }

    private fun tick(task: HelperTaskDto) = HelperTags.rowDone(task.id, TODAY)

    private fun ComposeUiTest.pass(seconds: Int) {
        mainClock.advanceTimeBy(seconds * 1_000L)
        waitForIdle()
    }

    private fun done(task: HelperTaskDto): Action = Action.MarkDone("", task.id, TODAY)

    private fun notDone(task: HelperTaskDto): Action = Action.UnmarkDone("", task.id, TODAY)

    /** The next plan from the server, where [task] is [status]. */
    private fun later(
        task: HelperTaskDto,
        status: OccurrenceStatus,
    ): HelperPlanState.Shown {
        val occurrences = plan.occurrences.map { if (it.taskId == task.id) it.copy(status = status) else it }
        return with(shown(plan.copy(occurrences = occurrences))) { copy(fetchedAt = fetchedAt + 1.minutes) }
    }

    // ---- Just ticked -------------------------------------------------------------------

    @Test
    fun `AC-44 AC-49 the tick says whether the task is marked as done`() =
        onPlan {
            assertTick(tick(tidy), tidy.title, isChecked = false)
            assertTick(tick(laundry), laundry.title, isChecked = true)
            choose(tick(tidy))
            assertTick(tick(tidy), tidy.title, isChecked = true)
        }

    @Test
    fun `AC-34 AC-49 pressing the tick again within 5 seconds takes it back and nothing is sent`() =
        onPlan { page ->
            choose(tick(tidy))
            pass(seconds = 4)
            choose(tick(tidy))
            onNodeWithTag(tick(tidy)).assertIsOff()
            assertFalse(isShown(HelperTags.MARK_NOTE))
            pass(seconds = 6)
            assertEquals(emptyList(), page.sent)
        }

    @Test
    fun `AC-34 AC-49 the tick stays checked while the mark is sent and until the plan has it`() =
        onPlan { page ->
            val answer = CompletableDeferred<HelperSendResult>()
            page.answer = { answer.await() }
            choose(tick(tidy))
            pass(seconds = 6)
            assertEquals(listOf(listOf(done(tidy))), page.sent)
            onNodeWithTag(tick(tidy)).assertIsOn()

            answer.complete(HelperSendResult.Done)
            waitForIdle()
            onNodeWithTag(tick(tidy)).assertIsOn()
            page.state = later(tidy, OccurrenceStatus.DONE)
            waitForIdle()
            onNodeWithTag(tick(tidy)).assertIsOn()

            // The user has taken it back on the phone.
            page.state = with(later(tidy, OccurrenceStatus.PLANNED)) { copy(fetchedAt = fetchedAt + 1.minutes) }
            waitForIdle()
            onNodeWithTag(tick(tidy)).assertIsOff()
        }

    @Test
    fun `AC-29 AC-49 a mark that is not done leaves the tick unchecked and the page says why`() =
        mapOf(refused to Res.string.helper_send_refused, HelperSendResult.NoAnswer to Res.string.helper_send_no_answer)
            .forEach { (result, why) ->
                onPlan { page ->
                    page.answer = { result }
                    choose(tick(tidy))
                    pass(seconds = 6)
                    onNodeWithTag(tick(tidy)).assertIsOff()
                    assertTrue(words(why) in pageSays())
                }
            }

    @Test
    fun `AC-34 AC-49 the first of two ticks stays checked and can still be taken back`() =
        onPlan { page ->
            choose(tick(tidy))
            choose(tick(medicine))
            listOf(tidy, medicine).forEach { onNodeWithTag(tick(it)).assertIsOn() }

            choose(tick(tidy))
            onNodeWithTag(tick(tidy)).assertIsOff()
            pass(seconds = 6)
            val sent = page.sent.flatten()
            assertEquals(setOf(done(tidy), done(medicine), notDone(tidy)), sent.toSet())
            assertEquals(3, sent.size)
            assertTrue(sent.indexOf(done(tidy)) < sent.indexOf(notDone(tidy)), "$sent")
            onNodeWithTag(tick(medicine)).assertIsOn()
        }

    @Test
    fun `AC-48 AC-49 Done in the opened task checks the tick on its card and Skip does not`() {
        onPlan {
            choose(HelperTags.task(tidy.id, TODAY))
            choose(HelperTags.TASK_DONE)
            onNodeWithTag(tick(tidy)).assertIsOn()
        }
        onPlan {
            choose(HelperTags.task(tidy.id, TODAY))
            choose(HelperTags.TASK_SKIP)
            choose(HelperTags.SKIP_CONFIRM)
            assertTrue(isShown(HelperTags.MARK_NOTE))
            onNodeWithTag(tick(tidy)).assertIsOff()
        }
    }

    // ---- A done task -------------------------------------------------------------------

    @Test
    fun `AC-49 pressing the tick of a done task sends UnmarkDone at once`() =
        onPlan { page ->
            choose(tick(laundry))
            assertEquals(listOf(listOf(notDone(laundry))), page.sent)
            assertFalse(isShown(HelperTags.MARK_NOTE), "there is nothing to undo")
            assertFalse(isShown(HelperTags.DETAILS))
            onNodeWithTag(tick(laundry)).assertIsOff()

            page.state = later(laundry, OccurrenceStatus.PLANNED)
            waitForIdle()
            onNodeWithTag(tick(laundry)).assertIsOff()
            assertTrue(isShown(HelperTags.rowMove(laundry.id, TODAY)))
        }

    @Test
    fun `AC-29 AC-49 when the mark cannot be taken back the tick is checked again and the page says why`() =
        onPlan { page ->
            page.answer = { refused }
            choose(tick(laundry))
            onNodeWithTag(tick(laundry)).assertIsOn()
            assertTrue(words(Res.string.helper_send_refused) in pageSays())
            choose(HelperTags.SEND_PROBLEM_OK)
            assertFalse(words(Res.string.helper_send_refused) in pageSays())
        }

    @Test
    fun `AC-22 AC-49 a done task has no tick for a helper who may not mark tasks`() =
        runComposeUiTest {
            val permissions = PermissionPreset.CO_PLANNER.permissions.sorted()
            val state = shown(plan.copy(permissions = permissions))
            val connection = state.connection.copy(permissions = permissions)
            HelperPage(this, state = state.copy(connection = connection)).open(HelperArea.PLAN)
            assertTrue(isShown(HelperTags.task(laundry.id, TODAY)))
            assertFalse(isShown(tick(laundry)))
        }

    // ---- User's view -------------------------------------------------------------------

    @Test
    fun `AC-25 AC-49 the user's view has no tick on a done task`() =
        runComposeUiTest {
            HelperPage(this).open(HelperArea.USER_VIEW)
            choose(HelperTags.view(AppViewDto.TODAY))
            choose(TodayTags.GROUP_DONE)
            val id = formOccurrenceId(laundry.id, TODAY)
            assertTrue(has(TodayTags.row(id)))
            assertFalse(has(TodayTags.tick(id)))
        }
}
