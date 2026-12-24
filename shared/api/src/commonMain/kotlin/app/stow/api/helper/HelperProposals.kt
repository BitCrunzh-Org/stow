package app.stow.api.helper

import app.stow.api.TaskDto
import kotlinx.serialization.Serializable
import kotlin.time.Instant

/*
 * "Ask me first" (spec 005 AC-13): a task the helper adds waits outside the
 * plan until the user approves or declines it. These hold task text: never log
 * them.
 */

/** The body of `POST /api/helpers/ask-first`: whether each task the helper adds waits for the user. */
@Serializable
data class AskFirstRequest(
    val active: Boolean,
)

/** The body of `POST /api/helpers/proposals/{id}`: approve the task, or decline it. */
@Serializable
data class AnswerProposalRequest(
    val approve: Boolean,
)

/** The answer to `GET /api/helpers/proposals` and to an answered one: those that wait for the user, oldest first. */
@Serializable
data class HelperProposalsResponse(
    val proposals: List<ProposalDto>,
)

/** A [task] that the helper called [nickname] wants to add, whole as they sent it. */
@Serializable
data class ProposalDto(
    val id: Long,
    val nickname: String,
    val madeAt: Instant,
    val task: TaskDto,
)

/** A [task] the helper has added that waits for the user, as the helper sees it. */
@Serializable
data class HelperProposalDto(
    val id: Long,
    val madeAt: Instant,
    val task: HelperTaskDto,
)
