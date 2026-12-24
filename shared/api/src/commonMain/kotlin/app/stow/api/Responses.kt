package app.stow.api

import kotlinx.serialization.Serializable

/** The answer to `POST /api/actions` (AC-14): one result per action, in the order sent. */
@Serializable
data class ActionsResponse(
    val results: List<ActionResult>,
)

/** The answer to a sign-in with a link (AC-6): the raw session token and the account. */
@Serializable
data class SessionResponse(
    val token: String,
    val account: AccountDto,
)

/**
 * The answer to a sign-in with a link on the web: the account only. The
 * session token is in the HttpOnly cookie and never reaches the page's code.
 */
@Serializable
data class WebSessionResponse(
    val account: AccountDto,
)

/**
 * The answer to `GET /api/push-preview` (AC-28): the moves and changed
 * occurrences a push would store, and the Anchored occurrences that stay.
 */
@Serializable
data class PushPreviewResponse(
    val moves: List<MoveDto>,
    val occurrences: List<OccurrenceDto>,
    val staying: List<OccurrenceDto>,
)

/** The answer to `GET /api/tasks/{id}/moves` (AC-38): every move of the task, oldest first. */
@Serializable
data class MovesResponse(
    val moves: List<MoveDto>,
)

/**
 * An error answer with one fixed value per case and nothing about the
 * account or its tasks, such as `invalid_nickname`. [result] is kept as text
 * so a value from a newer server still parses.
 */
@Serializable
data class ResultResponse(
    val result: String,
) {
    companion object {
        const val INVALID_CURSOR = "invalid_cursor"
        const val NICKNAME_REQUIRED = "nickname_required"
        const val INVALID_NICKNAME = "invalid_nickname"
        const val INVALID_TOKEN = "invalid_token"
        const val INVALID_REQUEST = "invalid_request"
        const val INVALID_ACTIONS = "invalid_actions"
        const val TOO_LARGE = "too_large"
        const val NOT_FOUND = "not_found"
        const val UNAUTHORIZED = "unauthorized"
        const val WRONG_ORIGIN = "wrong_origin"
        const val INTERNAL_ERROR = "internal_error"

        /** The helper helps nobody now: never connected, still waiting for the user, or ended (spec 005 AC-16). */
        const val NOT_CONNECTED = "not_connected"

        /** The user has not given the helper the permission this needs (spec 005 AC-10). */
        const val NOT_ALLOWED = "not_allowed"

        /** The invitation can be used, but not with this code (spec 005 AC-7). */
        const val WRONG_CODE = "wrong_code"

        /** Expired, used, cancelled, ended by wrong codes or unknown: always the same (spec 005 AC-7). */
        const val INVALID_INVITATION = "invalid_invitation"

        /** Why two accounts cannot be connected, without saying who is in the way (spec 005 AC-9). */
        const val OWN_HELPER = "own_helper"
        const val USER_HAS_HELPER = "user_has_helper"
        const val HELPER_HAS_USER = "helper_has_user"
    }
}

/**
 * The body of every answer from `POST /auth/link` (AC-5): one fixed value per
 * status (`link_sent`, `invalid_email`, `too_many_requests`,
 * `mail_unavailable`), nothing about the address.
 */
@Serializable
data class AuthLinkResponse(
    val result: String,
)
