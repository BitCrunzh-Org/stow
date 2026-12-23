package app.stow.ui.task

import app.stow.api.SubtaskDto
import app.stow.client.views.TaskForm
import app.stow.domain.Subtask
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/** The "Delopgaver" section's changes (spec 006 AC-8); part of [TaskFormFields]. */
interface SubtaskFields {
    /** The text in the "Tilføj delopgave" field. */
    fun newSubtaskText(text: String)

    /** Adds the field's text, trimmed, at the end with a fresh id; nothing when it is not a valid title or full. */
    fun addSubtask()

    /** The subtask [id] gets [title], trimmed, and keeps its id; a blank or too long title is not taken. */
    fun renameSubtask(
        id: String,
        title: String,
    )

    fun removeSubtask(id: String)
}

/** The subtask changes of the open form onto [core]; nothing happens while no form is open. */
internal class SubtaskEdits(
    private val core: FormCore,
) : SubtaskFields {
    override fun newSubtaskText(text: String) {
        if (core.shown.value.form != null) core.shown.value = core.shown.value.copy(newSubtaskText = text)
    }

    override fun addSubtask() {
        val form = core.shown.value.form ?: return
        val added = form.withPendingSubtask(core.shown.value.newSubtaskText)
        if (added === form) return
        core.update(added)
        core.shown.value = core.shown.value.copy(newSubtaskText = "")
    }

    override fun renameSubtask(
        id: String,
        title: String,
    ) {
        val form = core.shown.value.form ?: return
        val trimmed = title.trim()
        if (!fits(trimmed) || form.subtasks.none { it.id == id }) return
        core.update(form.copy(subtasks = form.subtasks.map { if (it.id == id) SubtaskDto(id, trimmed) else it }))
    }

    override fun removeSubtask(id: String) {
        val form = core.shown.value.form ?: return
        if (form.subtasks.any { it.id == id }) core.update(form.copy(subtasks = form.subtasks.filter { it.id != id }))
    }
}

/**
 * This form with [text], trimmed, added as its last subtask with a fresh id; this same form when [text] is not
 * a valid subtask title or the task already has the most subtasks (spec 006 AC-1, AC-8).
 */
internal fun TaskForm.withPendingSubtask(text: String): TaskForm {
    val title = text.trim()
    if (!fits(title) || subtasks.size >= Subtask.MAX_PER_TASK) return this
    return copy(subtasks = subtasks + SubtaskDto(freshId(this), title))
}

private fun fits(title: String): Boolean = title.length in 1..Subtask.MAX_TITLE_LENGTH

/** A random id no subtask of [form] has. */
@OptIn(ExperimentalUuidApi::class)
private fun freshId(form: TaskForm): String =
    generateSequence { Uuid.random().toString() }.first { id -> form.subtasks.none { it.id == id } }
