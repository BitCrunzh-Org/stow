package app.stow.ui.task

import app.stow.api.Action
import app.stow.client.sync.ShownPlan
import app.stow.client.sync.subtasks
import app.stow.client.sync.subtasksDone
import app.stow.client.views.SubtaskProgress
import app.stow.client.views.TodayRow
import app.stow.client.views.ViewPrefs
import app.stow.domain.Now
import app.stow.domain.OccurrenceStatus
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.minus

/** One subtask as a tick list shows it (spec 006 AC-9): its [title] and whether it is ticked ([done]). */
data class SubtaskTick(
    val id: String,
    val title: String,
    val done: Boolean,
)

/** What a tick list and the "Er hele opgaven færdig?" question report (spec 006 AC-9, AC-11). */
interface SubtaskActions {
    fun tickSubtask(subtaskId: String)

    fun answerDone(done: Boolean)
}

/**
 * The rules of ticking a subtask on the phone (spec 006 AC-3, AC-9, AC-11), shared by the task sheet and Next.
 * Pure: everything is read from the shown plan passed in.
 */
internal object SubtaskTicking {
    /** [row]'s subtasks in the task's order with their ticks as [plan] shows them; empty without a plan. */
    fun ticksOf(
        plan: ShownPlan?,
        row: TodayRow,
    ): List<SubtaskTick> {
        if (plan == null) return emptyList()
        val done = plan.subtasksDone(row.taskId, row.repeatDate)
        return plan.subtasks(row.taskId).map { SubtaskTick(it.id, it.title, it.id in done) }
    }

    /**
     * The `MarkSubtask` a tap on [subtaskId] of [row] sends: the opposite of the tick [plan] shows. Null (send
     * nothing) when the task has no such subtask, or the occurrence is not Planned and not Missed within the
     * late-marking limit, as the server and `LocalApply` refuse it then (AC-3).
     */
    fun markFor(
        plan: ShownPlan?,
        now: Now,
        row: TodayRow,
        subtaskId: String,
    ): Action.MarkSubtask? {
        if (plan == null || !canTick(plan, now, row, subtaskId)) return null
        val ticked = subtaskId in plan.subtasksDone(row.taskId, row.repeatDate)
        return Action.MarkSubtask("", row.taskId, row.repeatDate, subtaskId, !ticked)
    }

    private fun canTick(
        plan: ShownPlan,
        now: Now,
        row: TodayRow,
        subtaskId: String,
    ): Boolean {
        val known = plan.subtasks(row.taskId).any { it.id == subtaskId }
        val occurrence = plan.occurrences.firstOrNull { it.taskId == row.taskId && it.repeatDate == row.repeatDate }
        val lateMarkingDays = plan.settings?.lateMarkingDays
        if (!known || occurrence == null || lateMarkingDays == null) return false
        val oldest = now.date.minus(lateMarkingDays, DateTimeUnit.DAY)
        return occurrence.status == OccurrenceStatus.PLANNED ||
            (occurrence.status == OccurrenceStatus.MISSED && occurrence.date >= oldest)
    }

    /**
     * Whether the user's own [sent] tick asks "Er hele opgaven færdig?" (AC-11): it ticked, the occurrence is
     * Planned and every subtask is ticked in [plan], the shown plan after the tick.
     */
    fun asksDone(
        plan: ShownPlan?,
        sent: Action.MarkSubtask,
    ): Boolean {
        if (plan == null || !sent.done) return false
        val occurrence = plan.occurrences.firstOrNull { it.taskId == sent.taskId && it.repeatDate == sent.repeatDate }
        val planned = occurrence?.status == OccurrenceStatus.PLANNED
        return planned && SubtaskProgress.of(plan, sent.taskId, sent.repeatDate)?.allDone == true
    }

    /**
     * The progress of each occurrence in [plan] whose task has subtasks, by occurrence id (AC-12); empty while
     * "Vis fremskridt for delopgaver" is off.
     */
    fun progressOf(plan: ShownPlan?): Map<String, SubtaskProgress> {
        if (plan == null || !ViewPrefs.showsSubtaskProgress(plan.viewSettings)) return emptyMap()
        return plan.occurrences
            .mapNotNull { occurrence ->
                SubtaskProgress.of(plan, occurrence.taskId, occurrence.repeatDate)?.let { occurrence.id to it }
            }.toMap()
    }
}
