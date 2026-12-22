package app.stow.api

import kotlinx.serialization.Serializable

/**
 * Everything that changed for a user after a cursor, plus the new [cursor]
 * (AC-19). [settings] is null when the plan settings did not change.
 * [viewSettings] (spec 003 AC-49) is always set in the full plan (the
 * defaults when the user never changed them) and, after a cursor, only when
 * they changed after it. [reminderSettings] (spec 004 AC-3) follow the same
 * rule. Both default to null, so a feed without them still reads.
 * [checkIns] (spec 004 AC-20) are all the account's check-in answers in the
 * full plan and only the new ones after a cursor; [signals] carry the
 * planner's `KEEPS_SLIDING` signals to the phone (AC-18). Both default to
 * empty lists.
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
    val checkIns: List<CheckInDto> = emptyList(),
    val signals: List<SignalDto> = emptyList(),
)

/** A deleted entity of [kind] with [id]. */
@Serializable
data class Tombstone(
    val kind: EntityKind,
    val id: String,
)

enum class EntityKind { TASK, OCCURRENCE, MOVE, SETTINGS }
