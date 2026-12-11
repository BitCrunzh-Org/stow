package app.stow.server.testing

import app.stow.api.MoveDto
import app.stow.api.OccurrenceDto
import app.stow.api.PlanSettingsDto
import app.stow.api.SignalDto
import app.stow.api.StowJson
import app.stow.api.TaskDto
import app.stow.server.testing.PlanTestSupport.plans
import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.ApplicationTestBuilder
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/**
 * Test fixture for T-9 (AC-20, AC-21): reading the push preview with
 * `GET /api/push-preview` and a task's move history with
 * `GET /api/tasks/{id}/moves`, and checking that a read stores nothing.
 *
 * The HTTP contract these helpers assume is described on `PushPreviewRouteTest`
 * and `TaskMovesRouteTest`.
 */
object PlanReadTestSupport {
    const val PUSH_PREVIEW_PATH = "/api/push-preview"

    /** The path of [taskId]'s move history; [taskId] is put in the path as given, so a test can encode it. */
    fun movesPath(taskId: String): String = "/api/tasks/$taskId/moves"

    /**
     * One `200` push preview: the [moves] the push would make, the
     * [occurrences] it would change (in their new state) and the Anchored
     * occurrences left today that [staying] put.
     */
    data class Preview(
        val moves: List<MoveDto>,
        val occurrences: List<OccurrenceDto>,
        val staying: List<OccurrenceDto>,
    )

    suspend fun ApplicationTestBuilder.getPushPreview(bearer: String?): HttpResponse =
        client.get(PUSH_PREVIEW_PATH) {
            bearer?.let { header(HttpHeaders.Authorization, "Bearer $it") }
        }

    /** `GET /api/tasks/{id}/moves` with [rawTaskId] put in the path as it is (already URL-encoded). */
    suspend fun ApplicationTestBuilder.getTaskMoves(
        bearer: String?,
        rawTaskId: String,
    ): HttpResponse =
        client.get(movesPath(rawTaskId)) {
            bearer?.let { header(HttpHeaders.Authorization, "Bearer $it") }
        }

    /** The push preview of the user with [bearer]; fails unless the answer is `200`. */
    suspend fun ApplicationTestBuilder.pushPreview(bearer: String): Preview = getPushPreview(bearer).preview()

    /** The move history of [taskId]; fails unless the answer is `200`. */
    suspend fun ApplicationTestBuilder.moveHistory(
        bearer: String,
        taskId: String,
    ): List<MoveDto> = getTaskMoves(bearer, taskId).history()

    /** A `200` answer of `GET /api/push-preview` as a [Preview]. */
    suspend fun HttpResponse.preview(): Preview {
        val body = bodyAsText()
        withClue("status of GET $PUSH_PREVIEW_PATH, body $body") { status shouldBe HttpStatusCode.OK }
        val json = StowJson.parseToJsonElement(body).jsonObject
        return Preview(
            moves = json.list("moves", MoveDto.serializer()),
            occurrences = json.list("occurrences", OccurrenceDto.serializer()),
            staying = json.list("staying", OccurrenceDto.serializer()),
        )
    }

    /** A `200` answer of `GET /api/tasks/{id}/moves`: its `moves`, in the order the server gave them. */
    suspend fun HttpResponse.history(): List<MoveDto> {
        val body = bodyAsText()
        withClue("status of GET /api/tasks/{id}/moves, body $body") { status shouldBe HttpStatusCode.OK }
        return StowJson.parseToJsonElement(body).jsonObject.list("moves", MoveDto.serializer())
    }

    private fun <T> JsonObject.list(
        key: String,
        serializer: kotlinx.serialization.KSerializer<T>,
    ): List<T> = StowJson.decodeFromJsonElement(ListSerializer(serializer), getValue(key))

    /** Everything stored for one account, to check that a read saved nothing. */
    data class Stored(
        val tasks: List<TaskDto>,
        val occurrences: List<OccurrenceDto>,
        val moves: List<MoveDto>,
        val signals: List<SignalDto>,
        val settings: PlanSettingsDto?,
        val changeLogSeqs: List<Long>,
        val appliedActions: List<String>,
    )

    /** What is stored for [accountId] right now. */
    fun stored(accountId: Long): Stored {
        val taskIds =
            SessionTestSupport.query("SELECT id FROM tasks WHERE account_id = ? ORDER BY id", accountId) {
                it.getString(1)
            }
        return Stored(
            tasks = taskIds.mapNotNull { ActionTestSupport.tasks.get(accountId, it) },
            occurrences = plans.occurrences(accountId).sortedBy { it.id },
            moves = plans.moves(accountId),
            signals = plans.signals(accountId),
            settings = plans.settings(accountId),
            changeLogSeqs = ChangeFeedTestSupport.changeLogSeqs(accountId),
            appliedActions =
                SessionTestSupport.query(
                    "SELECT client_action_id, outcome FROM applied_actions " +
                        "WHERE account_id = ? ORDER BY client_action_id",
                    accountId,
                ) { "${it.getString(1)}=${it.getString(2)}" },
        )
    }
}
