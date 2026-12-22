package app.stow.api

import kotlinx.serialization.Serializable

/**
 * Everything that changed for a user after a cursor, plus the new [cursor]
 * (AC-19). [settings] is null when the plan settings did not change.
 * [viewSettings] (spec 003 AC-49) is always set in the full plan (the
 * defaults when the user never changed them) and, after a cursor, only when
 * they changed after it. [reminderSettings] (spec 004 AC-3) follow the same
 * rule. Both come last and default to null, so a feed without them still
 * reads.
 */
@Serializable
data class ChangeFeed(
    val cursor: Long,
    val tasks: List<TaskDto>,
    val occurrences: List<OccurrenceDto>,
    val moves: List<MoveDto>,
    val settings: PlanSettingsDto?,
    val tombstones: List<Tombstone>,
    val viewSettings: ViewSettingsDto? = null,
    val reminderSettings: ReminderSettingsDto? = null,
)

/** A deleted entity of [kind] with [id]. */
@Serializable
data class Tombstone(
    val kind: EntityKind,
    val id: String,
)

enum class EntityKind { TASK, OCCURRENCE, MOVE, SETTINGS }
