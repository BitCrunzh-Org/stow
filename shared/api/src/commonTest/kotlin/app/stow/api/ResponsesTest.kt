package app.stow.api

import app.stow.api.ApiFixtures.allMoves
import app.stow.api.ApiFixtures.jsonObjectOf
import app.stow.api.ApiFixtures.occurrenceDto
import app.stow.api.ApiFixtures.roundTrip
import app.stow.api.ApiFixtures.waitingOccurrenceDto
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonObject
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * T-2 (spec 003, supports AC-5, AC-6, AC-10, AC-14, AC-15, AC-28, AC-38): the
 * response bodies the server sends, moved from `app.stow.server.routes` to
 * `shared/api` unchanged in JSON shape so the app can parse them. The wire
 * format pinned here is what the slice 002 server sends today.
 */
class ResponsesTest {
    private fun json(text: String): JsonObject = StowJson.parseToJsonElement(text) as JsonObject

    private val moveList = ListSerializer(MoveDto.serializer())
    private val occurrenceList = ListSerializer(OccurrenceDto.serializer())

    // --- ActionsResponse: 200 from POST /api/actions (AC-14) ---

    private val someResults: List<ActionResult> =
        listOf(
            ActionResult.Applied("a-1"),
            ActionResult.Rejected("a-2", RejectReason.ANCHORED),
            ActionResult.Applied("a-3"),
        )

    @Test
    fun `AC-14 ActionsResponse is written as a results list with one typed result per action, in order`() {
        assertEquals(
            json(
                """{"results":[
                  {"type":"applied","clientActionId":"a-1"},
                  {"type":"rejected","clientActionId":"a-2","reason":"ANCHORED"},
                  {"type":"applied","clientActionId":"a-3"}
                ]}""",
            ),
            jsonObjectOf(ActionsResponse.serializer(), ActionsResponse(results = someResults)),
        )
    }

    @Test
    fun `AC-14 ActionsResponse survives a JSON round trip, including an empty list`() {
        listOf(ActionsResponse(someResults), ActionsResponse(emptyList())).forEach { response ->
            assertEquals(response, roundTrip(ActionsResponse.serializer(), response))
        }
    }

    // --- SessionResponse: 200 from POST /auth/session (AC-6) ---

    @Test
    fun `AC-6 SessionResponse is written as token and account with email and nickname`() {
        val response = SessionResponse(token = "session-token-1", account = AccountDto("alice@example.test", "Ali"))
        assertEquals(
            json("""{"token":"session-token-1","account":{"email":"alice@example.test","nickname":"Ali"}}"""),
            jsonObjectOf(SessionResponse.serializer(), response),
        )
    }

    @Test
    fun `AC-6 SessionResponse reads the body the server sends`() {
        val body = """{"token":"session-token-1","account":{"email":"alice@example.test","nickname":"Ali"}}"""
        assertEquals(
            SessionResponse("session-token-1", AccountDto("alice@example.test", "Ali")),
            StowJson.decodeFromString(SessionResponse.serializer(), body),
        )
    }

    @Test
    fun `AC-6 SessionResponse survives a JSON round trip`() {
        val response = SessionResponse("session-token-1", AccountDto("alice@example.test", "Ali"))
        assertEquals(response, roundTrip(SessionResponse.serializer(), response))
    }

    // --- PushPreviewResponse: 200 from GET /api/push-preview (AC-28) ---

    private val preview =
        PushPreviewResponse(
            moves = allMoves,
            occurrences = listOf(occurrenceDto),
            staying = listOf(waitingOccurrenceDto),
        )

    @Test
    fun `AC-28 PushPreviewResponse is written as moves, occurrences and staying in the shared DTO formats`() {
        val obj = jsonObjectOf(PushPreviewResponse.serializer(), preview)
        assertEquals(setOf("moves", "occurrences", "staying"), obj.keys)
        assertEquals(StowJson.encodeToJsonElement(moveList, allMoves), obj.getValue("moves"))
        assertEquals(StowJson.encodeToJsonElement(occurrenceList, listOf(occurrenceDto)), obj.getValue("occurrences"))
        assertEquals(
            StowJson.encodeToJsonElement(occurrenceList, listOf(waitingOccurrenceDto)),
            obj.getValue("staying"),
        )
    }

    @Test
    fun `AC-28 PushPreviewResponse survives a JSON round trip, including an empty preview`() {
        listOf(preview, PushPreviewResponse(emptyList(), emptyList(), emptyList())).forEach { response ->
            assertEquals(response, roundTrip(PushPreviewResponse.serializer(), response))
        }
    }

    // --- MovesResponse: 200 from GET /api/tasks/{id}/moves (AC-38) ---

    @Test
    fun `AC-38 MovesResponse is written as a moves list in the shared move format`() {
        val obj = jsonObjectOf(MovesResponse.serializer(), MovesResponse(moves = allMoves))
        assertEquals(setOf("moves"), obj.keys)
        assertEquals(StowJson.encodeToJsonElement(moveList, allMoves), obj.getValue("moves"))
    }

    @Test
    fun `AC-38 MovesResponse survives a JSON round trip, including no moves`() {
        listOf(MovesResponse(allMoves), MovesResponse(emptyList())).forEach { response ->
            assertEquals(response, roundTrip(MovesResponse.serializer(), response))
        }
    }

    // --- ResultResponse: the fixed error bodies (AC-6, AC-10, AC-14, AC-15) ---

    /** Every fixed value the server sends in a `{"result": …}` error body today. */
    private val knownResults: Map<String, String> =
        mapOf(
            ResultResponse.INVALID_CURSOR to "invalid_cursor",
            ResultResponse.NICKNAME_REQUIRED to "nickname_required",
            ResultResponse.INVALID_NICKNAME to "invalid_nickname",
            ResultResponse.INVALID_TOKEN to "invalid_token",
            ResultResponse.INVALID_REQUEST to "invalid_request",
            ResultResponse.INVALID_ACTIONS to "invalid_actions",
            ResultResponse.TOO_LARGE to "too_large",
            ResultResponse.NOT_FOUND to "not_found",
            ResultResponse.UNAUTHORIZED to "unauthorized",
            ResultResponse.INTERNAL_ERROR to "internal_error",
        )

    @Test
    fun `AC-15 ResultResponse constants hold the exact values the server sends`() {
        knownResults.forEach { (constant, wire) -> assertEquals(wire, constant) }
    }

    @Test
    fun `AC-15 ResultResponse is written as a result field only`() {
        assertEquals(
            json("""{"result":"invalid_cursor"}"""),
            jsonObjectOf(ResultResponse.serializer(), ResultResponse(ResultResponse.INVALID_CURSOR)),
        )
    }

    @Test
    fun `AC-6 ResultResponse reads every fixed error body the server sends`() {
        knownResults.values.forEach { wire ->
            assertEquals(
                ResultResponse(wire),
                StowJson.decodeFromString(ResultResponse.serializer(), """{"result":"$wire"}"""),
            )
        }
    }

    @Test
    fun `AC-14 ResultResponse keeps an unknown value from a newer server`() {
        val response = ResultResponse("something_new")
        assertEquals(response, roundTrip(ResultResponse.serializer(), response))
    }

    // --- AuthLinkResponse: every answer from POST /auth/link (AC-5) ---

    @Test
    fun `AC-5 AuthLinkResponse is written as a result field only`() {
        assertEquals(
            json("""{"result":"link_sent"}"""),
            jsonObjectOf(AuthLinkResponse.serializer(), AuthLinkResponse("link_sent")),
        )
    }

    @Test
    fun `AC-5 AuthLinkResponse reads every value the server sends`() {
        listOf("link_sent", "invalid_email", "too_many_requests", "mail_unavailable").forEach { wire ->
            assertEquals(
                AuthLinkResponse(wire),
                StowJson.decodeFromString(AuthLinkResponse.serializer(), """{"result":"$wire"}"""),
            )
        }
    }
}
