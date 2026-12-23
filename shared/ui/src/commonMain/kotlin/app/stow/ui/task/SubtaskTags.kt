package app.stow.ui.task

/** Test tags of the subtask tick list, the done question and the progress bar (spec 006); never shown. */
object SubtaskTags {
    const val LIST = "subtask-list"
    const val DONE_QUESTION = "subtask-done-question"
    const val DONE_YES = "subtask-done-yes"
    const val DONE_NOT_YET = "subtask-done-not-yet"

    /** The tick of the subtask [subtaskId]. */
    fun tick(subtaskId: String): String = "subtask-tick-$subtaskId"

    /** The progress bar of the occurrence [occurrenceId] in Today or Week. */
    fun progress(occurrenceId: String): String = "subtask-progress-$occurrenceId"
}
