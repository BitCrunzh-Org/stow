package app.stow.domain

/**
 * One small step of a task (spec 006 AC-1; *Tasks* "Subtasks"). It has a
 * stable [id], so done marks name exactly one subtask, and a [title] of 1 to
 * [MAX_TITLE_LENGTH] characters counted after trimming. Trimming itself is
 * done where a title enters the system. A subtask has no time, day or
 * reminder of its own. Its title is task content: never log it.
 */
data class Subtask(
    val id: String,
    val title: String,
) {
    init {
        require(id.isNotBlank()) { "A subtask needs an id" }
        require(title.trim().length in 1..MAX_TITLE_LENGTH) {
            "A subtask title is 1 to $MAX_TITLE_LENGTH characters"
        }
    }

    companion object {
        /** The longest subtask title, trimmed (spec 006 AC-1). */
        const val MAX_TITLE_LENGTH = 80

        /** The most subtasks one task can have (spec 006 AC-1). */
        const val MAX_PER_TASK = 20
    }
}
