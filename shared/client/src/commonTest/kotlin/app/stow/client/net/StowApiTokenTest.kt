package app.stow.client.net

import app.stow.client.auth.FakeTokenStore
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * T-4 API client: the session token (AC-8). It comes from the [TokenStore]
 * on every call and goes in `Authorization: Bearer <token>` on every `/api`
 * call; the sign-in calls carry no session.
 */
class StowApiTokenTest {
    @Test
    fun `AC-8 sends the stored session token as a bearer token on every api call`() =
        runTest {
            val server = ScriptedServer()
            val api = stowApi(server)

            apiRoutes.forEach { route ->
                server.requests.clear()
                route.call(api)
                assertEquals(1, server.requests.size, "${route.name} should make one request")
                assertEquals(
                    "Bearer $SESSION_TOKEN",
                    server.last.headers[HttpHeaders.Authorization],
                    "${route.name} should carry the bearer token",
                )
            }
        }

    @Test
    fun `AC-9 sends the bearer token with sign-out so the server ends that session`() =
        runTest {
            val server = ScriptedServer()
            server.answerAll(HttpStatusCode.NoContent, "")

            stowApi(server).signOut()

            assertEquals("Bearer $SESSION_TOKEN", server.last.headers[HttpHeaders.Authorization])
        }

    @Test
    fun `AC-8 reads the token from the token store on each call`() =
        runTest {
            val server = ScriptedServer()
            val tokens = FakeTokenStore("first-token")
            val api = stowApi(server, tokens = tokens)

            api.me()
            tokens.set("second-token")
            api.me()

            assertEquals("Bearer first-token", server.requests[0].headers[HttpHeaders.Authorization])
            assertEquals("Bearer second-token", server.requests[1].headers[HttpHeaders.Authorization])
        }

    @Test
    fun `AC-8 sends no Authorization header after the token is cleared`() =
        runTest {
            val server = ScriptedServer()
            val tokens = FakeTokenStore(SESSION_TOKEN)
            val api = stowApi(server, tokens = tokens)
            api.me()

            tokens.clear()
            server.requests.clear()
            server.answerAll(HttpStatusCode.Unauthorized, """{"result":"unauthorized"}""")
            val result = api.me()

            assertTrue(result is ApiResult.Unauthorized, "got $result")
            server.requests.forEach { assertNull(it.headers[HttpHeaders.Authorization]) }
        }

    @Test
    fun `AC-8 sends no Authorization header and gives Unauthorized when no token is stored`() =
        runTest {
            val server = ScriptedServer()
            server.answerAll(HttpStatusCode.Unauthorized, """{"result":"unauthorized"}""")
            val api = stowApi(server, tokens = FakeTokenStore(null))

            apiRoutes.forEach { route ->
                val result = route.call(api)
                assertTrue(result is ApiResult.Unauthorized, "${route.name} gave $result")
            }
            server.requests.forEach { request ->
                assertNull(request.headers[HttpHeaders.Authorization], "${request.url} carried a token")
            }
        }

    @Test
    fun `AC-6 sends no session token with the sign-in link and session requests`() =
        runTest {
            val server = ScriptedServer()
            val api = stowApi(server, tokens = FakeTokenStore("old-session-token"))

            signInRoutes.forEach { route -> route.call(api) }

            assertEquals(2, server.requests.size)
            server.requests.forEach { request ->
                assertNull(request.headers[HttpHeaders.Authorization], "${request.url} carried a token")
            }
        }

    @Test
    fun `AC-8 never puts the session token in a url`() =
        runTest {
            val server = ScriptedServer()
            val api = stowApi(server)

            allRoutes.forEach { route -> route.call(api) }

            server.requests.forEach { request ->
                assertFalse(SESSION_TOKEN in request.url.toString(), "token in ${request.url}")
            }
        }
}
