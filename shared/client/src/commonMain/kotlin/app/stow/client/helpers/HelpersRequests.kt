package app.stow.client.helpers

import app.stow.api.ResultResponse
import app.stow.api.helper.OpenInvitationDto
import app.stow.client.net.ApiResult
import app.stow.client.net.StowApi
import app.stow.domain.helper.Permission
import app.stow.domain.helper.with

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
}

/** The refusals that mean the page showed something that is no longer so. */
private val OUT_OF_DATE =
    setOf(ResultResponse.USER_HAS_HELPER, ResultResponse.NOT_CONNECTED, ResultResponse.NOT_FOUND)

/** Sends one request at a time for [Helpers] and has [memory] show the answer, if the session is still the same. */
internal class HelpersRequests(
    private val api: StowApi,
    private val memory: HelpersMemory,
) {
    suspend fun load(session: Long) {
        finish(session, api.helpers()) { memory.with(it) }
    }

    /** Whether the server has done [action]. */
    suspend fun send(
        session: Long,
        action: HelpersAction,
    ): Boolean =
        when (action) {
            is HelpersAction.Invite -> {
                finish(session, api.inviteHelper(action.permissions)) { made ->
                    memory.withInvitation(made, OpenInvitationDto(action.permissions.sorted(), made.expiresAt))
                }
            }

            HelpersAction.CancelInvitation -> {
                finish(session, api.cancelInvitation()) { afterCancelling() }
            }

            is HelpersAction.Switch -> {
                switch(session, action)
            }

            is HelpersAction.Settle -> {
                finish(session, api.settleRequest(action.requestId, action.permissions)) { memory.with(it) }
            }
        }

    /** Sends the whole set, built on the latest answer. */
    private suspend fun switch(
        session: Long,
        action: HelpersAction.Switch,
    ): Boolean {
        val now = memory.state.value.now
        val helper = now?.helper
        val result =
            if (helper == null) {
                ApiResult.Rejected(ResultResponse.NOT_CONNECTED)
            } else {
                api.changeHelper(helper.permissions.toSet().with(action.permission, action.on))
            }
        return finish(session, result) { memory.with(it) }
    }

    /** Shows what [result] means: [done] when it is Ok, otherwise the problem. */
    private suspend fun <T> finish(
        session: Long,
        result: ApiResult<T>,
        done: suspend (T) -> HelpersState,
    ): Boolean {
        when (result) {
            is ApiResult.Ok -> {
                memory.show(session, done(result.value))
            }

            is ApiResult.Rejected -> {
                memory.show(session, if (result.code in OUT_OF_DATE) afterRefusal() else memory.withoutContact())
            }

            // The api has told the session, whose end clears the memory.
            ApiResult.Unauthorized -> {}

            ApiResult.TooLarge, ApiResult.NetworkError, ApiResult.ServerError -> {
                memory.show(session, memory.withoutContact())
            }
        }
        return result is ApiResult.Ok
    }

    /** Asks again, as the server also says yes when the helper has just used the invitation. */
    private suspend fun afterCancelling(): HelpersState {
        val fresh = api.helpers()
        return if (fresh is ApiResult.Ok) memory.with(fresh.value) else memory.withoutInvitation()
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
