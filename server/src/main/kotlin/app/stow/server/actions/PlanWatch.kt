package app.stow.server.actions

import app.stow.domain.CheckIn
import app.stow.domain.helper.AlertEvent
import kotlin.time.Instant

/**
 * Told about every change to a user's plan or settings, so that the helper's
 * alerts follow it (spec 005 AC-35, AC-36).
 */
interface PlanWatch {
    /**
     * Something of [accountId] has changed at [at], or is about to in what the
     * helper may do. [events] is what the planner did and [answers] the new
     * answers to check-ins, each told once.
     *
     * Called inside the transaction of the change, after the account row is
     * locked: if this fails, the change is rolled back too.
     */
    fun changed(
        accountId: Long,
        at: Instant,
        events: List<AlertEvent> = emptyList(),
        answers: List<CheckIn> = emptyList(),
    )

    /** For those that only read, or that need no alerts. */
    object None : PlanWatch {
        override fun changed(
            accountId: Long,
            at: Instant,
            events: List<AlertEvent>,
            answers: List<CheckIn>,
        ) = Unit
    }
}
