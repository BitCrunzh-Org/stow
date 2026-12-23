package app.stow.api

import app.stow.domain.Subtask
import kotlinx.serialization.Serializable

/**
 * One subtask on the wire (spec 006 AC-1, AC-2). The checks run when it is
 * read, so a batch with a blank id or a title whose trimmed length is not 1
 * to [Subtask.MAX_TITLE_LENGTH] fails decoding and the server answers 400
 * `invalid_actions` with nothing applied. The title is task content: never
 * log it.
 */
@Serializable
data class SubtaskDto(
    val id: String,
    val title: String,
) {
    init {
        require(id.isNotBlank()) { "A subtask needs an id" }
        require(title.trim().length in 1..Subtask.MAX_TITLE_LENGTH) {
            "A subtask title is 1 to ${Subtask.MAX_TITLE_LENGTH} characters"
        }
    }
}

fun Subtask.toDto(): SubtaskDto = SubtaskDto(id = id, title = title)

/** The domain subtask, with its title trimmed (spec 006 AC-1). */
fun SubtaskDto.toDomain(): Subtask = Subtask(id = id, title = title.trim())
