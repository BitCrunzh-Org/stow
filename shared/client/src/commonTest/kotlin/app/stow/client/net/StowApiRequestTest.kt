package app.stow.client.net

import app.stow.api.ActionsRequest
import app.stow.api.LinkRequest
import app.stow.api.NicknameRequest
import app.stow.api.Routes
import app.stow.api.SessionRequest
import app.stow.api.StowJson
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.URLProtocol
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * T-4 API client: what each call sends (AC-5, AC-6, AC-9, AC-10, AC-14,
 * AC-15, AC-28, AC-38) and where it sends it (AC-45: only the configured
 * Stow server). Paths come from `app.stow.api.Routes`; bodies are the
 * `shared/api` request types in `StowJson`.
 */
class StowApiRequestTest {
    private fun assertJson(request: Recorded) {
        assertEquals(
            ContentType.Application.Json,
            request.contentType?.withoutParameters(),
            "content type of ${request.url}",
        )
    }

    @Test
    fun `AC-5 posts the email address to auth link as JSON`() =
        runTest {
            val server = ScriptedServer()

            stowApi(server).requestLink("kim@example.org")

            val request = server.last
            assertEquals(HttpMethod.Post, request.method)
            assertEquals(Routes.AUTH_LINK, request.url.encodedPath)
            assertJson(request)
            assertEquals(LinkRequest("kim@example.org"), StowJson.decodeFromString<LinkRequest>(request.body))
        }

    @Test
    fun `AC-6 posts the link token to auth session without a nickname`() =
        runTest {
            val server = ScriptedServer()

            stowApi(server).redeem(token = "link-token", nickname = null)

            val request = server.last
            assertEquals(HttpMethod.Post, request.method)
            assertEquals(Routes.AUTH_SESSION, request.url.encodedPath)
            assertJson(request)
            assertEquals(SessionRequest("link-token", null), StowJson.decodeFromString<SessionRequest>(request.body))
        }

    @Test
    fun `AC-6 sends the same link token again together with the nickname`() =
        runTest {
            val server = ScriptedServer()

            stowApi(server).redeem(token = "link-token", nickname = "Kim")

            val sent = StowJson.decodeFromString<SessionRequest>(server.last.body)
            assertEquals(SessionRequest("link-token", "Kim"), sent)
        }

    @Test
    fun `AC-9 posts to auth sign-out`() =
        runTest {
            val server = ScriptedServer()
            server.answerAll(HttpStatusCode.NoContent, "")

            stowApi(server).signOut()

            assertEquals(HttpMethod.Post, server.last.method)
            assertEquals(Routes.AUTH_SIGN_OUT, server.last.url.encodedPath)
        }

    @Test
    fun `AC-10 reads the account with GET api me`() =
        runTest {
            val server = ScriptedServer()

            stowApi(server).me()

            assertEquals(HttpMethod.Get, server.last.method)
            assertEquals(Routes.ME, server.last.url.encodedPath)
        }

    @Test
    fun `AC-10 changes the nickname with PATCH api me`() =
        runTest {
            val server = ScriptedServer()

            stowApi(server).changeNickname("Kim")

            val request = server.last
            assertEquals(HttpMethod.Patch, request.method)
            assertEquals(Routes.ME, request.url.encodedPath)
            assertJson(request)
            assertEquals(NicknameRequest("Kim"), StowJson.decodeFromString<NicknameRequest>(request.body))
        }

    @Test
    fun `AC-14 posts the actions to api actions in the order given`() =
        runTest {
            val server = ScriptedServer()

            stowApi(server).sendActions(someActions)

            val request = server.last
            assertEquals(HttpMethod.Post, request.method)
            assertEquals(Routes.ACTIONS, request.url.encodedPath)
            assertJson(request)
            assertEquals(ActionsRequest(someActions), StowJson.decodeFromString<ActionsRequest>(request.body))
        }

    @Test
    fun `AC-14 names each action type in the type field the server reads`() =
        runTest {
            val server = ScriptedServer()

            stowApi(server).sendActions(someActions)

            val body = server.last.body.replace(" ", "")
            assertTrue("\"type\":\"mark_done\"" in body, body)
            assertTrue("\"type\":\"push_rest_of_today\"" in body, body)
            assertTrue("\"clientActionId\":\"action-1\"" in body, body)
        }

    @Test
    fun `AC-15 pulls the full plan from api changes without a since parameter when there is no cursor`() =
        runTest {
            val server = ScriptedServer()

            stowApi(server).changes(since = null)

            val request = server.last
            assertEquals(HttpMethod.Get, request.method)
            assertEquals(Routes.CHANGES, request.url.encodedPath)
            assertNull(request.url.parameters["since"])
        }

    @Test
    fun `AC-15 pulls api changes with the cursor as the since parameter`() =
        runTest {
            val server = ScriptedServer()

            stowApi(server).changes(since = 42L)

            val request = server.last
            assertEquals(HttpMethod.Get, request.method)
            assertEquals(Routes.CHANGES, request.url.encodedPath)
            assertEquals("42", request.url.parameters["since"])
        }

    @Test
    fun `AC-28 reads the push preview with GET api push-preview`() =
        runTest {
            val server = ScriptedServer()

            stowApi(server).pushPreview()

            assertEquals(HttpMethod.Get, server.last.method)
            assertEquals(Routes.PUSH_PREVIEW, server.last.url.encodedPath)
        }

    @Test
    fun `AC-38 reads the moves of one task from its task path`() =
        runTest {
            val server = ScriptedServer()

            stowApi(server).taskMoves("task-1")

            assertEquals(HttpMethod.Get, server.last.method)
            assertEquals("/api/tasks/task-1/moves", server.last.url.encodedPath)
        }

    @Test
    fun `AC-38 keeps a task id with a slash in one path segment`() =
        runTest {
            val server = ScriptedServer()

            stowApi(server).taskMoves("a/b")

            assertEquals("/api/tasks/a%2Fb/moves", server.last.url.encodedPath)
        }

    @Test
    fun `AC-45 sends every request to the configured server over HTTPS`() =
        runTest {
            val server = ScriptedServer()
            val api = stowApi(server, baseUrl = "https://plan.example.net")

            allRoutes.forEach { route -> route.call(api) }

            assertEquals(allRoutes.size, server.requests.size)
            server.requests.forEach { request ->
                assertEquals("plan.example.net", request.url.host, "host of ${request.url}")
                assertEquals(URLProtocol.HTTPS, request.url.protocol, "scheme of ${request.url}")
            }
        }

    @Test
    fun `AC-45 keeps the port of the configured server`() =
        runTest {
            val server = ScriptedServer()

            stowApi(server, baseUrl = "https://plan.example.net:8443").me()

            assertEquals("plan.example.net", server.last.url.host)
            assertEquals(8443, server.last.url.port)
        }

    @Test
    fun `AC-45 accepts a configured base url with a trailing slash`() =
        runTest {
            val server = ScriptedServer()

            stowApi(server, baseUrl = "https://plan.example.net/").me()

            assertEquals(Routes.ME, server.last.url.encodedPath)
        }
}
