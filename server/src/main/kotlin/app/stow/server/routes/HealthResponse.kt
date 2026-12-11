package app.stow.server.routes

import kotlinx.serialization.Serializable

/** The `/health` body (AC-4): the version and the database state, no user data. */
@Serializable
data class HealthResponse(
    val version: String,
    val databaseReachable: Boolean,
)
