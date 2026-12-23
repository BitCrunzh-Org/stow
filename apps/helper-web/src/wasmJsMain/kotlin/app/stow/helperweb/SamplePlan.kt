package app.stow.helperweb

import app.stow.api.Action
import app.stow.client.sync.LocalApply
import app.stow.client.sync.ShownPlan
import app.stow.client.views.LocalSnooze
import app.stow.domain.Now
import app.stow.ui.next.SnoozeKeeper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** [SampleData] with the actions made in the browser applied on top; nothing is sent or stored. */
internal class SamplePlan {
    private val actions = mutableListOf<Action>()
    private val plan = MutableStateFlow<ShownPlan?>(applied())
    private var ids = 0

    val shown: StateFlow<ShownPlan?> = plan.asStateFlow()

    fun newTaskId(): String = "new-${++ids}"

    fun enqueue(action: Action): Action {
        val queued = action.undoableAs("action-${++ids}")
        actions += queued
        plan.value = applied()
        return queued
    }

    fun cancel(clientActionId: String): Boolean {
        val found = actions.removeAll { it.clientActionId == clientActionId }
        plan.value = applied()
        return found
    }

    private fun applied() = LocalApply.shownPlan(SampleData.copy, actions, SampleData.now)
}

/** The actions the Undo bar can take back get an [id] to find them by; the others need none here. */
private fun Action.undoableAs(id: String): Action =
    when (this) {
        is Action.MarkDone -> copy(clientActionId = id)
        is Action.MarkSkipped -> copy(clientActionId = id)
        else -> this
    }

/** The spike keeps no snoozes. */
internal object NoSnoozes : SnoozeKeeper {
    override suspend fun snoozes(plan: ShownPlan): List<LocalSnooze> = emptyList()

    override suspend fun keep(
        snooze: LocalSnooze,
        plan: ShownPlan,
    ) = Unit

    override suspend fun forgetEnded(now: Now) = Unit
}
