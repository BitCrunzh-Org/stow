package app.stow.ui.next

import app.stow.client.store.DriverFactory
import app.stow.client.store.SqlDelightStore
import app.stow.client.sync.LocalApply
import app.stow.client.views.LocalSnooze
import app.stow.ui.next.NextFixtures.TODAY
import app.stow.ui.next.NextFixtures.at
import app.stow.ui.next.NextFixtures.copyOf
import app.stow.ui.next.NextFixtures.openTask
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant
import app.stow.client.store.LocalSnooze as StoredSnooze

/**
 * T-20 (AC-24, OQ-3 a): "Later today" on a task open for the day is kept on
 * this phone in the store's `local_snooze` table, so it lasts across an app
 * restart. API: see [NextFlowTest].
 */
class StoredSnoozesTest {
    private val zone = TimeZone.of("Europe/Copenhagen")
    private val store = SqlDelightStore(DriverFactory().createDriver())
    private val snoozes = StoredSnoozes(store, zone)
    private val dishes = openTask("dishes", "Opvask")
    private val plan = LocalApply.shownPlan(copyOf(dishes), emptyList(), at(15, 0))

    @Test
    fun `AC-24 a snooze is stored by task and repeat date with its end as an instant in the phone's zone`() =
        runBlocking {
            snoozes.keep(LocalSnooze("occ-dishes", TODAY, LocalTime(15, 30)), plan)

            // 15:30 in Copenhagen in December is 14:30 UTC.
            assertEquals(listOf(StoredSnooze(dishes.id, TODAY, Instant.parse("2026-12-15T14:30:00Z"))), store.snoozes())
        }

    @Test
    fun `AC-24 stored snoozes are read back for the occurrences in the plan only`() =
        runBlocking {
            store.snooze(dishes.id, TODAY, Instant.parse("2026-12-15T14:30:00Z"))
            store.snooze("task-gone", TODAY, Instant.parse("2026-12-15T14:30:00Z"))

            assertEquals(listOf(LocalSnooze("occ-dishes", TODAY, LocalTime(15, 30))), snoozes.snoozes(plan))
        }
}
