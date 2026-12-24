// The helper's plan as the phone's task form reads it (slice 005 AC-27).
@file:Suppress("ktlint:standard:filename")

package app.stow.client.helper

import app.stow.api.OccurrenceDto
import app.stow.api.TaskDto
import app.stow.api.helper.HelperOccurrenceDto
import app.stow.api.helper.HelperPlan
import app.stow.api.helper.HelperTaskDto
import app.stow.client.sync.ShownPlan
import kotlinx.datetime.LocalDate

/**
 * The tasks and occurrences for the task form alone. What the form has no use for, such as which subtasks are
 * ticked, is empty.
 */
fun HelperPlan.forTaskForm(): ShownPlan =
    ShownPlan(
        tasks = tasks.map { it.forForm() },
        occurrences = occurrences.map { it.forForm() },
        moves = emptyList(),
        settings = null,
    )

/** The id in [forTaskForm] of an occurrence; the helper's plan names one by its task and repeat date. */
fun formOccurrenceId(
    taskId: String,
    repeatDate: LocalDate,
): String = "$taskId $repeatDate"

private fun HelperTaskDto.forForm() =
    TaskDto(
        id = id,
        title = title,
        date = date,
        type = type,
        timeMode = timeMode,
        time = time,
        preferredTime = preferredTime,
        durationMinutes = durationMinutes,
        anchored = anchored,
        priority = priority,
        energy = energy,
        restAfterMinutes = restAfterMinutes,
        repeat = repeat,
        cancelNearNextRepeat = cancelNearNextRepeat,
        doneBy = doneBy,
        autoMoveOff = autoMoveOff,
        alertHelperAfterMinutes = alertHelperAfterMinutes,
        ifNotDone = ifNotDone,
        private = false,
        note = note,
        remindBefore = remindBefore,
        ownReminder = ownReminder,
        pictogram = pictogram,
        subtasks = subtasks,
    )

internal fun HelperOccurrenceDto.forForm() =
    OccurrenceDto(
        id = formOccurrenceId(taskId, repeatDate),
        taskId = taskId,
        repeatDate = repeatDate,
        date = date,
        time = time,
        status = status,
        moveCount = 0,
        handPlaced = false,
        waitingSince = null,
        notMoved = notMoved,
        postponedTo = null,
        overrides = overrides,
    )
