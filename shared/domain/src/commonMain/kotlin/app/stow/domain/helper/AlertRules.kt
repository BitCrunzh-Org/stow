package app.stow.domain.helper

import app.stow.domain.CheckInAnswer
import app.stow.domain.CheckInKind
import app.stow.domain.FollowUpLevel
import app.stow.domain.IfNotDone
import app.stow.domain.OccurrenceStatus
import kotlinx.datetime.atTime
import kotlinx.datetime.toInstant
import kotlin.time.Instant

/**
 * Which alerts a plan change, an answer or the time gives the helper, and which
 * no longer hold (spec 005 AC-35, AC-36).
 *
 * New alerts, for shared tasks and a helper who may get alerts now:
 * - **Late** comes in the first look after the wait ended, if the helper could
 *   get alerts at that moment too. A wait that ended before the last look gives
 *   nothing, so neither a pause nor old unmarked tasks give a flood later. It
 *   comes once for each day and time an occurrence has. One whose mark as done
 *   was taken back after its wait is late from then on, and that gives a new
 *   alert unless one is still open (spec 003 AC-39a).
 * - The other four come from what just happened, and only if it is still so in
 *   the plan given. Not done comes once for each occurrence and Keeps sliding
 *   once for each task; the other two can come again after the first closed.
 *
 * An open alert closes when what its text says is no longer so, whatever the
 * helper's access is. A changed setting does not close it. Nor does making the
 * task private: whoever sends alerts to the helper must leave out those of
 * private tasks, and they are back when the task is shared again (AC-19).
 */
object AlertRules {
    fun look(input: AlertInput): AlertResult {
        val ends = AlertEnds(input)
        val closed =
            input.alerts.filter { it.open }.mapNotNull { alert ->
                ends.endOf(alert.facts)?.let { AlertClosing(alert, it, input.now) }
            }
        val new = NewAlerts(input, ends)
        return AlertResult(opened = new.opened(closed), closed = closed, nextLook = new.nextLook())
    }
}

/** The alerts that a look at [input] gives, and when the next one is due. */
private class NewAlerts(
    private val input: AlertInput,
    private val ends: AlertEnds,
) {
    private val tasks = input.tasks.associateBy { it.id }
    private val permissions = input.access?.effective(input.now).orEmpty()

    fun opened(closed: List<AlertClosing>): List<AlertFacts> {
        if (Permission.GET_ALERTS !in permissions) return emptyList()
        val closing = closed.map { it.alert }.toSet()
        val stillOpen = input.alerts.filter { it.open && it !in closing }.map { it.facts }
        val everMade = input.alerts.map { it.facts }
        val lateAgain = late { it.byTakingBack }
        return (late { !it.byTakingBack } + lateAgain + notDone() + fromEvents())
            .filter { tasks[it.taskId]?.private == false && ends.endOf(it) == null }
            .distinctBy { it.onceFor() }
            .filterNot { new ->
                val earlier = if (new.kind.comesAgain() || new in lateAgain) stillOpen else everMade
                earlier.any { it.onceFor() == new.onceFor() }
            }
    }

    /** The occurrences that became late since the last look, of those whose wait ended as [which] says. */
    private fun late(which: (WaitEnd) -> Boolean): List<AlertFacts> =
        input.occurrences.mapNotNull { at ->
            val occurrence = at.occurrence
            waitEnd(at)
                ?.takeIf(which)
                ?.takeIf { it.at > input.lookedAt && it.at <= input.now && getsAlertsAt(it.at) }
                ?.let { AlertFacts(AlertKind.LATE, occurrence.taskId, at.repeatDate, occurrence.date, occurrence.time) }
        }

    private fun getsAlertsAt(moment: Instant): Boolean {
        val atThatTime = input.access?.effective(moment).orEmpty()
        return Permission.GET_ALERTS in atThatTime
    }

    /** An answer names the day the occurrence was on, which need not be its repeat date. */
    private fun notDone(): List<AlertFacts> =
        input.answers
            .filter { it.kind == CheckInKind.APPOINTMENT && it.answer == CheckInAnswer.NO }
            .filter { tasks[it.taskId]?.ifNotDone == IfNotDone.TELL_HELPER }
            .flatMap { answer ->
                input.occurrences
                    .filter { it.occurrence.taskId == answer.taskId && it.occurrence.date == answer.date }
                    .map { AlertFacts(AlertKind.NOT_DONE, it.occurrence.taskId, it.repeatDate, date = answer.date) }
            }

    private fun fromEvents(): List<AlertFacts> =
        input.events.mapNotNull { event ->
            val facts = AlertFacts(event.kind, event.taskId, event.repeatDate)
            when (event.kind) {
                AlertKind.WAITING -> {
                    facts
                }

                AlertKind.DONE_BY_AT_RISK -> {
                    tasks[event.taskId]?.doneBy?.let { facts.copy(date = it, doneBy = it) }
                }

                AlertKind.KEEPS_SLIDING -> {
                    facts.takeIf { helperIsAskedAboutSliding() }
                }

                // AlertEvent refuses these two.
                AlertKind.LATE, AlertKind.NOT_DONE -> {
                    null
                }
            }
        }

    /** At the other follow-up levels the user is asked. */
    private fun helperIsAskedAboutSliding(): Boolean {
        val userIsNotAsked = input.followUp == FollowUpLevel.NONE
        return userIsNotAsked && Permission.ANSWER_SLIDING in permissions
    }

    /**
     * The next end of a wait. Private tasks and pauses count too: that look gives
     * nothing, but it puts the moment behind us, so the alert does not come later.
     */
    fun nextLook(): Instant? =
        if (input.access == null) {
            null
        } else {
            input.occurrences
                .mapNotNull { waitEnd(it)?.at }
                .filter { it > input.now }
                .minOrNull()
        }

    /** When an occurrence is late, and whether that is because its mark as done was taken back then. */
    private class WaitEnd(
        val at: Instant,
        val byTakingBack: Boolean,
    )

    /**
     * When this occurrence is late if still not marked: when its wait has ended
     * and its mark is off, whichever comes last. A postponed reminder does not count.
     */
    private fun waitEnd(at: AlertOccurrence): WaitEnd? {
        val occurrence = at.occurrence
        val task = tasks[occurrence.taskId]
        val wait = task?.alertHelperAfter
        val time = task?.fixedTimeOf(occurrence)
        return if (wait == null || time == null || occurrence.status !in NOT_MARKED) {
            null
        } else {
            val end = occurrence.date.atTime(time).toInstant(input.zone) + wait
            val takenBack = occurrence.takenBackAt?.toInstant(input.zone)
            if (takenBack != null && takenBack > end) WaitEnd(takenBack, true) else WaitEnd(end, false)
        }
    }

    /** These two can come again when it happens again, but not while the first is open. */
    private fun AlertKind.comesAgain(): Boolean = this == AlertKind.WAITING || this == AlertKind.DONE_BY_AT_RISK

    /** What an alert comes once for: two with the same value are the same alert. */
    private fun AlertFacts.onceFor(): List<Any?> =
        when (kind) {
            AlertKind.LATE -> listOf(kind, taskId, repeatDate, date, time)
            AlertKind.NOT_DONE, AlertKind.WAITING, AlertKind.DONE_BY_AT_RISK -> listOf(kind, taskId, repeatDate)
            AlertKind.KEEPS_SLIDING -> listOf(kind, taskId)
        }

    private companion object {
        /** A waiting task has no time, so it is not late. */
        val NOT_MARKED =
            setOf(
                OccurrenceStatus.PLANNED,
                OccurrenceStatus.MOVED,
                OccurrenceStatus.MISSED,
                OccurrenceStatus.EXPIRED,
            )
    }
}
