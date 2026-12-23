package app.stow.ui.task

import app.stow.api.OccurrenceDto
import app.stow.api.SubtaskDto
import app.stow.api.TaskDto
import app.stow.client.store.ServerCopy
import app.stow.client.views.TodayRow
import app.stow.domain.Priority
import app.stow.ui.next.NextFixtures.TODAY
import app.stow.ui.next.NextFixtures.openTask
import kotlinx.datetime.LocalDate

/**
 * Subtasks for the spec 006 T-5 tests: laundry ("Vasketøj") broken into three steps, in this order:
 * "Sortere tøj" (`s1`), "Fylde maskinen" (`s2`) and "Hænge op" (`s3`). Occurrence ids are `occ-<name>`, task
 * ids `task-<name>`, as in the Next view fixtures (today is Tuesday 15 December 2026).
 */
object SubtaskFixtures {
    val SORT = SubtaskDto("s1", "Sortere tøj")
    val FILL = SubtaskDto("s2", "Fylde maskinen")
    val HANG = SubtaskDto("s3", "Hænge op")

    /** Laundry, open for the day, with its three steps. */
    val LAUNDRY: TaskDto = openTask("laundry", "Vasketøj").copy(subtasks = listOf(SORT, FILL, HANG))

    /** [this] occurrence with [ids] ticked. */
    fun OccurrenceDto.ticked(vararg ids: String): OccurrenceDto = copy(subtasksDone = ids.toList())

    /** [this] server copy with the occurrence [occurrenceId] changed by [change], as a sync pull brings it. */
    fun ServerCopy.withOccurrence(
        occurrenceId: String,
        change: (OccurrenceDto) -> OccurrenceDto,
    ): ServerCopy = copy(occurrences = occurrences.map { if (it.id == occurrenceId) change(it) else it })

    /** The row a view shows for [task]'s occurrence on [date] (also its repeat date). */
    fun rowOf(
        task: TaskDto,
        date: LocalDate = TODAY,
    ): TodayRow =
        TodayRow(
            "occ-" + task.id.removePrefix("task-"),
            task.id,
            date,
            date,
            task.time,
            task.title,
            task.energy,
            task.durationMinutes,
            task.note,
            Priority.NORMAL,
            task.anchored,
        )
}
