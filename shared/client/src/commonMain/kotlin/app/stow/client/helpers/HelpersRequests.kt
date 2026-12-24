package app.stow.client.helpers

import app.stow.api.ResultResponse
import app.stow.api.helper.OpenInvitationDto
import app.stow.client.auth.SessionManager
import app.stow.client.net.ApiResult
import app.stow.client.net.StowApi
import app.stow.domain.helper.Permission
import app.stow.domain.helper.with
import kotlinx.datetime.LocalDate

/** What the user can do on the Helpers page. */
internal sealed interface HelpersAction {
    data class Invite(
        val permissions: Set<Permission>,
    ) : HelpersAction

    data object CancelInvitation : HelpersAction

    data class Switch(
        val permission: Permission,
        val on: Boolean,
    ) : HelpersAction

    /** Null [permissions] decline the request. */
    data class Settle(
        val requestId: Long,
        val permissions: Set<Permission>?,
    ) : HelpersAction

    data class Setup(
        val on: Boolean,
    ) : HelpersAction

    /** Null [until] resumes. */
    data class Pause(
        val until: LocalDate?,
    ) : HelpersAction

    data object Remove : HelpersAction

    data class ConfirmEnded(
        val noteId: Long,
    ) : HelpersAction
}

/** The refusals that mean the page showed something that is no longer so. */
private val OUT_OF_DATE =
    setOf(ResultResponse.USER_HAS_HELPER, ResultResponse.NOT_CONNECTED, ResultResponse.NOT_FOUND)

/** Also when the day to pause until is no longer to come, as after midnight. */
private val DAY_HAS_COME = OUT_OF_DATE + ResultResponse.INVALID_REQUEST

/** Sends one request at a time for [Helpers], each with the token of the session it was asked for in. */
internal class HelpersRequests(
    private val api: StowApi,
    private val sessions: SessionManager,
    private val memory: HelpersMemory,
) {
    suspend fun load(session: Long) {
        inSession(session)?.load()
    }

    /** Whether the server has done [action]. */
    suspend fun send(
        session: Long,
        action: HelpersAction,
    ): Boolean = inSession(session)?.send(action) ?: false

    /** Null when [session] is over: then nothing is sent. */
    private suspend fun inSession(session: Long): SessionRequests? {
        val bound = sessions.bind(api, session) ?: return null
        return SessionRequests(bound, session, memory)
    }
}

/** The requests of one [session]. [memory] shows the answers, if the session is still the same. */
private class SessionRequests(
    private val api: StowApi,
    private val session: Long,
    private val memory: HelpersMemory,
) {
    suspend fun load() {
        finish(api.helpers()) { memory.with(it) }
    }

    suspend fun send(action: HelpersAction): Boolean =
        when (action) {
            is HelpersAction.Invite -> {
                finish(api.inviteHelper(action.permissions)) { made ->
                    memory.withInvitation(made, OpenInvitationDto(action.permissions.sorted(), made.expiresAt))
                }
            }

            HelpersAction.CancelInvitation -> {
                finish(api.cancelInvitation()) { askAgain(otherwise = memory::withoutInvitation) }
            }

            is HelpersAction.Switch -> {
                switch(action)
            }

            is HelpersAction.Settle -> {
                finish(api.settleRequest(action.requestId, action.permissions)) { memory.with(it) }
            }

            is HelpersAction.Setup -> {
                finish(api.setupHelper(action.on)) { memory.with(it) }
            }

            is HelpersAction.Pause -> {
                finish(api.pauseHelper(action.until), DAY_HAS_COME) { memory.with(it) }
            }

            HelpersAction.Remove -> {
                finish(api.removeHelper()) { askAgain(otherwise = memory::withoutHelper) }
            }

            is HelpersAction.ConfirmEnded -> {
                finish(api.confirmEnded(action.noteId)) {
                    askAgain(otherwise = { memory.withoutNote(action.noteId) })
                }
            }
        }

    /** Sends the whole set, built on the latest answer. */
    private suspend fun switch(action: HelpersAction.Switch): Boolean {
        val now = memory.state.value.now
        val helper = now?.helper
        val result =
            if (helper == null) {
                ApiResult.Rejected(ResultResponse.NOT_CONNECTED)
            } else {
                api.changeHelper(helper.permissions.toSet().with(action.permission, action.on))
            }
        return finish(result) { memory.with(it) }
    }

    /** Shows what [result] means: [done] when it is Ok, otherwise the problem. */
    private suspend fun <T> finish(
        result: ApiResult<T>,
        outOfDate: Set<String> = OUT_OF_DATE,
        done: suspend (T) -> HelpersState,
    ): Boolean {
        when (result) {
            is ApiResult.Ok -> {
                memory.show(session, done(result.value))
            }

            is ApiResult.Rejected -> {
                memory.show(session, if (result.code in outOfDate) afterRefusal() else memory.withoutContact())
            }

            // The api has told the session, whose end clears the memory.
            ApiResult.Unauthorized -> {}

            ApiResult.TooLarge, ApiResult.NetworkError, ApiResult.ServerError -> {
                memory.show(session, memory.withoutContact())
            }
        }
        return result is ApiResult.Ok
    }

    /**
     * After a yes that says nothing about how it is now: a cancelled invitation may just have been used. The state is
     * [otherwise] when the server does not answer.
     */
    private suspend fun askAgain(otherwise: () -> HelpersState): HelpersState {
        val fresh = api.helpers()
        return if (fresh is ApiResult.Ok) memory.with(fresh.value) else otherwise()
    }

    private suspend fun afterRefusal(): HelpersState {
        val fresh = api.helpers()
        return if (fresh is ApiResult.Ok) {
            memory.with(fresh.value, HelpersProblem.OUT_OF_DATE)
        } else {
            memory.withoutContact()
        }
    }
}
