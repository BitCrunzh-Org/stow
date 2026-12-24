package app.stow.api.helper

import app.stow.api.ActorDto
import app.stow.api.CancelNearNextRepeatDto
import app.stow.api.MoveTargetDto
import app.stow.api.OccurrenceOverridesDto
import app.stow.api.PauseDto
import app.stow.api.PlanSettingsDto
import app.stow.api.ReminderSettingsDto
import app.stow.api.RepeatRuleDto
import app.stow.api.SubtaskDto
import app.stow.api.ViewSettingsDto
import app.stow.domain.IfNotDone
import app.stow.domain.OccurrenceStatus
import app.stow.domain.PreferredTime
import app.stow.domain.Priority
import app.stow.domain.RemindBefore
import app.stow.domain.TaskType
import app.stow.domain.TimeMode
import app.stow.domain.helper.Permission
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.serialization.Serializable
import kotlin.time.Instant

/**
 * The answer to `GET /api/helper/plan`: everything a helper gets of the plan
 * (spec 005 AC-17 to AC-20). It has its own types for the plan and none has a
 * `private` field, so a private task has nowhere to go. A new field here must be asked
 * about first: can it hold anything of a private task?
 *
 * Every list has a fixed order, so the same plan gives the same answer. It
 * holds the text of shared tasks: never log it.
 */
@Serializable
data class HelperPlan(
    /** Today in the user's time zone; in UTC before the user has plan settings. */
    val today: LocalDate,
    /** What the helper may do now, in enum order. */
    val permissions: List<Permission>,
    /** The shared tasks. */
    val tasks: List<HelperTaskDto>,
    /** The occurrences of shared tasks from today on, also after the last of [days]; none that wait. */
    val occurrences: List<HelperOccurrenceDto>,
    /** Each day from today to the look-ahead limit; empty before the user has plan settings. */
    val days: List<HelperDayDto>,
    val busy: List<HelperBusyDto>,
    /** The shared tasks on the waiting list; null without [Permission.SEE_HISTORY]. */
    val waiting: List<HelperWaitingDto>?,
    /** The moves of shared tasks, oldest first; null without [Permission.SEE_HISTORY]. */
    val moves: List<HelperMoveDto>?,
    /** The shared tasks that expired or were cancelled, with a date up to 30 days back; needs no permission. */
    val expired: List<HelperExpiredDto>,
    val viewSettings: ViewSettingsDto,
    /**
     * The settings the helper may change, as `UpdatePlanSettings` takes them (AC-33). Null before the user has any,
     * and without both [Permission.CHANGE_CAPACITY] and [Permission.CHANGE_SETTINGS] now. With the first, their busy
     * time is the shared blocks only. With the second alone it is all blocks as in [busy], where nothing tells a
     * private one from one without a title, and it must be sent back as it is.
     */
    val planSettings: PlanSettingsDto? = null,
    /** The reminder settings and follow-up level (AC-33); null without [Permission.CHANGE_SETTINGS] now. */
    val reminderSettings: ReminderSettingsDto? = null,
    /**
     * Every ended time of the shared tasks that counts in the statistics, however old, by date and then task id
     * (AC-26); null without [Permission.SEE_HISTORY].
     */
    val statistics: List<HelperEndedDto>? = null,
    /**
     * The alerts about shared tasks that are open, or closed yesterday or today (AC-35, AC-36), newest first, without
     * those marked Handled; null without [Permission.GET_ALERTS] now.
     */
    val alerts: List<HelperAlertDto>? = null,
    /**
     * Those of [occurrences] that keep sliding (AC-23), in the same order, without those marked Handled or of a task
     * whose question is answered; null without [Permission.SEE_HISTORY] now.
     */
    val sliding: List<HelperSlidingDto>? = null,
    /** The helper's own alert settings (AC-37); null without [Permission.GET_ALERTS] now. */
    val alertSettings: AlertSettingsDto? = null,
    /**
     * The ids of those of [alerts] that a browser notification may tell of now (AC-37), in the same order: the open
     * ones, by [alertSettings]. It does not say whether one has been told already.
     */
    val toTell: List<Long> = emptyList(),
    /** A task the helper adds now waits for the user to approve it (AC-13). */
    val askFirst: Boolean = false,
    /** The tasks the helper has added that wait for the user, oldest first. They are in no other list here. */
    val proposals: List<HelperProposalDto> = emptyList(),
    /**
     * The questions "This one keeps sliding" the helper is asked (AC-39), by task id, without those marked Handled;
     * empty without [Permission.ANSWER_SLIDING] now and unless the user's follow-up level is None.
     */
    val slidingQuestions: List<HelperSlidingQuestionDto> = emptyList(),
)

/** A shared task: the fields of `TaskDto` but `private`, and who added it. */
@Serializable
data class HelperTaskDto(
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
    val note: String?,
    val remindBefore: RemindBefore,
    val ownReminder: LocalTime?,
    val pictogram: String?,
    /** The helper who gets the plan added this task (AC-30); false for one an earlier helper added. */
    val addedByHelper: Boolean = false,
    /** In the task's order (AC-47). */
    val subtasks: List<SubtaskDto> = emptyList(),
)

/** One occurrence of a shared task, named by its task and [repeatDate]. */
@Serializable
data class HelperOccurrenceDto(
    val taskId: String,
    val repeatDate: LocalDate,
    val date: LocalDate,
    val time: LocalTime?,
    val status: OccurrenceStatus,
    val moved: Boolean,
    val notMoved: Boolean,
    val overrides: OccurrenceOverridesDto?,
    /** The ids of the subtasks that are ticked for this time (AC-47); so too where a time waits or is over. */
    val subtasksDone: List<String> = emptyList(),
)

/**
 * A day's load against its limits (AC-18). [energy], [tasks] and [level] count
 * private tasks too; [privateEnergy] and [privateTasks] are their share. Busy
 * time counts in [energy] but never in the private share.
 */
@Serializable
data class HelperDayDto(
    val date: LocalDate,
    val energy: Int,
    val energyLimit: Int,
    val privateEnergy: Int,
    val tasks: Int,
    val taskLimit: Int,
    val privateTasks: Int,
    val level: DayLevelDto,
)

/** How full a day is. */
enum class DayLevelDto { ROOM_LEFT, FULL, OVER }

/** Busy time. A private block has no [title], so it looks like a shared one without a title. */
@Serializable
data class HelperBusyDto(
    val days: List<DayOfWeek>,
    val start: LocalTime,
    val end: LocalTime,
    val energy: Int,
    val restAfterMinutes: Int,
    val pauses: List<PauseDto>,
    val title: String?,
    /** The helper may change busy time now, and this block is not private (AC-33). */
    val mayChange: Boolean = false,
)

/** An occurrence of a shared task that waits for room in the plan. */
@Serializable
data class HelperWaitingDto(
    val taskId: String,
    val repeatDate: LocalDate,
    val waitingSince: LocalDateTime?,
    val overrides: OccurrenceOverridesDto?,
    /** The helper has marked it Handled since it last went to the waiting list (AC-23). */
    val handled: Boolean = false,
    val subtasksDone: List<String> = emptyList(),
)

/** An occurrence of a shared task that is still to be done and has moved [moves] times, the user's limit or more. */
@Serializable
data class HelperSlidingDto(
    val taskId: String,
    val repeatDate: LocalDate,
    val moves: Int,
)

/** An open question about the time of a shared task on [repeatDate], which is among the plan's occurrences. */
@Serializable
data class HelperSlidingQuestionDto(
    val taskId: String,
    val repeatDate: LocalDate,
    /** The day the question is kept under: `date` of `AnswerCheckIn`. */
    val date: LocalDate,
)

/**
 * An occurrence of a shared task that is out of the plan: [reason] is
 * `DONE_BY_PASSED` when it expired, else why it was cancelled.
 */
@Serializable
data class HelperExpiredDto(
    val taskId: String,
    val repeatDate: LocalDate,
    val date: LocalDate,
    val reason: HelperMoveReasonDto,
    val overrides: OccurrenceOverridesDto?,
    val subtasksDone: List<String> = emptyList(),
)

/** One time of a shared task that has ended, whether it was [done], and how many times it had moved. */
@Serializable
data class HelperEndedDto(
    val taskId: String,
    /** The day it stood on when it ended. */
    val date: LocalDate,
    val done: Boolean,
    val moves: Int,
)

/** One move of a shared task. */
@Serializable
data class HelperMoveDto(
    val id: Long,
    val taskId: String,
    val fromDate: LocalDate,
    val fromTime: LocalTime?,
    val to: MoveTargetDto,
    val reason: HelperMoveReasonDto,
    val actor: ActorDto,
    val madeAt: Instant,
)

/**
 * Why a move was made. [nextDate] is set for `NEAR_NEXT_REPEAT` only. [taskId]
 * is the shared task a `MADE_ROOM_FOR` move made room for; null then means
 * "another task": one that is private now or has been deleted, without saying
 * which of the two.
 */
@Serializable
data class HelperMoveReasonDto(
    val kind: HelperMoveReasonKind,
    val nextDate: LocalDate? = null,
    val taskId: String? = null,
)

enum class HelperMoveReasonKind {
    AUTOMATIC,
    PUSH,
    BY_HAND,
    UNDO,
    NEXT_REPEAT_ARRIVED,
    DONE_BY_PASSED,
    NEAR_NEXT_REPEAT,
    POSTPONED,
    MADE_ROOM_FOR,
}
