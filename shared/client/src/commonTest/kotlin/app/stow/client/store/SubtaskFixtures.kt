package app.stow.client.store

import app.stow.api.OccurrenceDto
import app.stow.api.RepeatRuleDto
import app.stow.api.SubtaskDto
import app.stow.api.TaskDto
import app.stow.client.store.StoreFixtures.MONDAY
import app.stow.client.store.StoreFixtures.occurrence
import app.stow.client.store.StoreFixtures.task
import app.stow.domain.OccurrenceStatus
import kotlinx.datetime.LocalDate

/**
 * Subtask data for the spec 006 client tests: laundry broken into three
 * steps, repeating every day, in the week of Monday 14 December 2026.
 */
object SubtaskFixtures {
    val SORT = SubtaskDto(id = "sub-sort", title = "Sortér tøjet")
    val FILL = SubtaskDto(id = "sub-fill", title = "Fyld maskinen")
    val HANG = SubtaskDto(id = "sub-hang", title = "Hæng tøjet op")

    /** Daily laundry with the three steps, in the order sort, fill, hang. */
    val laundry: TaskDto =
        task("task-laundry", title = "Vasketøj").copy(
            repeat = RepeatRuleDto.Daily,
            subtasks = listOf(SORT, FILL, HANG),
        )

    /** A one-off task without subtasks. */
    val shopping: TaskDto = task("task-shopping", title = "Indkøb")

    /** The laundry occurrence of [date] with [done] ticked. */
    fun laundryOn(
        date: LocalDate,
        vararg done: SubtaskDto,
        status: OccurrenceStatus = OccurrenceStatus.PLANNED,
    ): OccurrenceDto =
        occurrence("occ-laundry-$date", "task-laundry", date = date, status = status)
            .copy(subtasksDone = done.map { it.id })

    /** The shopping occurrence on Monday. */
    val shoppingMonday: OccurrenceDto = occurrence("occ-shopping-mon", "task-shopping", date = MONDAY)
}
