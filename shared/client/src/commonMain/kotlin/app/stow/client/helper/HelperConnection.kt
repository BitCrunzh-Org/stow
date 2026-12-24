package app.stow.client.helper

import app.stow.api.AccountDto
import app.stow.api.helper.EndedConnectionDto
import app.stow.api.helper.HelperConnectionResponse
import app.stow.client.net.ApiResult
import app.stow.domain.helper.Permission
import kotlinx.coroutines.CompletableDeferred

/**
 * What the helper can do in Connection (slice 005 AC-28). [HelperPlanHolder.connection] says how it is.
 *
 * Each function returns whether the server has done it, and [plan] then asks again either way. The same thing asked
 * for again while it is being sent, as by a double tap, is sent once and both get its answer.
 */
class HelperConnection(
    private val api: HelperApi,
    private val session: HelperSession,
    private val plan: HelperPlanHolder,
) {
    private val sending = mutableMapOf<Pair<AccountDto, Change>, CompletableDeferred<Boolean>>()

    /**
     * Asks the user for [permissions], always with [Permission.SEE_PLAN], in place of an open request (AC-11).
     * Those the helper has now stay as they are until the user has answered.
     */
    suspend fun ask(permissions: Set<Permission>): Boolean = once(Change.Ask(permissions + Permission.SEE_PLAN))

    /** Ends the connection, also a waiting or paused one, and takes the plan away at once (AC-16). */
    suspend fun leave(): Boolean = once(Change.Leave)

    /**
     * The helper has seen what changed in the permissions of [shown] (AC-11). It names those permissions, so a
     * change the user has made since then is still told.
     */
    suspend fun markSeen(shown: HelperConnectionResponse): Boolean = once(Change.Seen(shown.permissions.toSet()))

    /** The helper has seen that the connection in [note] has ended (AC-16). It never ends one. */
    suspend fun confirmEnded(note: EndedConnectionDto): Boolean = once(Change.EndConfirmed(note.id))

    private suspend fun once(change: Change): Boolean {
        val account = (session.state.value as? HelperState.SignedIn)?.account ?: return false
        return sending[account to change]?.await() ?: sendAs(account, change)
    }

    private suspend fun sendAs(
        account: AccountDto,
        change: Change,
    ): Boolean {
        val answer = CompletableDeferred<Boolean>()
        sending[account to change] = answer
        var done = false
        try {
            done = session.whileSignedInAs(account) { send(change) } ?: false
        } finally {
            sending -= account to change
            answer.complete(done)
        }
        plan.reload()
        return done
    }

    /** Shows what the answer says before the next sign-in or sign-out can start. */
    private suspend fun send(change: Change): Boolean =
        when (change) {
            is Change.Ask -> {
                val result = api.askFor(change.permissions)
                if (result is ApiResult.Ok) plan.take(result.value)
                result is ApiResult.Ok
            }

            Change.Leave -> {
                val left = api.leave() is ApiResult.Ok
                if (left) plan.onLeft()
                left
            }

            is Change.Seen -> {
                api.markSeen(change.permissions) is ApiResult.Ok
            }

            is Change.EndConfirmed -> {
                api.confirmEnded(change.noteId) is ApiResult.Ok
            }
        }

    private sealed interface Change {
        data class Ask(
            val permissions: Set<Permission>,
        ) : Change

        data object Leave : Change

        data class Seen(
            val permissions: Set<Permission>,
        ) : Change

        data class EndConfirmed(
            val noteId: Long,
        ) : Change
    }
}
