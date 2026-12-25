package app.stow.ui.week

import app.stow.client.views.ExpiredEntry
import app.stow.client.views.ExpiredFilter
import app.stow.client.views.Lists
import app.stow.client.views.NextTask
import app.stow.client.views.TodayRow
import app.stow.ui.next.UndoOffer
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.withLock

/** The round tick on a task's card (AC-29a). */
interface DoneControls {
    /** Done on [row], also an Anchored one, with the Undo bar (AC-39). */
    suspend fun done(row: TodayRow)
}

internal class DoneControlsOf(
    private val core: WeekCore,
) : DoneControls {
    override suspend fun done(row: TodayRow) =
        core.lock.withLock {
            val queued = core.enqueue(NextTask.done(row))
            core.shown.update { it.copy(undo = UndoOffer(queued.clientActionId)) }
            core.recompute()
        }
}

/** The expired list's controls (AC-33): open, filter and re-plan by hand; there is no "Let it go". */
interface ExpiredControls {
    fun openExpired()

    fun closeExpired()

    /** Shows the entries [filter] lets through; it stays when the week is worked out again. */
    suspend fun filterExpired(filter: ExpiredFilter)

    /** Re-plans [entry] by hand (`ReplanExpired`); it then waits to be placed. */
    suspend fun replan(entry: ExpiredEntry)
}

internal class ExpiredControlsOf(
    private val core: WeekCore,
) : ExpiredControls {
    override fun openExpired() {
        core.shown.update { it.copy(expiredOpen = true) }
    }

    override fun closeExpired() {
        core.shown.update { it.copy(expiredOpen = false) }
    }

    override suspend fun filterExpired(filter: ExpiredFilter) =
        core.lock.withLock {
            core.shown.update { it.copy(expiredFilter = filter) }
            core.recompute()
        }

    override suspend fun replan(entry: ExpiredEntry) =
        core.lock.withLock {
            core.enqueue(Lists.replan(entry))
            core.recompute()
        }
}

/** The moved mark's controls (AC-34): where a task came from and why, with Undo. */
interface MarkControls {
    /** Opens the mark of occurrence [occurrenceId]; nothing when it has none. */
    fun openMark(occurrenceId: String)

    /** Closes the mark; nothing is sent. */
    fun closeMark()

    /** Undoes the open mark's move (`UndoMoves`) and closes the mark. */
    suspend fun undoMove()
}

internal class MarkControlsOf(
    private val core: WeekCore,
) : MarkControls {
    override fun openMark(occurrenceId: String) {
        core.shown.update { state -> state.marks[occurrenceId]?.let { state.copy(openMark = it) } ?: state }
    }

    override fun closeMark() {
        core.shown.update { it.copy(openMark = null) }
    }

    override suspend fun undoMove() =
        core.lock.withLock {
            val mark = core.shown.value.openMark ?: return@withLock
            core.enqueue(mark.undo)
            core.shown.update { it.copy(openMark = null) }
            core.recompute()
        }
}
