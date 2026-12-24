package app.stow.api

import kotlinx.serialization.Serializable

/** What a helper makes of a task that keeps sliding (spec 005 AC-39). It holds task text: never log it. */
@Serializable
data class SmallerTaskDto(
    val title: String,
    /** 1 to 3, and no higher than it was. */
    val energy: Int,
)
