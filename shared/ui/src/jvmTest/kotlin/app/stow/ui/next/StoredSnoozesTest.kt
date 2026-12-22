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
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant
import app.stow.client.store.LocalSnooze as StoredSnooze

/**
 * T-20 (AC-24, OQ-3 a): "Later today" on a task open for the day is kept on
 * this phone in the store's `local_snooze` table, so it lasts across an app
 * restart. API: see [NextFlowTest].
 *
 * Carry-over from the PR 112 review: old `local_snooze` rows are pruned. API expected here:
 * `SnoozeKeeper.forgetEnded(now: Now)` deletes the stored snoozes that ended at or before [now] (in the keeper's
 * zone), so rows from earlier days do not pile up; `NextFlow.refresh()` calls it with its "now".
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

    @Test
    fun `AC-24 snoozes that have ended are deleted from the phone's store`() =
        runBlocking<Unit> {
            // Yesterday until 15:30, today until 15:00 (ended) and today until 16:00 (still running).
            val yesterday = TODAY.minus(1, DateTimeUnit.DAY)
            store.snooze("task-yesterday", yesterday, Instant.parse("2026-12-14T14:30:00Z"))
            store.snooze("task-ended", TODAY, Instant.parse("2026-12-15T14:00:00Z"))
            store.snooze(dishes.id, TODAY, Instant.parse("2026-12-15T15:00:00Z"))

            snoozes.forgetEnded(at(15, 30))

            assertEquals(listOf(StoredSnooze(dishes.id, TODAY, Instant.parse("2026-12-15T15:00:00Z"))), store.snoozes())
        }
}
