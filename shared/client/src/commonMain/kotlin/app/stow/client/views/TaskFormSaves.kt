package app.stow.client.views

import app.stow.api.Action
import app.stow.api.OccurrenceOverridesDto
import app.stow.api.TaskDto
import app.stow.api.toDomain
import app.stow.api.toDto
import app.stow.api.toUserSettings
import app.stow.client.sync.ShownPlan
import app.stow.domain.Energy
import app.stow.domain.PreferredTime
import app.stow.domain.Task
import app.stow.domain.TaskId
import app.stow.domain.TimeMode
import app.stow.domain.TimesOfDay
import kotlin.time.Duration.Companion.minutes

/**
 * The actions a valid [TaskForm] sends, per scope (AC-36, AC-37, AC-48).
 * Every action has `clientActionId = ""`; the queue gives the real id.
 * A form for a task or time no longer in the plan sends nothing.
 */
internal object TaskFormSaves {
    /** `AddTask` with the task as `Task.create` makes it from the form. */
    fun add(
        form: TaskForm,
        plan: ShownPlan,
    ): FormSave {
        val task =
            Task.create(
                id = TaskId(form.taskId),
                title = form.savedTitle,
                date = requireNotNull(form.day),
                type = form.type,
                timeMode = form.timeMode,
                time = form.time,
                preferredTime = form.preferredTime,
                duration = form.durationMinutes.minutes,
                anchored = form.anchored,
                priority = form.priority,
                energy = Energy(form.energy),
                restAfter = form.restAfterMinutes.minutes,
                repeat = form.repeat.toDomain(),
                cancelNearNextRepeat = form.cancelNearNextRepeat.toDomain(),
                doneBy = form.doneBy,
                autoMoveOff = form.autoMoveOff,
                private = form.private,
                note = form.savedNote,
                timesOfDay = timesOfDay(plan),
                remindBefore = form.remindBefore,
                ownReminder = form.savedOwnReminder,
                alertHelperAfter = form.savedAlertAfterMinutes?.minutes,
                ifNotDone = form.ifNotDone,
            )
        val dto = task.toDto().copy(pictogram = form.pictogram, subtasks = form.subtasks)
        return FormSave.Send(listOf(Action.AddTask("", dto)))
    }

    /** `EditTask` with the form's fields over the task's; nothing when nothing changed. */
    fun series(
        form: TaskForm,
        plan: ShownPlan,
    ): FormSave {
        val task = plan.tasks.find { it.id == form.taskId } ?: return FormSave.Send(emptyList())
        val time = form.time.takeIf { form.timeMode == TimeMode.FIXED_TIME }
        val edited =
            task.copy(
                title = form.savedTitle,
                date = requireNotNull(form.day),
                type = form.type,
                timeMode = form.timeMode,
                time = time,
                preferredTime = form.preferredTime ?: time?.let(timesOfDay(plan)::nearest) ?: PreferredTime.ANY,
                durationMinutes = form.durationMinutes,
                anchored = form.anchored,
                priority = form.priority,
                energy = form.energy,
                restAfterMinutes = form.restAfterMinutes,
                repeat = form.repeat,
                cancelNearNextRepeat = form.cancelNearNextRepeat,
                doneBy = form.doneBy,
                autoMoveOff = form.autoMoveOff,
                private = form.private,
                note = form.savedNote,
                pictogram = form.pictogram,
                subtasks = form.subtasks,
                remindBefore = form.remindBefore,
                ownReminder = form.savedOwnReminder,
                alertHelperAfterMinutes = form.savedAlertAfterMinutes,
                ifNotDone = form.ifNotDone,
            )
        val actions = if (edited == task) emptyList() else listOf(Action.EditTask("", edited))
        return FormSave.Send(actions)
    }

    /**
     * "Only this time": `EditOccurrence` when the changes for this time
     * differ from the ones it has (each field equal to the series sent as
     * null), then `MoveByHand` when the day or time changed. An Anchored
     * task is never moved without asking to unanchor it first. Changed
     * subtasks go to the whole task as `EditTask` with only them changed,
     * never as a change for this time (spec 006 AC-8).
     */
    fun once(
        form: TaskForm,
        plan: ShownPlan,
    ): FormSave {
        val task = plan.tasks.find { it.id == form.taskId }
        val occurrence = plan.occurrences.find { it.taskId == form.taskId && it.repeatDate == form.repeatDate }
        if (task == null || occurrence == null) return FormSave.Send(emptyList())
        val overrides = overridesOf(form, task)
        val edit =
            if (overrides == (occurrence.overrides ?: OccurrenceOverridesDto())) {
                null
            } else {
                Action.EditOccurrence(
                    clientActionId = "",
                    taskId = task.id,
                    repeatDate = occurrence.repeatDate,
                    title = overrides.title,
                    energy = overrides.energy,
                    durationMinutes = overrides.durationMinutes,
                    note = overrides.note,
                    ownReminder = overrides.ownReminder,
                )
            }
        val subtasks =
            Action
                .EditTask("", task.copy(subtasks = form.subtasks))
                .takeIf { form.subtasks != task.subtasks }
        val day = requireNotNull(form.day)
        val move =
            Action
                .MoveByHand("", task.id, occurrence.repeatDate, day, form.time)
                .takeIf { day != occurrence.date || form.time != occurrence.time }
        return if (move != null && task.anchored) {
            FormSave.AskUnanchor(task.id, occurrence.overrides?.title ?: task.title, edit, move, subtasks)
        } else {
            FormSave.Send(listOfNotNull(edit, subtasks, move))
        }
    }

    /** The form's values for this time, each null where it equals the series ("same as the series"). */
    private fun overridesOf(
        form: TaskForm,
        task: TaskDto,
    ): OccurrenceOverridesDto =
        OccurrenceOverridesDto(
            title = form.savedTitle.takeIf { it != task.title },
            energy = form.energy.takeIf { it != task.energy },
            durationMinutes = form.durationMinutes.takeIf { it != task.durationMinutes },
            note = form.savedNote.takeIf { it != task.note },
            ownReminder = form.savedOwnReminder.takeIf { it != task.ownReminder },
        )

    /** The own reminder as saved: only on a task open for the day (the domain refuses it with a fixed time). */
    private val TaskForm.savedOwnReminder get() = ownReminder.takeIf { timeMode == TimeMode.OPEN_FOR_DAY }

    /** The wait as saved: only on a task with a fixed time, as another has no time to be late for (spec 005 AC-42). */
    private val TaskForm.savedAlertAfterMinutes
        get() = alertHelperAfterMinutes.takeIf { timeMode == TimeMode.FIXED_TIME }

    private fun timesOfDay(plan: ShownPlan): TimesOfDay =
        try {
            plan.settings?.toUserSettings()?.timesOfDay ?: TimesOfDay.DEFAULT
        } catch (ignored: IllegalArgumentException) {
            TimesOfDay.DEFAULT
        }
}
