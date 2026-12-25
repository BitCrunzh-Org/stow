package app.stow.api

import app.stow.domain.CheckInAnswer
import app.stow.domain.CheckInKind
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

private const val POSTPONE_SHORT = 15
private const val POSTPONE_MEDIUM = 30
private const val POSTPONE_LONG = 60

/** The minutes a reminder can be postponed by (Views: Postpone). */
private val POSTPONE_MINUTES = setOf(POSTPONE_SHORT, POSTPONE_MEDIUM, POSTPONE_LONG)

/**
 * A change a client sends to `POST /api/actions` (AC-14, AC-15). Each carries
 * the [clientActionId] the client chose, so sending it again applies it once.
 * Occurrences are named by their task and repeat date.
 */
@Serializable
sealed class Action {
    abstract val clientActionId: String

    @Serializable
    @SerialName("add_task")
    data class AddTask(
        override val clientActionId: String,
        val task: TaskDto,
    ) : Action()

    @Serializable
    @SerialName("edit_task")
    data class EditTask(
        override val clientActionId: String,
        val task: TaskDto,
    ) : Action()

    @Serializable
    @SerialName("delete_task")
    data class DeleteTask(
        override val clientActionId: String,
        val taskId: String,
    ) : Action()

    @Serializable
    @SerialName("mark_done")
    data class MarkDone(
        override val clientActionId: String,
        val taskId: String,
        val repeatDate: LocalDate,
    ) : Action()

    /** Takes a mark as done back (spec 003 AC-39a): the occurrence is where it was before the mark. */
    @Serializable
    @SerialName("unmark_done")
    data class UnmarkDone(
        override val clientActionId: String,
        val taskId: String,
        val repeatDate: LocalDate,
    ) : Action()

    @Serializable
    @SerialName("mark_skipped")
    data class MarkSkipped(
        override val clientActionId: String,
        val taskId: String,
        val repeatDate: LocalDate,
    ) : Action()

    /** Postpones the reminder by 15, 30 or 60 [minutes] (Views: Postpone). */
    @Serializable
    @SerialName("postpone_reminder")
    data class PostponeReminder(
        override val clientActionId: String,
        val taskId: String,
        val repeatDate: LocalDate,
        val minutes: Int,
    ) : Action() {
        init {
            require(minutes in POSTPONE_MINUTES) { "A reminder can be postponed by 15, 30 or 60 minutes" }
        }
    }

    /** Moves an occurrence by hand to [toDate], at [toTime] or open for the day. */
    @Serializable
    @SerialName("move_by_hand")
    data class MoveByHand(
        override val clientActionId: String,
        val taskId: String,
        val repeatDate: LocalDate,
        val toDate: LocalDate,
        val toTime: LocalTime?,
    ) : Action()

    @Serializable
    @SerialName("unanchor")
    data class Unanchor(
        override val clientActionId: String,
        val taskId: String,
    ) : Action()

    @Serializable
    @SerialName("push_rest_of_today")
    data class PushRestOfToday(
        override val clientActionId: String,
        val date: LocalDate,
    ) : Action()

    /**
     * Undoes either the moves [moveIds], or everything moved by the push that
     * the same account sent with the client action id [pushActionId] (spec 005
     * AC-34). The second way needs no move ids, so a helper is not told about
     * the private tasks among them; it works only on the day that was pushed.
     */
    @Serializable
    @SerialName("undo_moves")
    data class UndoMoves(
        override val clientActionId: String,
        val moveIds: List<Long> = emptyList(),
        val pushActionId: String? = null,
    ) : Action() {
        init {
            require(moveIds.isEmpty() != (pushActionId == null)) { "Undo needs either moves or a push" }
        }
    }

    @Serializable
    @SerialName("replan_expired")
    data class ReplanExpired(
        override val clientActionId: String,
        val taskId: String,
        val repeatDate: LocalDate,
    ) : Action()

    /**
     * Re-plans one occurrence at once by the push rules, starting tomorrow, on
     * the first day with room or the waiting list (spec 003 AC-24 "Another
     * day", AC-47). Refused for Anchored tasks.
     */
    @Serializable
    @SerialName("postpone_to_another_day")
    data class PostponeToAnotherDay(
        override val clientActionId: String,
        val taskId: String,
        val repeatDate: LocalDate,
    ) : Action()

    /**
     * Changes one time of a task, "only this time" (spec 003 AC-48): the
     * fields given replace the series' values for the occurrence of [taskId]
     * on [repeatDate]; a null field means "same as the series". Each edit
     * states the whole set of changes for that time, so it replaces any
     * earlier one, and one with every field null makes the time the same as
     * the series again. Limits as for `AddTask`; the duration must be more
     * than zero. Allowed for any status and also for a task that does not
     * repeat (harmless: it then simply changes that one time).
     */
    @Serializable
    @SerialName("edit_occurrence")
    data class EditOccurrence(
        override val clientActionId: String,
        val taskId: String,
        val repeatDate: LocalDate,
        val title: String? = null,
        val energy: Int? = null,
        val durationMinutes: Int? = null,
        val note: String? = null,
        val ownReminder: LocalTime? = null,
    ) : Action() {
        /** The changes as they are kept on the occurrence; null when every field is empty. */
        val overrides: OccurrenceOverridesDto?
            get() =
                OccurrenceOverridesDto(title, energy, durationMinutes, note, ownReminder)
                    .takeUnless { it == OccurrenceOverridesDto() }
    }

    @Serializable
    @SerialName("update_plan_settings")
    data class UpdatePlanSettings(
        override val clientActionId: String,
        val settings: PlanSettingsDto,
    ) : Action()

    /**
     * Replaces the account's view settings with [settings] (spec 003 AC-49).
     * Names no task and does not touch the plan, so it needs no plan settings.
     */
    @Serializable
    @SerialName("update_view_settings")
    data class UpdateViewSettings(
        override val clientActionId: String,
        val settings: ViewSettingsDto,
    ) : Action()

    /**
     * Replaces the account's reminder settings and follow-up level with
     * [settings] (spec 004 AC-3). Names no task and does not touch the plan.
     */
    @Serializable
    @SerialName("update_reminder_settings")
    data class UpdateReminderSettings(
        override val clientActionId: String,
        val settings: ReminderSettingsDto,
    ) : Action()

    /**
     * Records the user's [answer] to a check-in question, or its dismissal
     * when [answer] is null (spec 004 AC-17 to AC-20). Kept once per account,
     * kind, task and day. From the user it never changes the plan. A helper's
     * answer to `KEEPS_SLIDING` is also carried out (spec 005 AC-39): with
     * `SMALLER` the task becomes [smaller], which no other answer may have.
     */
    @Serializable
    @SerialName("answer_check_in")
    data class AnswerCheckIn(
        override val clientActionId: String,
        val kind: CheckInKind,
        val taskId: String? = null,
        val date: LocalDate,
        val answer: CheckInAnswer? = null,
        @OptIn(ExperimentalSerializationApi::class)
        @EncodeDefault(EncodeDefault.Mode.NEVER)
        val smaller: SmallerTaskDto? = null,
    ) : Action()

    /**
     * Sets ([done] true) or clears one subtask's done mark for the occurrence
     * of [taskId] on [repeatDate] (spec 006 AC-3). It never marks the main task.
     */
    @Serializable
    @SerialName("mark_subtask")
    data class MarkSubtask(
        override val clientActionId: String,
        val taskId: String,
        val repeatDate: LocalDate,
        val subtaskId: String,
        val done: Boolean,
    ) : Action()
}

/** The outcome of one action (AC-16). */
@Serializable
sealed class ActionResult {
    abstract val clientActionId: String

    @Serializable
    @SerialName("applied")
    data class Applied(
        override val clientActionId: String,
    ) : ActionResult()

    @Serializable
    @SerialName("rejected")
    data class Rejected(
        override val clientActionId: String,
        val reason: RejectReason,
    ) : ActionResult()

    /** The task waits for the user to approve or decline it (spec 005 AC-13); only a helper's `AddTask` gets it. */
    @Serializable
    @SerialName("proposed")
    data class Proposed(
        override val clientActionId: String,
    ) : ActionResult()
}

/** Why an action was rejected; the app turns the code into plain words (AC-16). */
enum class RejectReason {
    /** The task or occurrence does not exist (any more). */
    TASK_NOT_FOUND,

    /** The action would move an Anchored task. */
    ANCHORED,

    /** The occurrence is older than the late-marking limit. */
    TOO_LATE,

    /** The action does not apply to the task in its current state. */
    NOT_APPLICABLE,

    /** The user has not let their helper do this (spec 005 AC-29); only a helper gets it. */
    NOT_ALLOWED,
}
