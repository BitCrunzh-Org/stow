package app.stow.server.testing

import app.stow.api.ChangeFeed
import app.stow.api.StowJson
import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.ApplicationTestBuilder
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Test fixture for T-8 (AC-19): pulling the change feed with
 * `GET /api/changes` and `GET /api/changes?since=<cursor>`.
 *
 * The HTTP contract these helpers assume is described on `ChangeFeedTest`.
 */
object ChangeFeedTestSupport {
    const val PATH = "/api/changes"

    /**
     * One `200` answer: the decoded [feed] and the [cursor] exactly as the
     * server wrote it, which is what a client sends back as `since`.
     */
    data class Pull(
        val feed: ChangeFeed,
        val cursor: String,
    )

    /** `GET /api/changes`, with `?since=[since]` when it is not null, signed in with [bearer]. */
    suspend fun ApplicationTestBuilder.getChanges(
        bearer: String?,
        since: String? = null,
    ): HttpResponse =
        client.get(PATH) {
            since?.let { parameter("since", it) }
            bearer?.let { header(HttpHeaders.Authorization, "Bearer $it") }
        }

    /** The full plan: `GET /api/changes` without a cursor. */
    suspend fun ApplicationTestBuilder.snapshot(bearer: String): Pull = getChanges(bearer).pull()

    /** Everything after [cursor]: `GET /api/changes?since=<cursor>`. */
    suspend fun ApplicationTestBuilder.changesSince(
        bearer: String,
        cursor: String,
    ): Pull = getChanges(bearer, cursor).pull()

    /** A `200` answer as a [Pull]. */
    suspend fun HttpResponse.pull(): Pull {
        val body = bodyAsText()
        withClue("status of GET $PATH") { status shouldBe HttpStatusCode.OK }
        val cursor =
            StowJson
                .parseToJsonElement(body)
                .jsonObject
                .getValue("cursor")
                .jsonPrimitive.content
        return Pull(StowJson.decodeFromString(ChangeFeed.serializer(), body), cursor)
    }

    /**
     * True when the feed holds no change at all (T-36: also no view settings; slice 004 T-2: no reminder
     * settings; slice 004 T-3: no check-ins and no signals).
     */
    fun ChangeFeed.isEmpty(): Boolean =
        tasks.isEmpty() &&
            occurrences.isEmpty() &&
            moves.isEmpty() &&
            settings == null &&
            viewSettings == null &&
            reminderSettings == null &&
            checkIns.isEmpty() &&
            signals.isEmpty() &&
            tombstones.isEmpty()

    /** The change-log sequence numbers of [accountId], lowest first. */
    fun changeLogSeqs(accountId: Long): List<Long> =
        SessionTestSupport.query(
            "SELECT seq FROM change_log WHERE account_id = ? ORDER BY seq",
            accountId,
        ) { it.getLong(1) }
}
