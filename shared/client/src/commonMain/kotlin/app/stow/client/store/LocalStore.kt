package app.stow.client.store

import app.stow.api.Action
import app.stow.api.ChangeFeed
import app.stow.api.CheckInDto
import app.stow.api.MoveDto
import app.stow.api.OccurrenceDto
import app.stow.api.PlanSettingsDto
import app.stow.api.RejectReason
import app.stow.api.ReminderSettingsDto
import app.stow.api.SignalDto
import app.stow.api.TaskDto
import app.stow.api.ViewSettingsDto
import kotlinx.datetime.LocalDate
import kotlin.time.Instant

/** Whether a change feed is the full plan (no cursor, or after `invalid_cursor`) or the changes since the cursor. */
enum class FeedKind { SNAPSHOT, CHANGES }

/**
 * The phone's copy of the user's plan as the server last sent it (AC-12).
 * [viewSettings] (spec 003 AC-49) are null until a feed has carried them; the
 * views use the defaults then (T-11). [reminderSettings] (spec 004 AC-3)
 * follow the same rule. [checkIns] are the answered and dismissed check-ins,
 * one per kind, task and day (spec 004 AC-20); [signals] the planner's
 * signals the feed sent (spec 004 AC-18). Each task carries its subtask list
 * in order and each occurrence its done marks (spec 006 AC-4, AC-5); a mark
 * goes with its subtask, so a stored list that drops one drops its marks.
 */
data class ServerCopy(
    val tasks: List<TaskDto>,
    val occurrences: List<OccurrenceDto>,
    val moves: List<MoveDto>,
    val settings: PlanSettingsDto?,
    val viewSettings: ViewSettingsDto? = null,
    val reminderSettings: ReminderSettingsDto? = null,
    val checkIns: List<CheckInDto> = emptyList(),
    val signals: List<SignalDto> = emptyList(),
)

/** The feed cursor (null: the next pull asks for the full plan), the last pull time and the signed-in account. */
data class SyncState(
    val cursor: Long?,
    val lastPullAt: Instant?,
    val accountEmail: String?,
)

/**
 * An action stored before it is sent (AC-13): sent in [seq] order, not before
 * [notBefore]. [madeAt] is when the user made it; the sync line measures how
 * long it has waited from then (AC-17).
 */
data class PendingAction(
    val seq: Long,
    val action: Action,
    val notBefore: Instant,
    val attempts: Int,
    val madeAt: Instant,
)

/**
 * A rejected action the user has not dismissed yet (AC-16), with the kind of
 * action and a copy of the task title. [taskId] and [taskTitle] are null for
 * an action without a task (spec question OQ-14, issue #91, suggested default).
 */
data class Notice(
    val id: Long,
    val reason: RejectReason,
    val actionKind: ActionKind,
    val taskId: String?,
    val taskTitle: String?,
)

/** "Later today" on one occurrence, kept only on this phone (AC-24). */
data class LocalSnooze(
    val taskId: String,
    val repeatDate: LocalDate,
    val until: Instant,
)

/**
 * The latest push of the rest of today, kept for its Undo until midnight,
 * also across a restart (AC-29): its queued [clientActionId], its [date] and
 * the highest move id in the plan it was confirmed on. No task text.
 */
data class KeptPush(
    val clientActionId: String,
    val date: LocalDate,
    val lastMoveIdBefore: Long,
)

/**
 * The app's SQLite store (plan 003 "store/LocalStore.kt"): the server copy and
 * feed cursor (AC-12), the queue of unsent actions, reject notices, local
 * snoozes, the kept push (AC-29) and the account email. The session token is never stored here.
 */
@Suppress("TooManyFunctions") // one function per thing the store keeps, by design
interface LocalStore {
    suspend fun serverCopy(): ServerCopy

    suspend fun syncState(): SyncState

    /**
     * Stores [feed] in one transaction (AC-15). A [FeedKind.SNAPSHOT] replaces
     * the whole server copy (no view or reminder settings when the feed has
     * none); [FeedKind.CHANGES] upserts rows (a check-in replaces the one
     * stored for its kind, task and day; a signal is kept once), keeps the
     * stored plan, view and reminder settings when the feed has none, and
     * applies the tombstones (a `SETTINGS` tombstone deletes the plan
     * settings only; check-ins and signals get none). Both advance
     * the cursor and set the last pull time to [pulledAt]. In the same
     * transaction the applied actions ([appliedActions]) are deleted: the
     * caller makes sure no action is marked applied while a pull is on its
     * way, so every one of them was applied before this pull started and the
     * feed covers it. Unsent actions, notices, snoozes and account are never
     * touched, nor is the kept push. On failure nothing changes and the error is rethrown.
     */
    suspend fun applyFeed(
        feed: ChangeFeed,
        kind: FeedKind,
        pulledAt: Instant,
    )

    suspend fun setAccountEmail(email: String)

    /** Stores [action] at the end of the queue; [madeAt] is when the user made it (by default [notBefore]). */
    suspend fun addPending(
        action: Action,
        notBefore: Instant,
        madeAt: Instant = notBefore,
    )

    /** The unsent actions in the order they were stored; applied ones are not among them. */
    suspend fun pendingActions(): List<PendingAction>

    /** Deletes the unsent action [clientActionId]; an applied one is left alone. */
    suspend fun deletePending(clientActionId: String)

    /**
     * The server applied the unsent action [clientActionId]: it leaves the
     * queue but is kept, still shown on top of the server copy, until the
     * next stored pull ([applyFeed]) brings the change back (AC-16, AC-12).
     */
    suspend fun markApplied(clientActionId: String)

    /** The actions the server applied that no stored pull has covered yet, in the order they were stored. */
    suspend fun appliedActions(): List<PendingAction>

    /** Counts a failed try and sets when the action may be sent again. */
    suspend fun recordAttempt(
        clientActionId: String,
        nextTry: Instant,
    )

    /**
     * Records that the server rejected the pending action [clientActionId]
     * (AC-16): in one transaction it takes the action off the queue and stores
     * one notice for it, so a crash can never leave one without the other.
     * When no pending action has that id it changes nothing and adds no
     * notice. On failure nothing changes and the error is rethrown.
     */
    suspend fun rejectPending(
        clientActionId: String,
        reason: RejectReason,
        actionKind: ActionKind,
        taskId: String?,
        taskTitle: String?,
    )

    /** Stores a notice and returns its id; [taskId] is null for an action without a task. */
    suspend fun addNotice(
        reason: RejectReason,
        actionKind: ActionKind,
        taskId: String?,
        taskTitle: String?,
    ): Long

    suspend fun notices(): List<Notice>

    suspend fun dismissNotice(id: Long)

    /** Snoozes one occurrence until [until]; a second snooze of it replaces the first. */
    suspend fun snooze(
        taskId: String,
        repeatDate: LocalDate,
        until: Instant,
    )

    suspend fun snoozes(): List<LocalSnooze>

    suspend fun clearSnooze(
        taskId: String,
        repeatDate: LocalDate,
    )

    /** The kept push (AC-29), or null when there is none. */
    suspend fun keptPush(): KeptPush?

    /** Keeps [push], replacing the one kept: only the latest push can be undone. */
    suspend fun keepPush(push: KeptPush)

    /** Forgets the kept push. */
    suspend fun forgetPush()

    /** Deletes everything on sign-out (AC-9), the kept push too; the next pull is a full plan. */
    suspend fun wipe()
}
