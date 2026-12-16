package app.stow.ui.next

import app.stow.client.store.LocalStore
import app.stow.client.sync.ShownPlan
import app.stow.client.views.LocalSnooze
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
}

/**
 * Snoozes in the phone's store (table `local_snooze`), so they last across an
 * app restart. Stored by the occurrence's task id and repeat date, which stay
 * the same when the occurrence moves; the end is an instant in [zone].
 */
class StoredSnoozes(
    private val store: LocalStore,
    private val zone: TimeZone,
) : SnoozeKeeper {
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
}
