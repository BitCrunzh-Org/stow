package app.stow.client.views

import app.stow.api.Action
import app.stow.api.MoveDto
import app.stow.api.MoveReasonDto
import app.stow.api.OccurrenceDto
import app.stow.api.PushPreviewResponse
import app.stow.client.net.ApiResult
import app.stow.client.store.KeptPush
import app.stow.client.store.LocalStore
import app.stow.client.sync.ShownPlan
import app.stow.client.sync.pushPreview
import app.stow.domain.Now
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** How long the push screen waits for the server, from the tap, before it shows the local preview (AC-28). */
val PUSH_PREVIEW_TIMEOUT: Duration = 3.seconds

/** A task that stays today when the rest is pushed: its shown [title] and its [time], null when open for the day. */
data class StayingTask(
    val title: String,
    val time: LocalTime?,
)

/**
 * The parts of the push screen's text (AC-28), such as "4 tasks move to later
 * days. Medicine at 20:00 and the dentist stay."; the words live in Compose
 * resources. [staying] keeps the preview's order.
 */
data class PushPreviewText(
    val movingCount: Int,
    val staying: List<StayingTask>,
)

/** Where the push screen's preview came from. */
enum class PreviewSource { SERVER, LOCAL }

/** What the push screen shows: the [text] and its [source]. */
data class PushScreen(
    val text: PushPreviewText,
    val source: PreviewSource,
)

/** The push screen's text from either preview (AC-28): pure, no I/O, time passed in. */
object PushPreviews {
    /**
     * The server's `GET /api/push-preview`: one moving task per move; staying
     * tasks in the server's order, named from the shown plan's tasks. A staying
     * occurrence with neither a one-time title nor a known task is left out.
     */
    fun fromServer(
        response: PushPreviewResponse,
        plan: ShownPlan,
    ): PushPreviewText = PushPreviewText(response.moves.size, plan.stayingTasks(response.staying))

    /**
     * `Planner.previewPushRestOfDay` on the shown plan at [now], in the shown
     * plan's order: Anchored tasks stay, every other Planned task on today
     * moves. Without usable plan settings nothing is listed.
     */
    fun local(
        plan: ShownPlan,
        now: Now,
    ): PushPreviewText {
        val (moving, staying) = plan.pushPreview(now) ?: return PushPreviewText(0, emptyList())
        return PushPreviewText(moving.size, plan.stayingTasks(staying))
    }

    private fun ShownPlan.stayingTasks(staying: List<OccurrenceDto>): List<StayingTask> {
        val titles = tasks.associate { it.id to it.title }
        return staying.mapNotNull { occurrence ->
            (occurrence.overrides?.title ?: titles[occurrence.taskId])?.let { StayingTask(it, occurrence.time) }
        }
    }
}

/** The push flow's I/O (AC-28, AC-29); the app uses [SyncPushPort]. */
interface PushFlowPort {
    /** Sends the queue now; false when it could not (offline, 401). */
    suspend fun sendQueue(): Boolean

    /** `GET /api/push-preview`. */
    suspend fun fetchPreview(): ApiResult<PushPreviewResponse>

    /** Queues a local change and returns it as stored, with its client action id. */
    suspend fun enqueue(action: Action): Action

    /** Takes the action out of the queue if it has not been sent yet; false once it has. */
    suspend fun takeBack(clientActionId: String): Boolean

    /** Sends and pulls, and returns the shown plan after the pull. */
    suspend fun syncNow(): ShownPlan?
}

/** How an Undo of the push ended (AC-29). */
sealed interface PushUndo {
    /** The push had not been sent and left the queue. */
    data object TakenOut : PushUndo

    /** The push was sent; [action] is the queued undo of its moves. */
    data class Sent(
        val action: Action.UndoMoves,
    ) : PushUndo

    /** It is no longer the push's day. */
    data object TooLate : PushUndo

    /** No push was made today, or it was already undone. */
    data object NothingToUndo : PushUndo

    /**
     * The push was sent but its moves could not be found yet: offline, the
     * sync failed, or the synced plan does not have them. The push is kept,
     * so Undo stays and can be tried again.
     */
    data object TryAgain : PushUndo
}

/** Where the push's Undo is kept (AC-29): only the latest push, until it is used or its day has passed. */
interface PushUndoKeeper {
    suspend fun kept(): KeptPush?

    /** Keeps [push], replacing an older one. */
    suspend fun keep(push: KeptPush)

    suspend fun forget()
}

/** Keeps the push's Undo in memory only: it is gone when the app closes. */
class MemoryPushUndo : PushUndoKeeper {
    private var push: KeptPush? = null

    override suspend fun kept(): KeptPush? = push

    override suspend fun keep(push: KeptPush) {
        this.push = push
    }

    override suspend fun forget() {
        push = null
    }
}

/** Keeps the push's Undo in the phone's [store], so it survives an app restart the same day (AC-29, T-21b). */
class StoredPushUndo(
    private val store: LocalStore,
) : PushUndoKeeper {
    override suspend fun kept(): KeptPush? = store.keptPush()

    override suspend fun keep(push: KeptPush) = store.keepPush(push)

    override suspend fun forget() = store.forgetPush()
}

/**
 * "Push the rest of today" (AC-28) and its same-day Undo (AC-29).
 *
 * [preview] sends the queue and then asks the server; [timeout] covers both
 * from the tap. Offline, on any answer but Ok, or after [timeout] it shows
 * the local preview. Showing the screen queues nothing. [confirm] queues
 * `PushRestOfToday` for today and keeps it in [keeper] (by default in
 * memory; the app keeps it in its store, so it survives a restart until
 * midnight); [undo] on the same day
 * takes it out of the queue if it is still there, or else queues
 * `UndoMoves` for that push's moves, and only then is the push forgotten.
 * When a sent push's moves cannot be found (offline, the sync fails, or the
 * synced plan has none of them yet), [undo] returns [PushUndo.TryAgain] and
 * keeps the push, so Undo stays.
 *
 * The push's moves are those with reason Push from the push's day whose id
 * is above every move id in the plan given to [confirm]: the server numbers
 * moves in order, and phone and server clocks may differ. The planner never
 * moves an Anchored task, so neither the preview nor Undo touch one.
 *
 * Meant for one screen at a time on the main thread; it keeps no lock.
 */
class PushFlow(
    private val port: PushFlowPort,
    private val timeout: Duration = PUSH_PREVIEW_TIMEOUT,
    private val keeper: PushUndoKeeper = MemoryPushUndo(),
) {
    /** The push screen for [plan] at [now]. */
    suspend fun preview(
        plan: ShownPlan,
        now: Now,
    ): PushScreen {
        val answer = withTimeoutOrNull(timeout) { if (port.sendQueue()) port.fetchPreview() else null }
        return if (answer is ApiResult.Ok) {
            PushScreen(PushPreviews.fromServer(answer.value, plan), PreviewSource.SERVER)
        } else {
            PushScreen(PushPreviews.local(plan, now), PreviewSource.LOCAL)
        }
    }

    /**
     * Confirm: queues `PushRestOfToday` for [now]'s day and keeps it for Undo,
     * replacing an older push; with [undoable] false (the push moves nothing)
     * no push is kept for Undo.
     */
    suspend fun confirm(
        plan: ShownPlan,
        now: Now,
        undoable: Boolean = true,
    ): Action {
        val queued = port.enqueue(Action.PushRestOfToday(clientActionId = "", date = now.date))
        if (undoable) {
            keeper.keep(KeptPush(queued.clientActionId, now.date, plan.moves.maxOfOrNull { it.id } ?: Long.MIN_VALUE))
        } else {
            keeper.forget()
        }
        return queued
    }

    /** Whether Undo shows: a push is kept and [today] is its day. A push of an earlier day is forgotten. */
    suspend fun canUndo(today: LocalDate): Boolean {
        val push = keeper.kept() ?: return false
        if (push.date < today) keeper.forget()
        return push.date == today
    }

    /**
     * Undo of the kept push, looking for its moves in [plan] (see the
     * class notes). The push is forgotten when it is taken out of the queue,
     * its `UndoMoves` is queued, or it is too late.
     */
    suspend fun undo(
        plan: ShownPlan,
        today: LocalDate,
    ): PushUndo {
        val push = keeper.kept()
        return when {
            push == null -> PushUndo.NothingToUndo
            push.date != today -> forget(PushUndo.TooLate)
            port.takeBack(push.clientActionId) -> forget(PushUndo.TakenOut)
            else -> undoSent(push, plan)
        }
    }

    /** Forgets the push and returns [result]. */
    private suspend fun forget(result: PushUndo): PushUndo {
        keeper.forget()
        return result
    }

    /**
     * Queues `UndoMoves` for the moves of the sent [push], syncing once when
     * [plan] has none yet; [PushUndo.TryAgain] when they still cannot be found.
     */
    private suspend fun undoSent(
        push: KeptPush,
        plan: ShownPlan,
    ): PushUndo {
        val moveIds = push.movesIn(plan).ifEmpty { syncedPlan()?.let { push.movesIn(it) }.orEmpty() }
        if (moveIds.isEmpty()) return PushUndo.TryAgain
        val queued = port.enqueue(Action.UndoMoves(clientActionId = "", moveIds = moveIds))
        return forget(PushUndo.Sent(queued as Action.UndoMoves))
    }

    /** The plan after [PushFlowPort.syncNow], or null when it fails; cancellation is passed on. */
    @Suppress("TooGenericExceptionCaught", "SwallowedException") // any sync failure means the moves are not known yet
    private suspend fun syncedPlan(): ShownPlan? =
        try {
            port.syncNow()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
}

/** The moves of this push in [plan]: reason Push, from its day, above [KeptPush.lastMoveIdBefore]. */
private fun KeptPush.movesIn(plan: ShownPlan): List<Long> = plan.moves.filter { isOfThisPush(it) }.map { it.id }

private fun KeptPush.isOfThisPush(move: MoveDto): Boolean =
    move.reason == MoveReasonDto.Push && move.fromDate == date && move.id > lastMoveIdBefore
