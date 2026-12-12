package app.stow.api

import kotlinx.serialization.Serializable

/** The body of `POST /auth/link` (AC-5): the address to send a sign-in link to. */
@Serializable
data class LinkRequest(
    val email: String,
)

/**
 * The body of `POST /auth/session` (AC-6): the token from the sign-in link,
 * and a [nickname] when the server asked for one (`nickname_required`).
 */
@Serializable
data class SessionRequest(
    val token: String,
    val nickname: String? = null,
)

/** The body of `PATCH /api/me` (AC-10): the new nickname. */
@Serializable
data class NicknameRequest(
    val nickname: String,
)

/** The body of `POST /api/actions` (AC-14): the actions to apply, in order. */
@Serializable
data class ActionsRequest(
    val actions: List<Action>,
)
