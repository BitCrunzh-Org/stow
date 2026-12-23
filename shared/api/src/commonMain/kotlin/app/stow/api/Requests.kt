package app.stow.api

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable

/**
 * The body of `POST /auth/link` (AC-5): the address to send a sign-in link to.
 * With [web] the link opens the helper web app instead of the phone app; false
 * is left out of the JSON.
 */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class LinkRequest(
    val email: String,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val web: Boolean = false,
)

/**
 * The body of `POST /auth/session` (AC-6): the token from the sign-in link,
 * and a [nickname] when the server asked for one (`nickname_required`).
 * With [web] the answer is a [WebSessionResponse]; false is left out of the JSON.
 */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class SessionRequest(
    val token: String,
    val nickname: String? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val web: Boolean = false,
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
