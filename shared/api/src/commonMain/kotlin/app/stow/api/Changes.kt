package app.stow.api

import kotlinx.serialization.Serializable

/**
 * Everything that changed for a user after a cursor, plus the new [cursor]
 * (AC-19). [settings] is null when the plan settings did not change.
 */
@Serializable
data class ChangeFeed(
    val cursor: Long,
    val tasks: List<TaskDto>,
    val occurrences: List<OccurrenceDto>,
    val moves: List<MoveDto>,
    val settings: PlanSettingsDto?,
    val tombstones: List<Tombstone>,
)

/** A deleted entity of [kind] with [id]. */
@Serializable
data class Tombstone(
    val kind: EntityKind,
    val id: String,
)

enum class EntityKind { TASK, OCCURRENCE, MOVE, SETTINGS }
