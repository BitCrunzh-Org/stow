package app.stow.client.helpers

import app.stow.api.ResultResponse
import app.stow.api.Routes
import app.stow.api.StowJson
import app.stow.api.TaskDto
import app.stow.api.helper.AnswerProposalRequest
import app.stow.api.helper.HelperProposalsResponse
import app.stow.api.helper.ProposalDto
import app.stow.client.auth.resultBody
import app.stow.client.store.StoreFixtures
import app.stow.client.sync.SYNC_START
import io.ktor.http.HttpStatusCode
import kotlin.time.Duration.Companion.hours

/** Bo wants to add a task called [title]; a higher [id] is a later one. */
fun proposal(
    id: Long,
    title: String,
): ProposalDto {
    val task: TaskDto = StoreFixtures.task("proposed-$id").copy(title = title)
    return ProposalDto(id, "Bo", SYNC_START + id.hours, task)
}

/** The tasks that wait for Kim on [FakeHelpersServer], answered as `HelperProposalRoutes` does. */
class FakeProposals {
    /** Oldest first. */
    var waiting = emptyList<ProposalDto>()

    /** Those whose task cannot be added: they stay after a yes. */
    val cannotBeAdded = mutableSetOf<Long>()

    /** The list cannot be read, while everything else can. */
    var readsFail = false
    val approved = mutableListOf<Long>()
    val declined = mutableListOf<Long>()

    fun now(): Pair<HttpStatusCode, String> {
        if (readsFail) return HttpStatusCode.ServiceUnavailable to ""
        return HttpStatusCode.OK to list()
    }

    /** [path] when it is that of one proposal. */
    fun pathOf(path: String): String? = path.takeIf { it.startsWith("${Routes.HELPERS_PROPOSALS}/") }

    fun answer(
        path: String,
        request: AnswerProposalRequest,
    ): Pair<HttpStatusCode, String> {
        val id = path.substringAfterLast('/').toLong()
        if (waiting.none { it.id == id }) return HttpStatusCode.NotFound to resultBody(ResultResponse.NOT_FOUND)
        if (!request.approve || id !in cannotBeAdded) {
            waiting = waiting.filter { it.id != id }
            (if (request.approve) approved else declined) += id
        }
        return HttpStatusCode.OK to list()
    }

    private fun list() = StowJson.encodeToString(HelperProposalsResponse(waiting))
}
