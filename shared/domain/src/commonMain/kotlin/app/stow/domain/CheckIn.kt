package app.stow.domain

import kotlinx.datetime.LocalDate

/** An answer to a check-in question (spec 004 AC-17 to AC-19). Each belongs to exactly one [CheckInKind]. */
enum class CheckInAnswer { YES, NO, KEEP, SMALLER, LET_GO, LIGHTER, AS_PLANNED, HEAVIER }

/**
 * The check-in questions the app asks (spec 004 AC-17 to AC-19): whether the
 * user went to a missed appointment, what to do with a task that keeps
 * sliding, and how the day felt. [answers] are the answers the question
 * allows; [taskBound] is true when the question is about one task.
 */
enum class CheckInKind(
    val answers: Set<CheckInAnswer>,
    val taskBound: Boolean,
) {
    APPOINTMENT(setOf(CheckInAnswer.YES, CheckInAnswer.NO), taskBound = true),
    KEEPS_SLIDING(setOf(CheckInAnswer.KEEP, CheckInAnswer.SMALLER, CheckInAnswer.LET_GO), taskBound = true),
    DAY_FEELING(setOf(CheckInAnswer.LIGHTER, CheckInAnswer.AS_PLANNED, CheckInAnswer.HEAVIER), taskBound = false),
    ;

    /** Whether a check-in of this kind may name a task or not ([hasTask]) and have [answer] (null = dismissed). */
    fun fits(
        hasTask: Boolean,
        answer: CheckInAnswer?,
    ): Boolean = hasTask == taskBound && (answer == null || answer in answers)
}

/**
 * An answered or dismissed check-in (spec 004 AC-17 to AC-20) for the day
 * [date]. [taskId] is set exactly when the kind is about a task; a null
 * [answer] means the user dismissed the question. Holds only ids, a date and
 * enums, never task text.
 */
data class CheckIn(
    val kind: CheckInKind,
    val taskId: TaskId?,
    val date: LocalDate,
    val answer: CheckInAnswer?,
) {
    init {
        require(kind.fits(taskId != null, answer)) { "answer or task id does not fit the check-in kind" }
    }

    /** True when the question was dismissed without an answer (AC-20). */
    val dismissed: Boolean get() = answer == null
}
