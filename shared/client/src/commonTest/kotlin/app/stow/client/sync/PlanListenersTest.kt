package app.stow.client.sync

import app.stow.api.Action
import app.stow.api.AppViewDto
import app.stow.api.RejectReason
import app.stow.api.ViewSettingsDto
import app.stow.client.store.FeedKind
import app.stow.client.store.LocalStore
import app.stow.client.store.StoreFixtures.FIRST_PULL
import app.stow.client.store.StoreFixtures.MONDAY
import app.stow.client.store.StoreFixtures.feed
import app.stow.client.store.StoreFixtures.mondaySnapshot
import app.stow.client.store.StoreFixtures.task
import app.stow.client.store.openStore
import app.stow.client.store.storeTest
import app.stow.domain.OccurrenceStatus
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.test.TestScope
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * T-9 plan listeners (plan 003 "sync/PlanListeners.kt"; spec 003 AC-20):
 * after every pull that changed something, and after every local change, the
 * client tells every registered listener, with the new plan. A pull that
 * changed nothing tells nobody. Phase 5 hangs the reminder scheduler on this.
 *
 * Required API (named here, the plan gives only "PlanListener registry"):
 * - `fun interface PlanListener { fun planChanged(plan: ShownPlan) }`.
 * - `class PlanListeners { fun add(listener: PlanListener); fun remove(listener: PlanListener) }`.
 * - `SyncEngine(..., listeners: PlanListeners = PlanListeners())`; the
 *   listeners are told before `pull()`, `syncNow()`, `enqueue()` or
 *   `cancel()` returns, with the same plan the engine's plan flow then holds.
 *   "Changed something" means the shown plan is not the one before.
 *
 * Scenario: Monday 14 December 2026, 10:00 in Copenhagen; the phone has
 * Monday's plan from 08:00 (laundry and the dentist, cursor 10).
 */
class PlanListenersTest {
    private suspend fun TestScope.phone(store: LocalStore): Phone {
        store.applyFeed(mondaySnapshot, FeedKind.SNAPSHOT, FIRST_PULL)
        return Phone(store, FakeActionsServer(testScheduler), testScheduler)
    }

    /** A phone whose engine has a [RecordingListener] registered. */
    private suspend fun TestScope.listenedPhone(store: LocalStore): Pair<Phone, RecordingListener> {
        val phone = phone(store)
        val listener = RecordingListener()
        phone.listeners.add(listener)
        return phone to listener
    }

    private val gym = task("task-gym", title = "Træning")
    private val renameLaundry = Action.EditTask("", task("task-laundry", title = "Tøjvask"))

    @Test
    fun `AC-20 a pull that changed something tells the listener once with the new plan`() =
        storeTest { harness ->
            val (phone, listener) = listenedPhone(harness.openStore())
            phone.server.thenPull(answerFeed(feed(cursor = 11, tasks = listOf(gym))))

            phone.engine.pull()

            assertEquals(1, listener.plans.size)
            val told = listener.plans.single()
            assertEquals(setOf("task-laundry", "task-dentist", "task-gym"), told.tasks.map { it.id }.toSet())
            assertEquals(phone.engine.plan.value, told, "the listener gets the plan the views show")
        }

    @Test
    fun `AC-20 a pull that changed nothing tells no listener`() =
        storeTest { harness ->
            val (phone, listener) = listenedPhone(harness.openStore())
            phone.server.thenPull(answerFeed(feed(cursor = 11)))

            phone.engine.pull()

            assertEquals(emptyList(), listener.plans)
        }

    @Test
    fun `AC-20 a full plan that is the same as the stored one tells no listener`() =
        storeTest { harness ->
            val (phone, listener) = listenedPhone(harness.openStore())
            phone.server.thenPull(invalidCursor, answerFeed(mondaySnapshot.copy(cursor = 40)))

            phone.engine.pull()

            assertEquals(emptyList(), listener.plans)
        }

    @Test
    fun `AC-20 a full replace after invalid_cursor tells the listener with the new plan`() =
        storeTest { harness ->
            val (phone, listener) = listenedPhone(harness.openStore())
            phone.server.thenPull(invalidCursor, answerFeed(feed(cursor = 40, tasks = listOf(gym))))

            phone.engine.pull()

            assertEquals(listOf(listOf("task-gym")), listener.plans.map { plan -> plan.tasks.map { it.id } })
        }

    @Test
    fun `AC-20 a failed pull tells no listener`() =
        storeTest { harness ->
            val (phone, listener) = listenedPhone(harness.openStore())
            phone.server.thenPull(pullStatus(HttpStatusCode.InternalServerError))

            phone.engine.pull()

            assertEquals(emptyList(), listener.plans)
        }

    @Test
    fun `AC-20 a local change tells the listener with the changed plan`() =
        storeTest { harness ->
            val (phone, listener) = listenedPhone(harness.openStore())

            phone.engine.enqueue(renameLaundry)

            assertEquals(1, listener.plans.size)
            assertEquals(
                "Tøjvask",
                listener.plans
                    .single()
                    .tasks
                    .single { it.id == "task-laundry" }
                    .title,
            )
        }

    @Test
    fun `AC-20 Undo of a local change tells the listener with the plan without it`() =
        storeTest { harness ->
            val (phone, listener) = listenedPhone(harness.openStore())
            val made = phone.engine.enqueue(Action.MarkDone("", "task-laundry", MONDAY))

            phone.engine.cancel(made.clientActionId)

            assertEquals(2, listener.plans.size)
            assertEquals(phone.engine.plan.value, listener.plans.last())
            val laundry =
                listener.plans
                    .last()
                    .occurrences
                    .single { it.id == "occ-laundry-mon" }
            assertEquals(OccurrenceStatus.PLANNED, laundry.status)
        }

    @Test
    fun `AC-20 a rejected change that leaves the plan tells the listener`() =
        storeTest { harness ->
            val (phone, listener) = listenedPhone(harness.openStore())
            val made = phone.engine.enqueue(renameLaundry)
            phone.server.otherwise = rejecting(mapOf(made.clientActionId to RejectReason.NOT_APPLICABLE))

            phone.engine.syncNow()

            assertEquals(
                "Vasketøj",
                listener.plans
                    .last()
                    .tasks
                    .single { it.id == "task-laundry" }
                    .title,
            )
            assertEquals(phone.engine.plan.value, listener.plans.last())
        }

    // T-36 (AC-49): view settings are part of the shown plan, so changing them reaches the views.

    @Test
    fun `AC-49 a pull that changed only the view settings tells the listener with them`() =
        storeTest { harness ->
            val (phone, listener) = listenedPhone(harness.openStore())
            val weekFirst = ViewSettingsDto(startView = AppViewDto.WEEK)
            phone.server.thenPull(answerFeed(feed(cursor = 11, viewSettings = weekFirst)))

            phone.engine.pull()

            assertEquals(listOf(weekFirst), listener.plans.map { it.viewSettings })
        }

    @Test
    fun `AC-49 an unsent view settings change tells the listener with the changed view settings`() =
        storeTest { harness ->
            val (phone, listener) = listenedPhone(harness.openStore())
            val noCalendar = ViewSettingsDto(calendarOn = false)

            phone.engine.enqueue(Action.UpdateViewSettings("", noCalendar))

            assertEquals(listOf(noCalendar), listener.plans.map { it.viewSettings })
            assertEquals(
                noCalendar,
                phone.engine.plan.value
                    ?.viewSettings,
            )
        }

    @Test
    fun `AC-20 every registered listener is told`() =
        storeTest { harness ->
            val phone = phone(harness.openStore())
            val first = RecordingListener()
            val second = RecordingListener()
            phone.listeners.add(first)
            phone.listeners.add(second)

            phone.engine.enqueue(renameLaundry)

            assertEquals(1, first.plans.size)
            assertEquals(first.plans, second.plans)
        }

    @Test
    fun `AC-20 a removed listener is not told any more`() =
        storeTest { harness ->
            val (phone, listener) = listenedPhone(harness.openStore())
            phone.listeners.remove(listener)

            phone.engine.enqueue(renameLaundry)

            assertEquals(emptyList(), listener.plans)
        }
}
