package app.stow.ui.next

import app.stow.client.store.LocalStore
import app.stow.client.sync.ShownPlan
import app.stow.client.views.LocalSnooze
import app.stow.domain.Now
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime

/** Where the Next view keeps "Later today" on a task open for the day (AC-24, OQ-3 a). */
interface SnoozeKeeper {
    /** The snoozes of the occurrences in [plan]. */
    suspend fun snoozes(plan: ShownPlan): List<LocalSnooze>

    /** Keeps [snooze] of an occurrence in [plan]; an occurrence not in [plan] is left alone. */
    suspend fun keep(
        snooze: LocalSnooze,
        plan: ShownPlan,
    )

    /** Forgets the snoozes that ended at or before [now], so old ones do not pile up. */
    suspend fun forgetEnded(now: Now)
}

/**
 * Snoozes in the phone's store (table `local_snooze`), so they last across an
 * app restart. Stored by the occurrence's task id and repeat date, which stay
 * the same when the occurrence moves; the end is an instant in the zone that
 * [currentZone] gives, read again on every use so a change of zone shows
 * without a restart.
 */
class StoredSnoozes(
    private val store: LocalStore,
    private val currentZone: () -> TimeZone,
) : SnoozeKeeper {
    /** Snoozes always read in [zone]. */
    constructor(store: LocalStore, zone: TimeZone) : this(store, { zone })

    private val zone: TimeZone get() = currentZone()

    override suspend fun snoozes(plan: ShownPlan): List<LocalSnooze> {
        val byKey = plan.occurrences.associateBy { it.taskId to it.repeatDate }
        return store.snoozes().mapNotNull { stored ->
            byKey[stored.taskId to stored.repeatDate]?.let { occurrence ->
                val until = stored.until.toLocalDateTime(zone)
                LocalSnooze(occurrence.id, until.date, until.time)
            }
        }
    }

    override suspend fun keep(
        snooze: LocalSnooze,
        plan: ShownPlan,
    ) {
        val occurrence = plan.occurrences.firstOrNull { it.id == snooze.occurrenceId } ?: return
        val until = LocalDateTime(snooze.date, snooze.until).toInstant(zone)
        store.snooze(occurrence.taskId, occurrence.repeatDate, until)
    }

    override suspend fun forgetEnded(now: Now) {
        val end = LocalDateTime(now.date, now.time).toInstant(zone)
        store.snoozes().filter { it.until <= end }.forEach { store.clearSnooze(it.taskId, it.repeatDate) }
    }
}
