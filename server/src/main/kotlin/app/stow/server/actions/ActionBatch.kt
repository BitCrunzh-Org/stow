package app.stow.server.actions

import app.stow.api.Action
import app.stow.api.BusyBlockDto
import app.stow.api.OccurrenceOverridesDto
import app.stow.api.PlanSettingsDto
import app.stow.api.RepeatRuleDto
import app.stow.api.StowJson
import app.stow.api.TaskDto
import app.stow.api.fitsKind
import app.stow.api.toBusyBlocks
import app.stow.api.toDayLimits
import app.stow.api.toDomain
import app.stow.api.toUserSettings
import app.stow.domain.CheckInAnswer
import app.stow.domain.ReminderSettings
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import java.time.DateTimeException
import java.time.ZoneId

/**
 * Reads and checks the body of `POST /api/actions` (AC-14): a JSON object
 * `{"actions": [...]}` with every action in the shared `StowJson` format.
 *
 * The whole batch is checked before anything is applied, so a batch with one
 * bad action is refused as a whole and uses up no action id. Nothing of the
 * body is kept in an error or a log, because it can hold task text (design
 * §8.5).
 */
object ActionBatch {
    /** At most this many actions in one request. */
    const val MAX_ACTIONS = 500

    /** At most this many bytes of body in one request. */
    const val MAX_BODY_BYTES = 1_048_576L

    /** The longest client action id, task id and subtask id, as in the schema. */
    private const val MAX_ID_LENGTH = 64

    /** The longest look-ahead the server plans for, in days. */
    private const val MAX_LOOK_AHEAD_DAYS = 366

    /** The tz database region ids the JVM knows, such as `Europe/Copenhagen`, `UTC` and `Etc/GMT-2`. */
    private val REGION_IDS: Set<String> = ZoneId.getAvailableZoneIds().toSet()

    /** Upper bounds keep day and minute arithmetic on these settings from overflowing. */
    private const val MAX_GRACE_MINUTES = 1440
    private const val MAX_SETTING_DAYS = 366

    /** The outcome of reading a batch. */
    sealed interface Parsed {
        data class Valid(
            val actions: List<Action>,
        ) : Parsed

        data object Invalid : Parsed

        data object TooLarge : Parsed
    }

    /** Reads [body], which was read with a limit of [MAX_BODY_BYTES]. */
    fun parse(body: String): Parsed {
        val list = (parseOrNull(body) as? JsonObject)?.get("actions") as? JsonArray
        val actions = list?.takeIf { it.size <= MAX_ACTIONS }?.map(::decodeOrNull)
        return when {
            list == null -> Parsed.Invalid
            actions == null -> Parsed.TooLarge
            actions.all { it != null && isUsable(it) } -> Parsed.Valid(actions.filterNotNull())
            else -> Parsed.Invalid
        }
    }

    // Every way the shared format refuses a value is an IllegalArgumentException
    // (SerializationException is one too), so it can be caught here as a whole.
    private fun parseOrNull(body: String): JsonElement? =
        try {
            StowJson.parseToJsonElement(body)
        } catch (ignored: IllegalArgumentException) {
            null
        }

    private fun decodeOrNull(element: JsonElement): Action? =
        try {
            StowJson.decodeFromJsonElement(Action.serializer(), element)
        } catch (ignored: IllegalArgumentException) {
            null
        }

    private fun isUsable(action: Action): Boolean =
        isId(action.clientActionId) &&
            when (action) {
                is Action.AddTask -> isStorable(action.task)

                is Action.EditTask -> isStorable(action.task)

                is Action.UpdatePlanSettings -> isUsable(action.settings)

                is Action.EditOccurrence -> action.overrides?.let(::fitsOneTime) != false

                is Action.UndoMoves -> action.pushActionId?.let(::isId) != false

                // As ReminderSettingsDto.toDomain() checks (spec 004 AC-3); the rest is checked by decoding.
                is Action.UpdateReminderSettings -> action.settings.gentleRepeats in ReminderSettings.GENTLE_REPEATS

                // As CheckIn checks (spec 004 AC-17 to AC-20); kind, date and answer names are checked by decoding.
                is Action.AnswerCheckIn -> action.taskId?.let(::isId) != false && fitsQuestion(action)

                else -> true
            }

    private fun isId(id: String): Boolean = id.isNotBlank() && id.length <= MAX_ID_LENGTH

    /** Whether [task] is one the domain accepts and fits the `tasks` table without loss. */
    private fun isStorable(task: TaskDto): Boolean =
        isId(task.id) &&
            isDomainTask(task) &&
            fitsText(task.title) &&
            task.note?.let(::fitsText) != false &&
            task.subtasks.all { isId(it.id) } &&
            fitsRepeat(task.repeat)

    private fun isDomainTask(task: TaskDto): Boolean =
        try {
            task.toDomain()
            true
        } catch (ignored: IllegalArgumentException) {
            false
        }

    /**
     * Whether [settings] are ones the domain accepts, with a time zone that
     * is an IANA region name the server knows (AC-17, PR #56 review; no fixed
     * offsets such as `+02:00`), a look-ahead of at most [MAX_LOOK_AHEAD_DAYS],
     * bounded day and minute counts, busy titles that are null or not blank
     * and at most 60 code points (spec 003 AC-50), and
     * whose nested parts fit their `TEXT` columns.
     */
    private fun isUsable(settings: PlanSettingsDto): Boolean =
        try {
            settings.toUserSettings()
            settings.toDayLimits()
            settings.toBusyBlocks()
            settings.timeZone in REGION_IDS &&
                settings.lookAheadDays in 0..MAX_LOOK_AHEAD_DAYS &&
                settings.gracePeriodMinutes in 0..MAX_GRACE_MINUTES &&
                settings.lateMarkingDays in 0..MAX_SETTING_DAYS &&
                settings.askAfterMoves in 0..MAX_SETTING_DAYS &&
                settings.cancelNearNextRepeatDays.let { it == null || it in 0..MAX_SETTING_DAYS } &&
                settings.busy.all { block -> block.title?.let(::isBusyTitle) != false } &&
                fitsBusyTime(settings.busy)
        } catch (ignored: IllegalArgumentException) {
            false
        } catch (ignored: DateTimeException) {
            false
        }

    /** `repeat_n` is a `SMALLINT`, and `repeat_weekdays` holds each weekday once. */
    private fun fitsRepeat(repeat: RepeatRuleDto): Boolean =
        when (repeat) {
            is RepeatRuleDto.EveryNDays -> repeat.n <= Short.MAX_VALUE
            is RepeatRuleDto.Weekdays -> repeat.days.size == repeat.days.toSet().size
            else -> true
        }
}

/** The most UTF-8 bytes a `TEXT` column (title, note) holds. */
private const val MAX_TEXT_BYTES = 65_535

/** Whether [busy] fits the `TEXT` column it is stored in. */
internal fun fitsBusyTime(busy: List<BusyBlockDto>): Boolean = fitsText(StowJson.encodeToString(busy))

private fun fitsText(text: String): Boolean = text.encodeToByteArray().size <= MAX_TEXT_BYTES

/**
 * Whether the values changed for one time (spec 003 AC-48) follow the
 * limits of `AddTask`: a title that is not blank, energy 1 to 3, a
 * duration of more than zero minutes, and text that fits its `TEXT`
 * column. Null fields ("same as the series") are always usable.
 */
private fun fitsOneTime(changed: OccurrenceOverridesDto): Boolean =
    try {
        changed.toDomain()
        changed.title?.let(::fitsText) != false && changed.note?.let(::fitsText) != false
    } catch (ignored: IllegalArgumentException) {
        false
    }

/** Whether the answer fits its question. A smaller task belongs to that answer only (spec 005 AC-39). */
private fun fitsQuestion(action: Action.AnswerCheckIn): Boolean {
    val smaller = action.smaller ?: return action.fitsKind()
    return action.fitsKind() &&
        action.answer == CheckInAnswer.SMALLER &&
        fitsOneTime(OccurrenceOverridesDto(title = smaller.title, energy = smaller.energy))
}

/** The longest busy time title, in Unicode code points (spec 003 AC-50), counted like a nickname. */
private const val MAX_BUSY_TITLE_LENGTH = 60

private fun isBusyTitle(title: String): Boolean {
    val length = title.codePointCount(0, title.length)
    return title.isNotBlank() && length <= MAX_BUSY_TITLE_LENGTH
}
