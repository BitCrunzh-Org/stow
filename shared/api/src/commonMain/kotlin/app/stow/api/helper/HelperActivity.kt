package app.stow.api.helper

import kotlinx.datetime.LocalDate
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlin.time.Instant

/**
 * The answer to `GET /api/helpers/activity` (spec 005 AC-40): what helpers
 * changed in the user's plan, newest first. [next] is what to send as `before`
 * for the entries after these, or null on the last page. It holds task text
 * and nicknames: never log it.
 */
@Serializable
data class HelperActivityResponse(
    val entries: List<HelperActivityDto>,
    val next: Long? = null,
)

/** One change a helper made, as it read then: later changes to the task or the helper leave it as it is. */
@Serializable
data class HelperActivityDto(
    val id: Long,
    val kind: HelperActivityKind,
    /** The task's title as shown just before the change; null for a change that is not about a task. */
    val title: String?,
    val madeAt: Instant,
    /** The helper's nickname when they made the change. */
    val nickname: String,
    /** The day that belongs to [kind], or null. */
    val day: LocalDate? = null,
    /** The title of the ticked or unticked subtask. */
    val subtask: String? = null,
    /** How many times of tasks a push moved or its undo put back, private ones too. */
    val count: Int? = null,
)

/** What a helper did, and which day comes with it. A kind this version does not know is read as [UNKNOWN]. */
@Serializable(with = HelperActivityKindSerializer::class)
enum class HelperActivityKind {
    /** With the task's day. */
    ADDED,

    /** With the task's new day, only when the edit changed it. */
    EDITED,

    /** One time of the task was edited; with the day it stands on, as for the marks below. */
    EDITED_ONCE,
    DELETED,

    /** With the day it went to; null only in entries from before the three kinds below, which do not say more. */
    MOVED,

    /** Moved, but no day had room, so it is on the waiting list. */
    MOVED_TO_WAITING,

    /** Moved, but it came too near its next repeat, so this time is cancelled. */
    MOVED_CANCELLED,

    /** Moved, but its Done by day had ended. */
    MOVED_EXPIRED,

    /** An expired task was put back in the plan; without a day, as the planner finds one afterwards. */
    REPLANNED,

    /** With the day it is back on. */
    MOVE_UNDONE,
    DONE,

    /** A mark as done was taken back (spec 003 AC-39a); without a day when it is on the waiting list again. */
    UNMARKED,
    SKIPPED,
    SUBTASK_TICKED,
    SUBTASK_UNTICKED,
    SLIDING_KEEP,
    SLIDING_SMALLER,
    SLIDING_LET_GO,
    SLIDING_DISMISSED,

    /** The rest of a day was pushed; with that day and the count, as for its undo. */
    DAY_PUSHED,
    PUSH_UNDONE,

    /** The settings, by the part that changed. */
    CAPACITY_CHANGED,
    WAKING_HOURS_CHANGED,
    BUSY_TIME_CHANGED,
    PLAN_SETTINGS_CHANGED,
    VIEW_SETTINGS_CHANGED,
    REMINDER_SETTINGS_CHANGED,

    /** A kind from a newer server; never sent. */
    UNKNOWN,
}

/** Reads a kind from a newer server as [HelperActivityKind.UNKNOWN], so the rest of the list can still be read. */
internal object HelperActivityKindSerializer : KSerializer<HelperActivityKind> {
    override val descriptor = PrimitiveSerialDescriptor("app.stow.api.helper.HelperActivityKind", PrimitiveKind.STRING)

    override fun serialize(
        encoder: Encoder,
        value: HelperActivityKind,
    ) = encoder.encodeString(value.name)

    override fun deserialize(decoder: Decoder): HelperActivityKind {
        val name = decoder.decodeString()
        return HelperActivityKind.entries.firstOrNull { it.name == name } ?: HelperActivityKind.UNKNOWN
    }
}
