package app.stow.planner

import app.stow.domain.DayLimit
import app.stow.domain.OccurrenceStatus
import kotlinx.datetime.LocalDate

/** How full a day is (AC-8). */
enum class LoadLevel { ROOM_LEFT, FULL, OVER }

/** A day's [energy] points, number of tasks ([count]) and resulting [level] (AC-7, AC-8). */
data class DayLoad(
    val energy: Int,
    val count: Int,
    val level: LoadLevel,
)

/** "Full" starts at 80 % of a limit, written as a fraction to stay in whole numbers. */
private const val FULL_NUMERATOR = 4
private const val FULL_DENOMINATOR = 5

/**
 * The load on [date]: the energy and number of all Planned occurrences on it,
 * Anchored included, each with the energy changed for that one time if any
 * (spec 003 AC-48), plus the energy (not the count) of busy time that takes
 * place that day and is not paused (AC-7).
 */
internal fun dayLoad(
    input: PlanInput,
    date: LocalDate,
): DayLoad {
    val tasksById = input.tasks.associateBy { it.id }
    val planned = input.occurrences.filter { it.date == date && it.status == OccurrenceStatus.PLANNED }
    val taskEnergy =
        planned.sumOf { occurrence ->
            val task = tasksById[occurrence.taskId] ?: error("No task for occurrence ${occurrence.taskId.value}")
            task.forOccurrence(occurrence).energy.value
        }
    val busyEnergy = input.busy.filter { it.isOn(date) }.sumOf { it.energy }
    val energy = taskEnergy + busyEnergy
    val count = planned.size
    return DayLoad(energy, count, levelOf(energy, count, input.limits.on(date.dayOfWeek)))
}

/**
 * Room left when both values are under 80 % of their limits, full from 80 % up
 * to and including 100 % of either, over above either limit (AC-8).
 */
internal fun levelOf(
    energy: Int,
    count: Int,
    limit: DayLimit,
): LoadLevel =
    when {
        energy > limit.energy || count > limit.tasks -> LoadLevel.OVER
        reachesFull(energy, limit.energy) || reachesFull(count, limit.tasks) -> LoadLevel.FULL
        else -> LoadLevel.ROOM_LEFT
    }

private fun reachesFull(
    value: Int,
    limit: Int,
): Boolean = value * FULL_DENOMINATOR >= limit * FULL_NUMERATOR
