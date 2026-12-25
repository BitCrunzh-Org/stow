package app.stow.ui.today

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import app.stow.api.Action
import app.stow.client.store.DriverFactory
import app.stow.client.store.SqlDelightStore
import app.stow.client.views.TodayRow
import app.stow.ui.CardChecks.onPhone
import app.stow.ui.TickChecks.has
import app.stow.ui.next.FakeQueue
import app.stow.ui.next.NextFixtures.TODAY
import app.stow.ui.next.NextFixtures.at
import app.stow.ui.next.NextFixtures.occurrenceOf
import app.stow.ui.next.NextFixtures.openTask
import app.stow.ui.next.StoredSnoozes
import app.stow.ui.next.UndoOffer
import app.stow.ui.week.RecordingWeekActions
import app.stow.ui.week.WeekActions
import app.stow.ui.week.WeekFlow
import app.stow.ui.week.WeekScreen
import app.stow.ui.week.WeekTags
import app.stow.ui.week.WeekUiFixtures.copyWith
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Slice 003 T-43 (AC-39a, with AC-39): ticks pressed on the cards of Today and Week over time, with the screen and its
 * flow together as the app has them. The parts are in [TodayTickFlowTest] and [TodayTicksScreenTest] and those of Week.
 */
@OptIn(ExperimentalTestApi::class)
class TodayTickTimeTest {
    private val now = at(15, 0)
    private val dishes = openTask("dishes", "Opvask")
    private val laundry = openTask("laundry", "Vasketøj")
    private val queue =
        FakeQueue(copyWith(listOf(dishes, laundry), listOf(dishes, laundry).map { occurrenceOf(it) })) { now }

    private class OnTodayFlow(
        private val flow: TodayFlow,
        private val scope: CoroutineScope,
        rest: TodayActions = RecordingTodayActions(),
    ) : TodayActions by rest {
        override fun tick(row: TodayRow) = launch { flow.tick(row) }

        override fun untick(row: TodayRow) = launch { flow.untick(row) }

        override fun tickGone(offer: UndoOffer) = launch { flow.tickGone(offer) }

        override fun undo() = launch { flow.undo() }

        override fun undoGone() = flow.undoGone()

        override fun toggleDone() = flow.toggleDone()

        private fun launch(work: suspend () -> Unit) {
            scope.launch { work() }
        }
    }

    private class OnWeekFlow(
        private val flow: WeekFlow,
        private val scope: CoroutineScope,
        rest: WeekActions = RecordingWeekActions(),
    ) : WeekActions by rest {
        override fun done(row: TodayRow) = launch { flow.done(row) }

        override fun untick(row: TodayRow) = launch { flow.untick(row) }

        override fun tickGone(offer: UndoOffer) = launch { flow.tickGone(offer) }

        override fun undo() = launch { flow.undo() }

        override fun undoGone() = flow.undoGone()

        private fun launch(work: suspend () -> Unit) {
            scope.launch { work() }
        }
    }

    private fun onToday(test: ComposeUiTest.() -> Unit) {
        val snoozes = StoredSnoozes(SqlDelightStore(DriverFactory().createDriver()), TimeZone.UTC)
        val flow = TodayFlow(queue.plan, { now }, queue::enqueue, queue::cancel, snoozes)
        onPhone(
            content = {
                LaunchedEffect(flow) { queue.plan.collect { flow.refresh() } }
                val state by flow.state.collectAsState()
                TodayScreen(state, PushScreenState(), OnTodayFlow(flow, rememberCoroutineScope()))
            },
            test = test,
        )
    }

    private fun onWeek(test: ComposeUiTest.() -> Unit) {
        val flow = WeekFlow(queue.plan, { now }, queue::enqueue, queue::cancel)
        onPhone(
            content = {
                LaunchedEffect(flow) { queue.plan.collect { flow.refresh() } }
                val state by flow.state.collectAsState()
                WeekScreen(state, OnWeekFlow(flow, rememberCoroutineScope()))
            },
            test = test,
        )
    }

    private fun ComposeUiTest.press(tag: String) {
        onNodeWithTag(tag).performClick()
        waitForIdle()
    }

    private fun ComposeUiTest.pass(millis: Long) {
        mainClock.advanceTimeBy(millis)
        waitForIdle()
    }

    /** Goes on to [millis] after [start] on the test's clock, however much of it the presses since then have used. */
    private fun ComposeUiTest.passUntil(
        start: Long,
        millis: Long,
    ) = pass(start + millis - mainClock.currentTime)

    @Test
    fun `AC-39 AC-39a two tasks ticked in Today go to Done each after its own 5 seconds and the bar with the last`() =
        onToday {
            press(TodayTags.tick("occ-dishes"))
            pass(2_500)
            press(TodayTags.tick("occ-laundry"))
            pass(1_000)
            listOf("occ-dishes", "occ-laundry").forEach { onNodeWithTag(TodayTags.tick(it)).assertIsOn() }
            assertEquals(false, has(TodayTags.GROUP_DONE))

            pass(2_000)
            assertEquals(false, has(TodayTags.row("occ-dishes")), "it is in Done, which is folded")
            onNodeWithTag(TodayTags.tick("occ-laundry")).assertIsOn()
            assertEquals(true, has(TodayTags.UNDO))

            pass(3_000)
            assertEquals(false, has(TodayTags.row("occ-laundry")))
            assertEquals(false, has(TodayTags.UNDO))
            press(TodayTags.GROUP_DONE)
            listOf("occ-dishes", "occ-laundry").forEach { onNodeWithTag(TodayTags.tick(it)).assertIsOn() }
        }

    @Test
    fun `AC-39a the first of two ticks in Today can be taken back while the bar is for the second`() =
        onToday {
            press(TodayTags.tick("occ-dishes"))
            press(TodayTags.tick("occ-laundry"))
            press(TodayTags.tick("occ-dishes"))
            onNodeWithTag(TodayTags.tick("occ-dishes")).assertIsOff()

            press(TodayTags.UNDO)
            onNodeWithTag(TodayTags.tick("occ-laundry")).assertIsOff()
            assertEquals(emptyList(), queue.unsentActions)
            pass(6_000)
            assertEquals(false, has(TodayTags.GROUP_DONE))
        }

    @Test
    fun `AC-39a a tick taken back in Done is a mark that is sent and the task is open again`() =
        onToday {
            press(TodayTags.tick("occ-dishes"))
            pass(5_500)
            press(TodayTags.GROUP_DONE)
            press(TodayTags.tick("occ-dishes"))

            onNodeWithTag(TodayTags.tick("occ-dishes")).assertIsOff()
            assertEquals(false, has(TodayTags.GROUP_DONE))
            assertEquals(Action.UnmarkDone("action-2", dishes.id, TODAY), queue.unsentActions.last())
        }

    @Test
    fun `AC-39a a task ticked in Week leaves after 5 seconds and one taken back stays`() =
        onWeek {
            val ticked = mainClock.currentTime
            press(WeekTags.tick("occ-dishes"))
            press(WeekTags.tick("occ-laundry"))
            press(WeekTags.tick("occ-laundry"))
            passUntil(ticked, 4_500)
            onNodeWithTag(WeekTags.tick("occ-dishes")).assertIsOn()
            onNodeWithTag(WeekTags.tick("occ-laundry")).assertIsOff()

            passUntil(ticked, 5_500)
            assertEquals(false, has(WeekTags.task("occ-dishes")))
            assertEquals(true, has(WeekTags.task("occ-laundry")))
            assertEquals(listOf<Action>(Action.MarkDone("action-1", dishes.id, TODAY)), queue.unsentActions)
        }
}
