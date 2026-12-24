package app.stow.server.helper

import app.stow.api.Action
import app.stow.api.CheckInDto
import app.stow.api.OccurrenceDto
import app.stow.api.OccurrenceOverridesDto
import app.stow.api.RepeatRuleDto
import app.stow.api.SmallerTaskDto
import app.stow.api.TaskDto
import app.stow.domain.CheckInAnswer
import app.stow.domain.CheckInKind
import app.stow.domain.FollowUpLevel
import app.stow.domain.OccurrenceStatus
import app.stow.domain.TimeMode
import app.stow.server.store.CheckInRows
import app.stow.server.store.PlanSettingsRows
import app.stow.server.store.ReminderSettingsRows
import app.stow.server.store.SignalRows
import app.stow.server.store.SlidingSignal
import kotlinx.datetime.LocalDate

/**
 * Which tasks of a user keep sliding, and which of them the helper is to be
 * asked about (spec 005 AC-39). The plan a helper gets and the check of their
 * answer both ask here, so they cannot differ.
 */
internal class SlidingQuestions(
    signals: List<SlidingSignal>,
    checkIns: List<CheckInDto>,
    private val followUp: FollowUpLevel,
    private val askAfterMoves: Int,
    private val today: LocalDate,
) {
    /** The latest signal of each task, as [signals] are oldest first. */
    private val latest = signals.associateBy { it.taskId }

    private val answered =
        checkIns
            .filter { it.kind == CheckInKind.KEEPS_SLIDING }
            .map { it.taskId to it.date }
            .toSet()

    /** Whether [occurrence] keeps sliding and nobody has answered or dismissed that of its task (AC-23). */
    fun slides(occurrence: OccurrenceDto): Boolean {
        val signal = latest[occurrence.taskId]
        val isAnswered = signal != null && (signal.taskId to signal.date) in answered
        return !isAnswered && occurrence.keepsSliding(askAfterMoves, today)
    }

    /**
     * The open question about a task with these [occurrences], or null. It is
     * open when the user's level is None and the time that the latest signal
     * is about still [slides].
     */
    fun openFor(occurrences: List<OccurrenceDto>): OpenSliding? {
        val signal = occurrences.firstOrNull()?.let { latest[it.taskId] }
        if (signal == null || followUp != FollowUpLevel.NONE) return null
        return timeOf(signal, occurrences)?.takeIf(::slides)?.let { OpenSliding(it, signal.date) }
    }

    /** A signal from before V23 does not say its time: it is the one on its day, else the next that slides. */
    private fun timeOf(
        signal: SlidingSignal,
        occurrences: List<OccurrenceDto>,
    ): OccurrenceDto? {
        if (signal.repeatDate != null) return occurrences.firstOrNull { it.repeatDate == signal.repeatDate }
        val onItsDay = occurrences.filter { it.date == signal.date && it.status != OccurrenceStatus.WAITING }
        return onItsDay.firstOrNull(::slides)
            ?: onItsDay.firstOrNull()
            ?: occurrences.filter(::slides).minByOrNull { it.date }
    }

    companion object {
        /** Those of [userId] as stored, on the user's [today]. Inside the caller's transaction. */
        fun of(
            userId: Long,
            today: LocalDate,
        ): SlidingQuestions =
            SlidingQuestions(
                signals = SignalRows.sliding(userId),
                checkIns = CheckInRows.all(userId),
                followUp = ReminderSettingsRows.get(userId).followUp,
                askAfterMoves = PlanSettingsRows.get(userId)?.askAfterMoves ?: 0,
                today = today,
            )
    }
}

/** An open question about [occurrence], answered under [date]. */
internal class OpenSliding(
    val occurrence: OccurrenceDto,
    val date: LocalDate,
) {
    /** Whether [answer] can be given: Make smaller says how, and does not raise the energy of [task] at that time. */
    fun takes(
        answer: Action.AnswerCheckIn,
        task: TaskDto,
    ): Boolean {
        val smaller = answer.smaller
        return when {
            answer.date != date -> false
            answer.answer != CheckInAnswer.SMALLER -> true
            else -> smaller != null && smaller.energy <= (occurrence.overrides?.energy ?: task.energy)
        }
    }

    /**
     * What an [answer] that this [takes] does to [task], null for nothing. It
     * is about this time only, and about the task itself when it is a one-off.
     */
    fun carryOut(
        answer: Action.AnswerCheckIn,
        task: TaskDto,
    ): Action? {
        val id = answer.clientActionId
        val oneOff = task.repeat == RepeatRuleDto.None
        return when (answer.answer) {
            CheckInAnswer.SMALLER -> answer.smaller?.let { makeSmaller(id, it, task, oneOff) }
            CheckInAnswer.LET_GO -> if (oneOff) Action.DeleteTask(id, task.id) else skip(id)
            else -> null
        }
    }

    private fun skip(id: String) = Action.MarkSkipped(id, occurrence.taskId, occurrence.repeatDate)

    /** A one-off with a title or energy of its own for its one time keeps them there, or the task's would not show. */
    private fun makeSmaller(
        id: String,
        smaller: SmallerTaskDto,
        task: TaskDto,
        oneOff: Boolean,
    ): Action {
        val own = occurrence.overrides ?: OccurrenceOverridesDto()
        if (oneOff && own.title == null && own.energy == null) {
            return Action.EditTask(id, task.copy(title = smaller.title, energy = smaller.energy))
        }
        return Action.EditOccurrence(
            clientActionId = id,
            taskId = task.id,
            repeatDate = occurrence.repeatDate,
            title = smaller.title,
            energy = smaller.energy,
            durationMinutes = own.durationMinutes,
            note = own.note,
            // One from before the task got a fixed time has no effect, and would be refused (spec 004 AC-2).
            ownReminder = own.ownReminder.takeIf { task.timeMode == TimeMode.OPEN_FOR_DAY },
        )
    }
}
