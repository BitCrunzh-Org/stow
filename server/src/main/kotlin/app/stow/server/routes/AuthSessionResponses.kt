package app.stow.server.routes

import app.stow.api.AccountDto
import kotlinx.serialization.Serializable

/** The answer to a sign-in with a link (AC-8): the raw session token and the account. */
@Serializable
data class SessionResponse(
    val token: String,
    val account: AccountDto,
)

/** An error answer with one fixed value per case and nothing about the account, such as `invalid_nickname`. */
@Serializable
data class ResultResponse(
    val result: String,
)
