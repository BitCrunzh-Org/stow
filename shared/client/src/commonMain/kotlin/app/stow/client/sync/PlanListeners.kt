package app.stow.client.sync

import app.stow.client.store.LocalStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.TimeZone
import kotlin.time.Clock

/** Told about every new shown plan (AC-20); phase 5 hangs the reminder scheduler on it. */
fun interface PlanListener {
    fun planChanged(plan: ShownPlan)
}

/**
 * The plan listener registry (plan 003 "sync/PlanListeners.kt", AC-20).
 * Listeners may be added and removed from any thread; each change is told to
 * the listeners registered at that moment, in the order they were added.
 */
class PlanListeners {
    private val registered = MutableStateFlow<List<PlanListener>>(emptyList())

    fun add(listener: PlanListener) {
        registered.update { it + listener }
    }

    fun remove(listener: PlanListener) {
        registered.update { it - listener }
    }

    internal fun tell(plan: ShownPlan) {
        registered.value.forEach { it.planChanged(plan) }
    }
}

/**
 * The shown plan behind [SyncEngine.plan] (AC-16, AC-20): the server copy
 * with the unsent actions, and those applied but not yet pulled, on top ([LocalApply.shownPlan]) for the clock's
 * now in the plan's time zone (the phone's zone before the first settings
 * arrive). [refresh] reads the store again and tells the listeners only when
 * the result differs from the plan shown before. Order of rows does not
 * count as a difference: the store gives no fixed row order.
 */
internal class ShownPlanState(
    private val store: LocalStore,
    private val clock: Clock,
    private val listeners: PlanListeners,
) {
    private val shown = MutableStateFlow<ShownPlan?>(null)
    private val lock = Mutex()

    val plan: StateFlow<ShownPlan?> = shown.asStateFlow()

    /** Reads the plan from the store if it has not been read yet; tells nobody. */
    suspend fun load() {
        lock.withLock {
            if (shown.value == null) shown.value = read()
        }
    }

    /** Reads the plan from the store again and tells the listeners if it changed. */
    suspend fun refresh() {
        lock.withLock {
            val before = shown.value
            val after = read()
            if (before == null) {
                shown.value = after
            } else if (!before.sameAs(after)) {
                shown.value = after
                listeners.tell(after)
            }
        }
    }

    private suspend fun read(): ShownPlan {
        val copy = store.serverCopy()
        // Applied-not-pulled and unsent, merged by seq: the order the user made them in (AC-16).
        val unsent = (store.appliedActions() + store.pendingActions()).sortedBy { it.seq }.map { it.action }
        val now = planNow(clock.now(), copy.settings, TimeZone.currentSystemDefault())
        return LocalApply.shownPlan(copy, unsent, now)
    }
}

private fun ShownPlan.sameAs(other: ShownPlan): Boolean =
    settings == other.settings &&
        viewSettings == other.viewSettings &&
        reminderSettings == other.reminderSettings &&
        tasks.toSet() == other.tasks.toSet() &&
        occurrences.toSet() == other.occurrences.toSet() &&
        moves.toSet() == other.moves.toSet() &&
        checkIns.toSet() == other.checkIns.toSet() &&
        signals.toSet() == other.signals.toSet()
