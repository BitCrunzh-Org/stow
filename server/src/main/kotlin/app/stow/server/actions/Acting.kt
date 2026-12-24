package app.stow.server.actions

import app.stow.api.Action
import app.stow.api.ActionResult
import app.stow.api.ActorDto
import app.stow.api.RejectReason
import app.stow.server.store.AccountStore
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import kotlin.time.Instant

/** The one whose actions [ActionService] applies (plan 005 "Actions"): the user, or a helper on the user's plan. */
internal interface Acting {
    /** The account whose tasks and plan the actions are on. */
    val userId: Long

    /** The account the results are stored under, so the action ids of a user and a helper never meet. */
    val resultsId: Long

    /** Who is stored as having made a move or a subtask change. */
    val actor: ActorDto

    /** The account id of the helper who acts, or null for the user. */
    val helperId: Long?

    /** Runs one action in its own transaction. */
    fun <T> inTransaction(
        database: Database,
        block: () -> T,
    ): T

    /** Locks the accounts involved, before anything is read; false when one does not exist. */
    fun lockInTransaction(): Boolean

    /** Whether [action] may be applied at [at], asked after [lockInTransaction] in the same transaction. */
    fun checkInTransaction(
        action: Action,
        at: Instant,
    ): Checked

    /**
     * Applies the allowed [action] at [at] with [apply], in the same
     * transaction, and stores what else is to be known about it.
     */
    fun applyInTransaction(
        action: Action,
        at: Instant,
        apply: () -> ActionResult,
    ): ActionResult
}

/** The answer of [Acting.checkInTransaction]. */
internal sealed interface Checked {
    /**
     * [action] is to be applied, which may differ from what was sent, and
     * after it [then], as a part of it, if there is one (spec 005 AC-39).
     */
    data class Allowed(
        val action: Action,
        val then: Action? = null,
    ) : Checked

    data class Refused(
        val reason: RejectReason,
    ) : Checked

    /** It is not to be applied: [store] keeps it for the user to answer, in the same transaction (spec 005 AC-13). */
    class AskFirst(
        val store: () -> Unit,
    ) : Checked
}

/** The user themselves, on their own account. */
internal class ActingUser(
    override val userId: Long,
    private val accounts: AccountStore,
) : Acting {
    override val resultsId = userId
    override val actor = ActorDto.USER
    override val helperId = null

    override fun <T> inTransaction(
        database: Database,
        block: () -> T,
    ): T = transaction(database) { block() }

    override fun lockInTransaction(): Boolean = accounts.lockInTransaction(userId)

    override fun checkInTransaction(
        action: Action,
        at: Instant,
    ): Checked = Checked.Allowed(action)

    override fun applyInTransaction(
        action: Action,
        at: Instant,
        apply: () -> ActionResult,
    ): ActionResult = apply()
}
