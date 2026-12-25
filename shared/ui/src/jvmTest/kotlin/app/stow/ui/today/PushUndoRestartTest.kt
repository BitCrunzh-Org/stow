package app.stow.ui.today

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import app.cash.sqldelight.db.SqlDriver
import app.stow.api.Action
import app.stow.api.PushPreviewResponse
import app.stow.client.net.ApiResult
import app.stow.client.store.DriverFactory
import app.stow.client.store.LocalStore
import app.stow.client.store.SqlDelightStore
import app.stow.client.sync.ShownPlan
import app.stow.client.views.PushFlow
import app.stow.client.views.PushFlowPort
import app.stow.client.views.PushUndo
import app.stow.client.views.StoredPushUndo
import app.stow.client.views.Today
import app.stow.domain.Now
import app.stow.ui.next.FakeQueue
import app.stow.ui.next.NextFixtures.TODAY
import app.stow.ui.next.NextFixtures.at
import app.stow.ui.next.NextFixtures.copyOf
import app.stow.ui.next.NextFixtures.fixedTask
import app.stow.ui.next.NextFixtures.openTask
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalTime
import kotlinx.datetime.plus
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * T-21b the push's Undo on Today survives an app restart (spec 003 AC-29; #26 answer 6: for the rest of the same
 * day; answer 7: after midnight it is gone). Each test confirms a push on one [PushScreenFlow] and then makes a
 * new `PushFlow` and [PushScreenFlow] over a new store on the same database file, as opening the app again does;
 * the queue ([FakeQueue]) is kept, as the real queue is in the store. Today is Tuesday 15 December 2026, 15:00 in
 * Copenhagen: laundry and dishes open for the day, the Anchored medicine at 20:00.
 *
 * Required API (names chosen here; see `PushUndoRestartTest` in `shared/client`):
 * - `PushFlow(port, keeper = StoredPushUndo(store))`; the app's `rememberPushScreenFlow` passes the app's store.
 * - `suspend fun PushScreenFlow.refresh()` (now suspending, called when Today shows and every minute): the Undo
 *   button shows when the kept push is today's and goes otherwise.
 * - A push whose confirmed preview moved nothing keeps no Undo, also not across a restart (T-21 carry-over).
 */
@OptIn(ExperimentalTestApi::class)
class PushUndoRestartTest {
    private var now: Now = at(15, 0)
    private val laundry = openTask("laundry", "Vasketøj")
    private val dishes = openTask("dishes", "Opvask")
    private val medicine = fixedTask("medicine", "Medicin", LocalTime(20, 0), anchored = true)
    private val tomorrow = TODAY.plus(1, DateTimeUnit.DAY)

    private val directory = Files.createTempDirectory("stow-push-undo").toFile()
    private val url = "jdbc:sqlite:" + directory.resolve("stow.db").absolutePath
    private val drivers = mutableListOf<SqlDriver>()
    private var queue = FakeQueue(copyOf(laundry, dishes, medicine)) { now }

    /** The fake I/O, offline: the push has not reached the server, so Undo takes it out of the queue. */
    private inner class Port : PushFlowPort {
        override suspend fun sendQueue(): Boolean = false

        override suspend fun fetchPreview(): ApiResult<PushPreviewResponse> = ApiResult.NetworkError

        override suspend fun enqueue(action: Action): Action = queue.enqueue(action)

        override suspend fun takeBack(clientActionId: String): Boolean = queue.takeBack(clientActionId)

        override suspend fun syncNow(): ShownPlan? = null
    }

    /** One start of the app: a new store on the same database file and a new push flow over it. */
    private fun appStart(): Pair<LocalStore, PushScreenFlow> {
        val driver = DriverFactory(url).createDriver().also { drivers += it }
        val store = SqlDelightStore(driver)
        return store to PushScreenFlow(PushFlow(Port(), keeper = StoredPushUndo(store)), queue.plan) { now }
    }

    /** Pushes on a first start and closes it. */
    private suspend fun pushedThenRestarted(): PushScreenFlow {
        val (_, first) = appStart()
        first.open()
        first.confirm()
        drivers.last().close()
        return appStart().second
    }

    @AfterTest
    fun cleanUp() {
        drivers.forEach { runCatching { it.close() } }
        directory.deleteRecursively()
    }

    @Test
    fun `AC-29 after a restart the same day Today offers the push Undo again`() =
        runBlocking<Unit> {
            val flow = pushedThenRestarted()

            flow.refresh()

            assertTrue(flow.state.value.undoOffered)
        }

    @Test
    fun `AC-29 after a restart the push Undo brings the push back`() =
        runBlocking<Unit> {
            val flow = pushedThenRestarted()
            flow.refresh()

            flow.undo()

            assertEquals(PushUndo.TakenOut, flow.state.value.message)
            assertEquals(emptyList(), queue.unsentActions)
            assertFalse(flow.state.value.undoOffered)
        }

    @Test
    fun `AC-29 after a restart past midnight Today offers no push Undo`() =
        runBlocking<Unit> {
            val flow = pushedThenRestarted()
            now = Now(tomorrow, LocalTime(9, 0))

            flow.refresh()

            assertFalse(flow.state.value.undoOffered)
        }

    @Test
    fun `AC-29 a push that moved nothing offers no Undo also after a restart`() =
        runBlocking<Unit> {
            queue = FakeQueue(copyOf(medicine)) { now }
            val flow = pushedThenRestarted()

            flow.refresh()

            assertFalse(flow.state.value.undoOffered)
        }

    @Test
    fun `AC-29 a push that moved nothing gets no Undo when Today refreshes`() =
        runBlocking<Unit> {
            queue = FakeQueue(copyOf(medicine)) { now }
            val (_, flow) = appStart()
            flow.open()
            flow.confirm()

            flow.refresh()

            assertFalse(flow.state.value.undoOffered)
        }

    @Test
    fun `AC-29 Today shows the push Undo button after the flow is made again`() =
        runComposeUiTest {
            val flow = runBlocking { pushedThenRestarted().also { it.refresh() } }
            val recorder = RecordingTodayActions()
            setContent { TodayScreen(TodayState(today()), flow.state.value, recorder) }

            onNodeWithTag(TodayTags.PUSH_UNDO).performClick()

            assertEquals(listOf("undo push"), recorder.taps)
        }

    private fun today() =
        Today(
            withTime = emptyList(),
            anyTime = emptyList(),
            done = emptyList(),
            earlierNotMarked = emptyList(),
            calendarOn = false,
            calendar = null,
            load = null,
            showPush = true,
            day = TODAY,
        )
}
