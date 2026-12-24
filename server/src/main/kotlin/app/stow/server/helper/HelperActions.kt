package app.stow.server.helper

import app.stow.api.Action
import app.stow.api.ActionResult
import app.stow.api.ActorDto
import app.stow.api.EntityKind
import app.stow.api.RejectReason
import app.stow.api.TaskDto
import app.stow.domain.helper.HelperAccess
import app.stow.domain.helper.Permission
import app.stow.server.actions.Acting
import app.stow.server.actions.ActionService
import app.stow.server.actions.Checked
import app.stow.server.actions.fitsBusyTime
import app.stow.server.db.HelperConnectionsTable
import app.stow.server.store.ChangeLogRows
import app.stow.server.store.OccurrenceRows
import app.stow.server.store.PlanSettingsRows
import app.stow.server.store.TaskStore
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.Database
import kotlin.time.Instant

/** Applies a helper's actions to the plan of the user they are connected to (spec 005 AC-29 to AC-32). */
class HelperActions(
    private val service: ActionService,
    private val tasks: TaskStore,
) {
    /** One result per action, in order; null when one of the two accounts no longer exists. */
    fun apply(
        connection: HelperConnection,
        actions: List<Action>,
    ): List<ActionResult>? = service.apply(ActingHelper(connection, tasks), actions)
}

/**
 * The helper of [connection]. Before each action the connection is read and
 * locked again, so a permission taken away, a pause or an ending counts from
 * the next action on, and none of them can come between the check and the change.
 *
 * Locks are taken in the order every change to a connection uses: both
 * accounts (by id), then the connection. The helper's account must be among
 * them, as storing a result or a task with the helper's id locks its row too.
 */
internal class ActingHelper(
    private val connection: HelperConnection,
    private val tasks: TaskStore,
) : Acting {
    override val userId = connection.userId
    override val resultsId = connection.helperId
    override val actor = ActorDto.HELPER
    override val helperId = connection.helperId

    override fun <T> inTransaction(
        database: Database,
        block: () -> T,
    ): T = changing(database, block)

    override fun lockInTransaction(): Boolean = lockAccounts(userId, helperId)

    /**
     * Permission comes first, so without it every task gives the same answer.
     * With it, a private task gives the same as one that does not exist.
     */
    override fun checkInTransaction(
        action: Action,
        at: Instant,
    ): Checked {
        val current = lock(HelperConnectionsTable.id eq connection.id)
        val access = current?.access
        val checked =
            if (action is Action.UpdatePlanSettings) checkSettings(action, access, at) else check(action, access, at)
        // Only what may be added now is worth asking the user about (AC-13).
        val asksFirst = action is Action.AddTask && checked is Checked.Allowed && current?.askFirst == true
        return if (asksFirst) {
            Checked.AskFirst { HelperProposalRows.insert(connection.id, action.task, at) }
        } else {
            checked
        }
    }

    /** Plan settings are judged, and stored, as [sentByHelper] reads them (AC-33). */
    private fun checkSettings(
        action: Action.UpdatePlanSettings,
        access: HelperAccess?,
        at: Instant,
    ): Checked {
        val stored = PlanSettingsRows.get(userId)
        val mayChangeBusy = access != null && Permission.CHANGE_CAPACITY in access.effective(at)
        val settings =
            action.settings.sentByHelper(stored, mayChangeBusy) ?: return Checked.Refused(RejectReason.NOT_ALLOWED)
        val checked = check(action.copy(settings = settings), access, at)
        // The time zone comes only from the user's phone, so a helper's settings cannot be the first ones.
        // With the private blocks put back, busy time may also have become too long to store.
        val storable = stored != null && fitsBusyTime(settings.busy)
        return if (checked is Checked.Allowed && !storable) Checked.Refused(RejectReason.NOT_APPLICABLE) else checked
    }

    private fun check(
        action: Action,
        access: HelperAccess?,
        at: Instant,
    ): Checked {
        val request = helperRequestOf(action, userId, helperId, tasks)
        return when {
            access == null || !request.isAllowed(access, at) -> Checked.Refused(RejectReason.NOT_ALLOWED)
            request.tasks.any { it == null } -> Checked.Refused(RejectReason.TASK_NOT_FOUND)
            action is Action.AddTask && isTaken(action.task.id) -> Checked.Refused(RejectReason.NOT_APPLICABLE)
            action is Action.EditTask -> Checked.Allowed(withUnseenOf(request.tasks.single(), action))
            action is Action.AnswerCheckIn -> checkAnswer(action, checkNotNull(request.tasks.single()), at)
            else -> Checked.Allowed(action)
        }
    }

    /** Only what the helper is asked now can be answered, and the answer is carried out with it (AC-39). */
    private fun checkAnswer(
        answer: Action.AnswerCheckIn,
        task: TaskDto,
        at: Instant,
    ): Checked {
        val today = TimeOfAnswer(at, storedZone(userId)).today
        val times = OccurrenceRows.all(userId).filter { it.taskId == task.id }
        val question = SlidingQuestions.of(userId, today).openFor(times)?.takeIf { it.takes(answer, task) }
        return if (question == null) {
            Checked.Refused(RejectReason.NOT_APPLICABLE)
        } else {
            Checked.Allowed(answer, then = question.carryOut(answer, task))
        }
    }

    /** Lists what the action did for the user, together with it or not at all (AC-40). */
    override fun applyInTransaction(
        action: Action,
        at: Instant,
        apply: () -> ActionResult,
    ): ActionResult {
        val outcome = HelperActivityWatch(userId, helperId, tasks).before(action)
        val result = apply()
        if (result is ActionResult.Applied) insertActivity(userId, helperId, outcome(), at)
        return result
    }

    private fun isTaken(id: String): Boolean = wasUsed(userId, id) || HelperProposalRows.has(connection.id, id)

    /** [edit] with what the helper cannot see as [stored]: the subtasks, until T-29. */
    private fun withUnseenOf(
        stored: TaskDto?,
        edit: Action.EditTask,
    ): Action.EditTask = edit.copy(task = edit.task.copy(subtasks = stored?.subtasks.orEmpty()))
}

/** Whether [userId] has or had a task [taskId]: shared, private and deleted ones give the helper one answer. */
internal fun wasUsed(
    userId: Long,
    taskId: String,
): Boolean = ChangeLogRows.has(userId, EntityKind.TASK, taskId)
