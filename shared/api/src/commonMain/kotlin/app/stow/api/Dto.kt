// Named Dto.kt as in plan.md: it holds all entity DTOs and their mappers.
@file:Suppress("MatchingDeclarationName")

package app.stow.api

import app.stow.domain.BeforeDone
import app.stow.domain.CancelNearNextRepeat
import app.stow.domain.Energy
import app.stow.domain.IfNotDone
import app.stow.domain.Occurrence
import app.stow.domain.OccurrenceStatus
import app.stow.domain.PreferredTime
import app.stow.domain.Priority
import app.stow.domain.RemindBefore
import app.stow.domain.RepeatRule
import app.stow.domain.Subtask
import app.stow.domain.Task
import app.stow.domain.TaskId
import app.stow.domain.TaskType
import app.stow.domain.TimeMode
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

// Tasks

/**
 * A task on the wire: every field of [Task], durations in whole minutes. The
 * reminder fields have defaults so JSON from an older app still parses
 * (spec 004 AC-1).
 *
 * [pictogram] is the Mulberry file name of the task's picture (spec 003
 * AC-52, ADR-0016), `[a-z0-9_]{1,64}`, or null for none; any other value
 * throws [IllegalArgumentException]. It is task content: never log it.
 *
 * [addedBy] is the nickname of the helper who added the task, as it was then
 * (spec 005 AC-41); null, and left out, for the user's own. Only the server's
 * change feed to the user gives it, and the server ignores it in what it gets.
 *
 * [subtasks] is the task's ordered list (spec 006 AC-1); more than
 * [Subtask.MAX_PER_TASK] throws [IllegalArgumentException] when read, so a bad
 * batch is refused as a whole (AC-2). Duplicate ids are refused by the domain
 * in [toDomain].
 */
@Serializable
data class TaskDto(
    val id: String,
    val title: String,
    val date: LocalDate,
    val type: TaskType,
    val timeMode: TimeMode,
    val time: LocalTime?,
    val preferredTime: PreferredTime,
    val durationMinutes: Int,
    val anchored: Boolean,
    val priority: Priority,
    val energy: Int,
    val restAfterMinutes: Int,
    val repeat: RepeatRuleDto,
    val cancelNearNextRepeat: CancelNearNextRepeatDto,
    val doneBy: LocalDate?,
    val autoMoveOff: Boolean,
    val alertHelperAfterMinutes: Int?,
    val ifNotDone: IfNotDone,
    val private: Boolean,
    val note: String?,
    val remindBefore: RemindBefore = RemindBefore.AT_TIME,
    val ownReminder: LocalTime? = null,
    val pictogram: String? = null,
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val addedBy: String? = null,
    val subtasks: List<SubtaskDto> = emptyList(),
) {
    init {
        require(pictogram == null || PICTOGRAM_NAME.matches(pictogram)) { "A pictogram name is [a-z0-9_]{1,64}" }
        require(subtasks.size <= Subtask.MAX_PER_TASK) { "A task has at most ${Subtask.MAX_PER_TASK} subtasks" }
    }
}

/** The format of a pictogram name: a Mulberry file name without extension. */
private val PICTOGRAM_NAME = Regex("[a-z0-9_]{1,64}")

@Serializable
sealed class RepeatRuleDto {
    @Serializable
    @SerialName("none")
    data object None : RepeatRuleDto()

    @Serializable
    @SerialName("daily")
    data object Daily : RepeatRuleDto()

    @Serializable
    @SerialName("weekdays")
    data class Weekdays(
        val days: List<DayOfWeek>,
    ) : RepeatRuleDto()

    @Serializable
    @SerialName("every_n_days")
    data class EveryNDays(
        val n: Int,
    ) : RepeatRuleDto()

    @Serializable
    @SerialName("monthly_on_day")
    data class MonthlyOnDay(
        val day: Int,
    ) : RepeatRuleDto()

    @Serializable
    @SerialName("monthly_last_day")
    data object MonthlyLastDay : RepeatRuleDto()

    @Serializable
    @SerialName("yearly")
    data object Yearly : RepeatRuleDto()
}

@Serializable
sealed class CancelNearNextRepeatDto {
    @Serializable
    @SerialName("follow_user")
    data object FollowUser : CancelNearNextRepeatDto()

    @Serializable
    @SerialName("off")
    data object Off : CancelNearNextRepeatDto()

    @Serializable
    @SerialName("days")
    data class Days(
        val n: Int,
    ) : CancelNearNextRepeatDto()
}

fun Task.toDto(): TaskDto =
    TaskDto(
        id = id.value,
        title = title,
        date = date,
        type = type,
        timeMode = timeMode,
        time = time,
        preferredTime = preferredTime,
        durationMinutes = duration.toMinutes(),
        anchored = anchored,
        priority = priority,
        energy = energy.value,
        restAfterMinutes = restAfter.toMinutes(),
        repeat = repeat.toDto(),
        cancelNearNextRepeat = cancelNearNextRepeat.toDto(),
        doneBy = doneBy,
        autoMoveOff = autoMoveOff,
        alertHelperAfterMinutes = alertHelperAfter?.toMinutes(),
        ifNotDone = ifNotDone,
        private = private,
        note = note,
        remindBefore = remindBefore,
        ownReminder = ownReminder,
        subtasks = subtasks.map { it.toDto() },
    )

/** The domain task; throws [IllegalArgumentException] for values the domain refuses, such as energy 4. */
fun TaskDto.toDomain(): Task =
    Task(
        id = TaskId(id),
        title = title,
        date = date,
        type = type,
        timeMode = timeMode,
        time = time,
        preferredTime = preferredTime,
        duration = durationMinutes.minutes,
        anchored = anchored,
        priority = priority,
        energy = Energy(energy),
        restAfter = restAfterMinutes.minutes,
        repeat = repeat.toDomain(),
        cancelNearNextRepeat = cancelNearNextRepeat.toDomain(),
        doneBy = doneBy,
        autoMoveOff = autoMoveOff,
        alertHelperAfter = alertHelperAfterMinutes?.minutes,
        ifNotDone = ifNotDone,
        private = private,
        note = note,
        remindBefore = remindBefore,
        ownReminder = ownReminder,
        subtasks = subtasks.map { it.toDomain() },
    )

fun RepeatRule.toDto(): RepeatRuleDto =
    when (this) {
        RepeatRule.None -> RepeatRuleDto.None
        RepeatRule.Daily -> RepeatRuleDto.Daily
        is RepeatRule.Weekdays -> RepeatRuleDto.Weekdays(days.sorted())
        is RepeatRule.EveryNDays -> RepeatRuleDto.EveryNDays(n)
        is RepeatRule.MonthlyOnDay -> RepeatRuleDto.MonthlyOnDay(day)
        RepeatRule.MonthlyLastDay -> RepeatRuleDto.MonthlyLastDay
        RepeatRule.Yearly -> RepeatRuleDto.Yearly
    }

fun RepeatRuleDto.toDomain(): RepeatRule =
    when (this) {
        RepeatRuleDto.None -> RepeatRule.None
        RepeatRuleDto.Daily -> RepeatRule.Daily
        is RepeatRuleDto.Weekdays -> RepeatRule.Weekdays(days.toSet())
        is RepeatRuleDto.EveryNDays -> RepeatRule.EveryNDays(n)
        is RepeatRuleDto.MonthlyOnDay -> RepeatRule.MonthlyOnDay(day)
        RepeatRuleDto.MonthlyLastDay -> RepeatRule.MonthlyLastDay
        RepeatRuleDto.Yearly -> RepeatRule.Yearly
    }

fun CancelNearNextRepeat.toDto(): CancelNearNextRepeatDto =
    when (this) {
        CancelNearNextRepeat.FollowUser -> CancelNearNextRepeatDto.FollowUser
        CancelNearNextRepeat.Off -> CancelNearNextRepeatDto.Off
        is CancelNearNextRepeat.Days -> CancelNearNextRepeatDto.Days(n)
    }

fun CancelNearNextRepeatDto.toDomain(): CancelNearNextRepeat =
    when (this) {
        CancelNearNextRepeatDto.FollowUser -> CancelNearNextRepeat.FollowUser
        CancelNearNextRepeatDto.Off -> CancelNearNextRepeat.Off
        is CancelNearNextRepeatDto.Days -> CancelNearNextRepeat.Days(n)
    }

// Occurrences

/**
 * One occurrence, named by [id] and by its task and the [repeatDate] the rule
 * gave it. [ignoresDoneBy] is false when left out (older clients).
 * [overrides] are the values changed for this one time (spec 003 AC-48),
 * null when left out or when it is the same as its series.
 * [beforeDone] and [takenBackAt] are as in the domain [Occurrence] (spec 003
 * AC-39a), null when left out.
 * [subtasksDone] holds the ids of the task's subtasks ticked for this
 * occurrence, empty when left out (spec 006 AC-4, AC-5).
 */
@Serializable
data class OccurrenceDto(
    val id: String,
    val taskId: String,
    val repeatDate: LocalDate,
    val date: LocalDate,
    val time: LocalTime?,
    val status: OccurrenceStatus,
    val moveCount: Int,
    val handPlaced: Boolean,
    val waitingSince: LocalDateTime?,
    val notMoved: Boolean,
    val postponedTo: LocalTime?,
    val ignoresDoneBy: Boolean = false,
    val overrides: OccurrenceOverridesDto? = null,
    val beforeDone: BeforeDoneDto? = null,
    val takenBackAt: LocalDateTime? = null,
    val subtasksDone: List<String> = emptyList(),
)

/** What a Done occurrence was before its mark (spec 003 AC-39a). */
@Serializable
data class BeforeDoneDto(
    val status: OccurrenceStatus,
    val waitingSince: LocalDateTime? = null,
)

fun Occurrence.toDto(
    id: String,
    repeatDate: LocalDate,
): OccurrenceDto =
    OccurrenceDto(
        id = id,
        taskId = taskId.value,
        repeatDate = repeatDate,
        date = date,
        time = time,
        status = status,
        moveCount = moveCount,
        handPlaced = handPlaced,
        waitingSince = waitingSince,
        notMoved = notMoved,
        postponedTo = postponedTo,
        ignoresDoneBy = ignoresDoneBy,
        overrides = overrides?.toDto(),
        beforeDone = beforeDone?.let { BeforeDoneDto(it.status, it.waitingSince) },
        takenBackAt = takenBackAt,
    )

/** The domain occurrence; throws [IllegalArgumentException] for overrides the domain refuses. */
fun OccurrenceDto.toDomain(): Occurrence =
    Occurrence(
        taskId = TaskId(taskId),
        date = date,
        time = time,
        status = status,
        moveCount = moveCount,
        handPlaced = handPlaced,
        waitingSince = waitingSince,
        notMoved = notMoved,
        postponedTo = postponedTo,
        ignoresDoneBy = ignoresDoneBy,
        overrides = overrides?.toDomain(),
        beforeDone = beforeDone?.let { BeforeDone(it.status, it.waitingSince) },
        takenBackAt = takenBackAt,
    )

/** Whole minutes; the API counts durations in minutes. */
internal fun Duration.toMinutes(): Int = inWholeMinutes.toInt()

// Moves, signals and the account

/**
 * One move the planner, the user or their helper made, with its [reason]
 * (design §5). [movedBy] is the nickname of the helper who made it, as it was
 * then (spec 005 AC-41); null, and left out, unless [actor] is HELPER.
 */
@Serializable
data class MoveDto(
    val id: Long,
    val taskId: String,
    val fromDate: LocalDate,
    val fromTime: LocalTime?,
    val to: MoveTargetDto,
    val reason: MoveReasonDto,
    val actor: ActorDto,
    val madeAt: Instant,
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val movedBy: String? = null,
)

/** Where a move put the occurrence. */
@Serializable
sealed class MoveTargetDto {
    @Serializable
    @SerialName("slot")
    data class Slot(
        val date: LocalDate,
        val time: LocalTime?,
    ) : MoveTargetDto()

    @Serializable
    @SerialName("waiting")
    data object Waiting : MoveTargetDto()

    @Serializable
    @SerialName("cancelled")
    data object Cancelled : MoveTargetDto()

    @Serializable
    @SerialName("expired")
    data object Expired : MoveTargetDto()
}

/** Why a move was made; the app turns it into plain words. */
@Serializable
sealed class MoveReasonDto {
    @Serializable
    @SerialName("automatic")
    data object Automatic : MoveReasonDto()

    @Serializable
    @SerialName("push")
    data object Push : MoveReasonDto()

    @Serializable
    @SerialName("by_hand")
    data object ByHand : MoveReasonDto()

    @Serializable
    @SerialName("undo")
    data object Undo : MoveReasonDto()

    @Serializable
    @SerialName("next_repeat_arrived")
    data object NextRepeatArrived : MoveReasonDto()

    @Serializable
    @SerialName("done_by_passed")
    data object DoneByPassed : MoveReasonDto()

    @Serializable
    @SerialName("near_next_repeat")
    data class NearNextRepeat(
        val nextDate: LocalDate,
    ) : MoveReasonDto()

    /** The user postponed it to another day ("Udsat", spec 003 AC-47). */
    @Serializable
    @SerialName("postponed")
    data object Postponed : MoveReasonDto()

    @Serializable
    @SerialName("made_room_for")
    data class MadeRoomFor(
        val taskId: String,
    ) : MoveReasonDto()
}

/** Who made a change; HELPER is any helper the user has or had (spec 005 AC-29). */
enum class ActorDto { PLANNER, USER, HELPER }

/** Something the app shows the user about a task on [date]. */
@Serializable
data class SignalDto(
    val kind: SignalKindDto,
    val taskId: String,
    val date: LocalDate,
)

enum class SignalKindDto { ENTERED_WAITING_LIST, DONE_BY_AT_RISK, KEEPS_SLIDING, EXPIRED }

/** The signed-in user's account: only what design §8 allows. */
@Serializable
data class AccountDto(
    val email: String,
    val nickname: String,
)
