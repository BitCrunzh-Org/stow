package app.stow.api

import app.stow.api.ApiFixtures.MONDAY
import app.stow.api.ApiFixtures.TUESDAY
import app.stow.api.ApiFixtures.jsonObjectOf
import app.stow.api.ApiFixtures.roundTrip
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * T-2 (spec 003, supports AC-5, AC-6, AC-10, AC-14): the request bodies the
 * app sends, moved to `shared/api` so the client and server share them. Each
 * must be written with exactly the field names the server reads today
 * (slice 002: `POST /auth/link`, `POST /auth/session`, `PATCH /api/me`,
 * `POST /api/actions`) and survive a JSON round trip with [StowJson].
 */
class RequestsTest {
    private fun json(text: String): JsonObject = StowJson.parseToJsonElement(text) as JsonObject

    // --- LinkRequest: POST /auth/link (AC-5) ---

    @Test
    fun `AC-5 LinkRequest is written as an email field only`() {
        assertEquals(
            json("""{"email":"alice@example.test"}"""),
            jsonObjectOf(LinkRequest.serializer(), LinkRequest(email = "alice@example.test")),
        )
    }

    @Test
    fun `AC-5 LinkRequest survives a JSON round trip`() {
        val request = LinkRequest(email = "alice@example.test")
        assertEquals(request, roundTrip(LinkRequest.serializer(), request))
    }

    // --- SessionRequest: POST /auth/session (AC-6) ---

    @Test
    fun `AC-6 SessionRequest with a nickname is written as token and nickname`() {
        assertEquals(
            json("""{"token":"link-token-1","nickname":"Ali"}"""),
            jsonObjectOf(SessionRequest.serializer(), SessionRequest(token = "link-token-1", nickname = "Ali")),
        )
    }

    @Test
    fun `AC-6 SessionRequest without a nickname sends no nickname value the server would read`() {
        // The server treats a missing nickname and a JSON null nickname the same ("missing").
        val obj = jsonObjectOf(SessionRequest.serializer(), SessionRequest(token = "link-token-1"))
        assertEquals(JsonPrimitive("link-token-1"), obj["token"])
        val nickname = obj["nickname"]
        assertTrue(nickname == null || nickname == JsonNull, "nickname must be absent or null, was $nickname")
        assertTrue(obj.keys - setOf("token", "nickname") == emptySet<String>(), "unexpected fields ${obj.keys}")
    }

    @Test
    fun `AC-6 SessionRequest reads a body without a nickname as no nickname`() {
        val request = StowJson.decodeFromString(SessionRequest.serializer(), """{"token":"link-token-1"}""")
        assertEquals("link-token-1", request.token)
        assertNull(request.nickname)
    }

    @Test
    fun `AC-6 SessionRequest survives a JSON round trip with and without a nickname`() {
        listOf(SessionRequest("link-token-1", "Ali"), SessionRequest("link-token-2", null)).forEach { request ->
            assertEquals(request, roundTrip(SessionRequest.serializer(), request))
        }
    }

    // --- NicknameRequest: PATCH /api/me (AC-10) ---

    @Test
    fun `AC-10 NicknameRequest is written as a nickname field only`() {
        assertEquals(
            json("""{"nickname":"Bo"}"""),
            jsonObjectOf(NicknameRequest.serializer(), NicknameRequest(nickname = "Bo")),
        )
    }

    @Test
    fun `AC-10 NicknameRequest survives a JSON round trip`() {
        val request = NicknameRequest(nickname = "Bo")
        assertEquals(request, roundTrip(NicknameRequest.serializer(), request))
    }

    // --- ActionsRequest: POST /api/actions (AC-14) ---

    private val someActions: List<Action> =
        listOf(
            Action.MarkDone("a-1", taskId = "task-laundry", repeatDate = MONDAY),
            Action.PushRestOfToday("a-2", date = TUESDAY),
            Action.DeleteTask("a-3", taskId = "task-dentist"),
        )

    @Test
    fun `AC-14 ActionsRequest is written as an actions list in the shared action format, in order`() {
        val obj = jsonObjectOf(ActionsRequest.serializer(), ActionsRequest(actions = someActions))
        assertEquals(setOf("actions"), obj.keys)
        assertEquals(
            StowJson.encodeToJsonElement(ListSerializer(Action.serializer()), someActions),
            obj.getValue("actions"),
        )
    }

    @Test
    fun `AC-14 ActionsRequest writes each action with its type name and fields`() {
        val done = Action.MarkDone("a-1", taskId = "task-laundry", repeatDate = MONDAY)
        val request = ActionsRequest(actions = listOf(done))
        assertEquals(
            json(
                """{"actions":[
                  {"type":"mark_done","clientActionId":"a-1","taskId":"task-laundry","repeatDate":"2026-12-14"}
                ]}""",
            ),
            jsonObjectOf(ActionsRequest.serializer(), request),
        )
    }

    @Test
    fun `AC-14 ActionsRequest survives a JSON round trip, including an empty list`() {
        listOf(ActionsRequest(someActions), ActionsRequest(emptyList())).forEach { request ->
            assertEquals(request, roundTrip(ActionsRequest.serializer(), request))
        }
    }
}
