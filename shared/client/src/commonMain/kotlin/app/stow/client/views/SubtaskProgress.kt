package app.stow.client.views

import app.stow.client.sync.ShownPlan
import app.stow.client.sync.subtasks
import app.stow.client.sync.subtasksDone
import kotlinx.datetime.LocalDate

/**
 * How far one occurrence's subtasks are (spec 006 AC-12): [done] of [total]
 * ticked; fills the progress bar in Today and Week. Pure.
 */
data class SubtaskProgress(
    val done: Int,
    val total: Int,
) {
    /** The share of ticked subtasks, 0 to 1; 0 when there are none. */
    val fraction: Float get() = if (total == 0) 0f else done.toFloat() / total

    /** True when every subtask is ticked. */
    val allDone: Boolean get() = total > 0 && done == total

    companion object {
        /**
         * The progress of the occurrence of [taskId] with [repeatDate] in
         * [plan]; null when the task has no subtasks or there is no such task
         * or occurrence (no bar then). Only marks of subtasks still in the
         * task's list count.
         */
        fun of(
            plan: ShownPlan,
            taskId: String,
            repeatDate: LocalDate,
        ): SubtaskProgress? {
            val total = plan.subtasks(taskId).size
            val exists = plan.occurrences.any { it.taskId == taskId && it.repeatDate == repeatDate }
            val done = plan.subtasksDone(taskId, repeatDate).size
            return if (total == 0 || !exists) null else SubtaskProgress(done, total)
        }
    }
}
