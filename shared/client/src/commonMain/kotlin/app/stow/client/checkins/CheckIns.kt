package app.stow.client.checkins

import app.stow.api.SignalKindDto
import app.stow.client.sync.ShownPlan
import app.stow.domain.CheckInKind
import app.stow.domain.FollowUpLevel
import app.stow.domain.OccurrenceStatus
import app.stow.domain.TaskType
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.daysUntil
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

/**
 * Which check-in questions are due (plan 004 "checkins/CheckIns.kt"; spec 004
 * AC-17 … AC-20): pure and deterministic, time passed in. A question that was
 * answered or dismissed, here or on another phone, is never asked again.
 */
object CheckIns {
    /** The questions to ask on [date] at the plan's follow-up level. */
    fun due(
        plan: ShownPlan,
        date: LocalDate,
        zone: TimeZone,
    ): List<CheckInQuestion> {
        val level = plan.reminders.followUp
        val days = CheckInDays(plan, zone)
        val all = appointments(plan, date, level, days) + keepsSliding(plan, level) + dayFeeling(date, level, days)
        return all.filterNot { plan.wasAsked(it.kind, it.taskId, it.date) }
    }

    /** The questions Today shows at [now]: those due on now's date that have no later notification. */
    fun shown(
        plan: ShownPlan,
        zone: TimeZone,
        now: Instant,
    ): List<CheckInQuestion> {
        val date = now.toLocalDateTime(zone).date
        return due(plan, date, zone).filter { it.notifyAt == null || it.notifyAt <= now }
    }

    /**
     * "Did you go to the appointment?" (AC-17): a Missed occurrence of an
     * Anchored appointment, from the day after up to the late-marking days;
     * a notification only on the morning after, at Light and Daily.
     */
    private fun appointments(
        plan: ShownPlan,
        date: LocalDate,
        level: FollowUpLevel,
        days: CheckInDays,
    ): List<CheckInQuestion> {
        val appointments =
            plan.tasks
                .filter { it.type == TaskType.APPOINTMENT && it.anchored }
                .map { it.id }
                .toSet()
        return plan.occurrences
            .filter { it.status == OccurrenceStatus.MISSED && it.taskId in appointments }
            .filter { it.date.daysUntil(date) in 1..days.lateMarkingDays }
            .map { occurrence ->
                val notifies = level != FollowUpLevel.NONE && occurrence.date.daysUntil(date) == 1
                CheckInQuestion(
                    kind = CheckInKind.APPOINTMENT,
                    taskId = occurrence.taskId,
                    date = occurrence.date,
                    occurrenceId = occurrence.id,
                    notifyAt = if (notifies) days.wakingStart(date) else null,
                )
            }
    }

    /** "This one keeps sliding" (AC-18): one per signal of a task still in the plan, Today only, never at None. */
    private fun keepsSliding(
        plan: ShownPlan,
        level: FollowUpLevel,
    ): List<CheckInQuestion> {
        if (level == FollowUpLevel.NONE) return emptyList()
        val taskIds = plan.tasks.map { it.id }.toSet()
        return plan.signals
            .filter { it.kind == SignalKindDto.KEEPS_SLIDING && it.taskId in taskIds }
            .map { signal ->
                val occurrence = plan.occurrences.firstOrNull { it.taskId == signal.taskId && it.date == signal.date }
                CheckInQuestion(
                    kind = CheckInKind.KEEPS_SLIDING,
                    taskId = signal.taskId,
                    date = signal.date,
                    occurrenceId = occurrence?.id,
                    notifyAt = null,
                )
            }
    }

    /** The end-of-day question (AC-19): Daily only, an hour before [date]'s waking hours end. */
    private fun dayFeeling(
        date: LocalDate,
        level: FollowUpLevel,
        days: CheckInDays,
    ): List<CheckInQuestion> {
        if (level != FollowUpLevel.DAILY) return emptyList()
        val question =
            CheckInQuestion(
                kind = CheckInKind.DAY_FEELING,
                taskId = null,
                date = date,
                occurrenceId = null,
                notifyAt = days.wakingEnd(date) - 1.hours,
            )
        return listOf(question)
    }
}
