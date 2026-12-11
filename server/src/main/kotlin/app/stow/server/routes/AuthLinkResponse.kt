package app.stow.server.routes

import kotlinx.serialization.Serializable

/** The body of every answer from `POST /auth/link` (AC-5): one fixed value per status, nothing about the address. */
@Serializable
data class AuthLinkResponse(
    val result: String,
)
