package app.stow.client.sync

import app.stow.api.Action
import app.stow.api.DayLimitDto
import app.stow.api.PlanSettingsDto
import app.stow.client.store.FeedKind
import app.stow.client.store.LocalStore
import app.stow.client.store.StoreFixtures
import app.stow.client.store.openStore
import app.stow.client.store.storeTest
import app.stow.client.zoneTest
import app.stow.domain.Now
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * T-10 time zone (plan 003 `sync/TimeZoneWatch.kt`; AC-19). On start and on
 * coming to the foreground the app shell calls `check()`. When the phone's
 * time zone differs from the plan settings' zone, the watch enqueues one
 * `UpdatePlanSettings` that keeps every setting and carries the phone's IANA
 * zone. The plan settings are those the user sees: the stored copy with the
 * unsent actions on top. Views work out "now" in the plan settings' zone.
 *
 * Required API:
 * - `class TimeZoneWatch(store: LocalStore, enqueue: suspend (Action) -> Action,
 *   phoneZone: () -> TimeZone = { TimeZone.currentSystemDefault() })`
 *   with `suspend fun check()`
 * - `fun planNow(at: Instant, settings: PlanSettingsDto?, phoneZone: TimeZone): Now` —
 *   the local date and time at [at] in the settings' zone; the phone's zone
 *   while there are no plan settings
 *
 * Store tests run on the JVM target only (see `storeTest`); tests with named
 * zones skip where there is no zone database (see `zoneTest`).
 */
class TimeZoneWatchTest {
    // Made on first use: Wasm has no named zones (see `zoneTest`).
    private val copenhagen: TimeZone by lazy { TimeZone.of(COPENHAGEN) }
    private val newYork: TimeZone by lazy { TimeZone.of(NEW_YORK) }

    /** Monday 14 December 2026, 10:00 in Copenhagen, 04:00 in New York. */
    private val start: Instant = Instant.parse("2026-12-14T09:00:00Z")
    private val clock =
        object : Clock {
            override fun now(): Instant = start
        }

    private fun watch(
        store: LocalStore,
        phoneZone: TimeZone,
    ): TimeZoneWatch = TimeZoneWatch(store, ActionQueue(store, clock)::enqueue, phoneZone = { phoneZone })

    /** The plan settings of the stored copy, in Copenhagen. */
    private suspend fun LocalStore.pullCopenhagenPlan() {
        applyFeed(StoreFixtures.mondaySnapshot, FeedKind.SNAPSHOT, start)
    }

    private suspend fun LocalStore.queued(): List<Action> = pendingActions().map { it.action }

    // ---- sending the phone's zone ------------------------------------------------

    @Test
    fun `AC-19 sends the phone zone when it differs from the plan settings zone`() =
        storeTest { harness ->
            val store = harness.openStore()
            store.pullCopenhagenPlan()

            watch(store, newYork).check()

            val sent = assertIs<Action.UpdatePlanSettings>(store.queued().single())
            assertEquals("America/New_York", sent.settings.timeZone)
        }

    @Test
    fun `AC-19 keeps every other plan setting when it sends the phone zone`() =
        storeTest { harness ->
            val store = harness.openStore()
            store.pullCopenhagenPlan()

            watch(store, newYork).check()

            val sent = assertIs<Action.UpdatePlanSettings>(store.queued().single())
            assertEquals(StoreFixtures.settings().copy(timeZone = "America/New_York"), sent.settings)
        }

    @Test
    fun `AC-19 sends nothing when the phone is in the plan settings zone`() =
        storeTest { harness ->
            val store = harness.openStore()
            store.pullCopenhagenPlan()

            watch(store, copenhagen).check()

            assertTrue(store.queued().isEmpty())
        }

    @Test
    fun `AC-19 sends a zone with another name even when its clock reads the same`() =
        storeTest { harness ->
            val store = harness.openStore()
            store.pullCopenhagenPlan()

            watch(store, TimeZone.of("Europe/Oslo")).check()

            val sent = assertIs<Action.UpdatePlanSettings>(store.queued().single())
            assertEquals("Europe/Oslo", sent.settings.timeZone)
        }

    @Test
    fun `AC-19 sends the zone once when checked again on coming to the foreground`() =
        storeTest { harness ->
            val store = harness.openStore()
            store.pullCopenhagenPlan()
            val watch = watch(store, newYork)

            watch.check()
            watch.check()

            assertEquals(1, store.queued().size)
        }

    @Test
    fun `AC-19 sends the zone again after the phone moves back`() =
        storeTest { harness ->
            val store = harness.openStore()
            store.pullCopenhagenPlan()
            var phoneZone = newYork
            val watch = TimeZoneWatch(store, ActionQueue(store, clock)::enqueue, phoneZone = { phoneZone })

            watch.check()
            phoneZone = copenhagen
            watch.check()

            val zones = store.queued().map { assertIs<Action.UpdatePlanSettings>(it).settings.timeZone }
            assertEquals(listOf("America/New_York", "Europe/Copenhagen"), zones)
        }

    @Test
    fun `AC-19 keeps an unsent settings change when it sends the phone zone`() =
        storeTest { harness ->
            val store = harness.openStore()
            store.pullCopenhagenPlan()
            val lowerLimits = lowerMondayLimit(StoreFixtures.settings())
            store.addPending(Action.UpdatePlanSettings("user-change", lowerLimits), notBefore = start)

            watch(store, newYork).check()

            val sent = assertIs<Action.UpdatePlanSettings>(store.queued().last())
            assertEquals(lowerLimits.copy(timeZone = "America/New_York"), sent.settings)
        }

    @Test
    fun `AC-19 sends nothing while an unsent change already carries the phone zone`() =
        storeTest { harness ->
            val store = harness.openStore()
            store.pullCopenhagenPlan()
            val moved = StoreFixtures.settings(timeZone = "America/New_York")
            store.addPending(Action.UpdatePlanSettings("already-moved", moved), notBefore = start)

            watch(store, newYork).check()

            assertEquals(listOf("already-moved"), store.queued().map { it.clientActionId })
        }

    @Test
    fun `AC-11 the time zone watch sends nothing before the first plan settings`() =
        storeTest { harness ->
            val store = harness.openStore()
            store.applyFeed(StoreFixtures.feed(cursor = 1, settings = null), FeedKind.SNAPSHOT, start)

            watch(store, newYork).check()

            assertTrue(store.queued().isEmpty())
        }

    // ---- now in the plan's zone --------------------------------------------------

    @Test
    fun `AC-19 works out now in the plan settings zone and not the phone zone`() =
        zoneTest(COPENHAGEN, NEW_YORK) {
            val now = planNow(start, StoreFixtures.settings(timeZone = "Europe/Copenhagen"), phoneZone = newYork)

            assertEquals(Now(LocalDate(2026, 12, 14), LocalTime(10, 0)), now)
        }

    @Test
    fun `AC-19 works out the date in the plan settings zone across midnight`() =
        zoneTest(COPENHAGEN, NEW_YORK) {
            val lateEvening = Instant.parse("2026-12-14T23:30:00Z")

            val now = planNow(lateEvening, StoreFixtures.settings(timeZone = "Europe/Copenhagen"), phoneZone = newYork)

            assertEquals(Now(LocalDate(2026, 12, 15), LocalTime(0, 30)), now)
        }

    @Test
    fun `AC-19 works out now in the phone zone while there are no plan settings`() =
        zoneTest(NEW_YORK) {
            val now = planNow(start, settings = null, phoneZone = newYork)

            assertEquals(Now(LocalDate(2026, 12, 14), LocalTime(4, 0)), now)
        }

    private fun lowerMondayLimit(settings: PlanSettingsDto): PlanSettingsDto =
        settings.copy(dayLimits = settings.dayLimits + (DayOfWeek.MONDAY to DayLimitDto(energy = 4, tasks = 3)))

    private companion object {
        const val COPENHAGEN = "Europe/Copenhagen"
        const val NEW_YORK = "America/New_York"
    }
}
