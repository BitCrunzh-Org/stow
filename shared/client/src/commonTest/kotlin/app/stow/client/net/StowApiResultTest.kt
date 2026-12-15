package app.stow.client.net

import app.stow.api.AccountDto
import app.stow.api.ActionResult
import app.stow.api.ActionsResponse
import app.stow.api.ChangeFeed
import app.stow.api.MovesResponse
import app.stow.api.PushPreviewResponse
import app.stow.api.RejectReason
import app.stow.api.ResultResponse
import app.stow.api.SessionResponse
import app.stow.api.StowJson
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * T-4 API client: one typed result per answer, per route the app uses
 * (plan 003 `net/StowApi.kt`: `Ok`, `Rejected(code)`, `Unauthorized`,
 * `TooLarge`, `NetworkError`, `ServerError`). Status codes and bodies are the
 * slice 002 server's (`server/.../routes`):
 *
 * - 2xx gives `Ok` with the parsed body (`Unit` where there is none to use).
 * - 401 gives `Unauthorized` on every route (AC-9, AC-14 "a 401 stops sending").
 * - 413 gives `TooLarge` (AC-14 "a 413 splits the batch").
 * - Any other 4xx gives `Rejected` with the fixed `result` value of the body,
 *   kept as text so values from a newer server still come through (AC-5,
 *   AC-6, AC-10, AC-15, AC-38).
 * - 5xx gives `ServerError` (AC-14 resend with backoff; AC-5 "try again later").
 */
class StowApiResultTest {
    private val account = AccountDto(email = "kim@example.org", nickname = "Kim")

    private fun result(value: String) = StowJson.encodeToString(ResultResponse(value))

    private fun assertOk(
        expected: Any?,
        actual: ApiResult<*>,
    ) {
        assertTrue(actual is ApiResult.Ok<*>, "expected Ok, got $actual")
        assertEquals(expected, actual.value)
    }

    private fun assertRejected(
        code: String,
        actual: ApiResult<*>,
    ) {
        assertTrue(actual is ApiResult.Rejected, "expected Rejected($code), got $actual")
        assertEquals(code, actual.code)
    }

    private fun assertUnauthorized(actual: ApiResult<*>) =
        assertTrue(actual is ApiResult.Unauthorized, "expected Unauthorized, got $actual")

    private fun assertServerError(actual: ApiResult<*>) {
        assertTrue(actual is ApiResult.ServerError, "expected ServerError, got $actual")
    }

    private fun assertTooLarge(actual: ApiResult<*>) {
        assertTrue(actual is ApiResult.TooLarge, "expected TooLarge, got $actual")
    }

    // ---- POST /auth/link (AC-5) ----------------------------------------------

    @Test
    fun `AC-5 gives Ok when the server accepts the sign-in link request with 202`() =
        runTest {
            val server = ScriptedServer()
            server.answerAll(HttpStatusCode.Accepted, """{"result":"link_sent"}""")

            assertOk(Unit, stowApi(server).requestLink("kim@example.org"))
        }

    @Test
    fun `AC-5 gives Rejected invalid_email for a 400 on the sign-in link request`() =
        runTest {
            val server = ScriptedServer()
            server.answerAll(HttpStatusCode.BadRequest, """{"result":"invalid_email"}""")

            assertRejected("invalid_email", stowApi(server).requestLink("not an address"))
        }

    @Test
    fun `AC-5 gives Rejected too_many_requests for a 429 on the sign-in link request`() =
        runTest {
            val server = ScriptedServer()
            server.answerAll(HttpStatusCode.TooManyRequests, """{"result":"too_many_requests"}""")

            assertRejected("too_many_requests", stowApi(server).requestLink("kim@example.org"))
        }

    @Test
    fun `AC-5 gives ServerError for a 503 when the mail server is down`() =
        runTest {
            val server = ScriptedServer()
            server.answerAll(HttpStatusCode.ServiceUnavailable, """{"result":"mail_unavailable"}""")

            assertServerError(stowApi(server).requestLink("kim@example.org"))
        }

    // ---- POST /auth/session (AC-6) -------------------------------------------

    @Test
    fun `AC-6 gives Ok with the session token and account when the link is redeemed`() =
        runTest {
            val server = ScriptedServer()
            val session = SessionResponse(token = "new-session-token", account = account)
            server.answerAll(HttpStatusCode.OK, StowJson.encodeToString(session))

            assertOk(session, stowApi(server).redeem(token = "link-token", nickname = null))
        }

    @Test
    fun `AC-6 gives Rejected nickname_required when a new account needs a nickname`() =
        runTest {
            val server = ScriptedServer()
            server.answerAll(HttpStatusCode.BadRequest, result(ResultResponse.NICKNAME_REQUIRED))

            val answer = stowApi(server).redeem(token = "link-token", nickname = null)

            assertRejected(ResultResponse.NICKNAME_REQUIRED, answer)
        }

    @Test
    fun `AC-6 gives Rejected invalid_nickname when the nickname is not usable`() =
        runTest {
            val server = ScriptedServer()
            server.answerAll(HttpStatusCode.BadRequest, result(ResultResponse.INVALID_NICKNAME))

            val answer = stowApi(server).redeem(token = "link-token", nickname = " ")

            assertRejected(ResultResponse.INVALID_NICKNAME, answer)
        }

    @Test
    fun `AC-6 gives Rejected invalid_request for a 400 the server could not read`() =
        runTest {
            val server = ScriptedServer()
            server.answerAll(HttpStatusCode.BadRequest, result(ResultResponse.INVALID_REQUEST))

            val answer = stowApi(server).redeem(token = "link-token", nickname = null)

            assertRejected(ResultResponse.INVALID_REQUEST, answer)
        }

    @Test
    fun `AC-6 gives Unauthorized for an expired or used link`() =
        runTest {
            val server = ScriptedServer()
            server.answerAll(HttpStatusCode.Unauthorized, result(ResultResponse.INVALID_TOKEN))

            assertUnauthorized(stowApi(server).redeem(token = "used-link-token", nickname = null))
        }

    // ---- POST /auth/sign-out (AC-9) ------------------------------------------

    @Test
    fun `AC-9 gives Ok when the server ends the session with 204`() =
        runTest {
            val server = ScriptedServer()
            server.answerAll(HttpStatusCode.NoContent, "")

            assertOk(Unit, stowApi(server).signOut())
        }

    // ---- GET and PATCH /api/me (AC-10) ---------------------------------------

    @Test
    fun `AC-10 gives Ok with the email and nickname from api me`() =
        runTest {
            val server = ScriptedServer()
            server.answerAll(HttpStatusCode.OK, StowJson.encodeToString(account))

            assertOk(account, stowApi(server).me())
        }

    @Test
    fun `AC-10 ignores fields a newer server adds to the account`() =
        runTest {
            val server = ScriptedServer()
            server.answerAll(HttpStatusCode.OK, """{"email":"kim@example.org","nickname":"Kim","since":"2027"}""")

            assertOk(account, stowApi(server).me())
        }

    @Test
    fun `AC-10 gives Ok with the changed account after a nickname change`() =
        runTest {
            val server = ScriptedServer()
            val changed = account.copy(nickname = "Kimmie")
            server.answerAll(HttpStatusCode.OK, StowJson.encodeToString(changed))

            assertOk(changed, stowApi(server).changeNickname("Kimmie"))
        }

    @Test
    fun `AC-10 gives Rejected invalid_nickname when the new nickname is not usable`() =
        runTest {
            val server = ScriptedServer()
            server.answerAll(HttpStatusCode.BadRequest, result(ResultResponse.INVALID_NICKNAME))

            assertRejected(ResultResponse.INVALID_NICKNAME, stowApi(server).changeNickname(""))
        }

    // ---- POST /api/actions (AC-14, AC-16) ------------------------------------

    @Test
    fun `AC-14 gives Ok with one result per action in the order the server sent them`() =
        runTest {
            val server = ScriptedServer()
            val answer =
                ActionsResponse(
                    listOf(
                        ActionResult.Applied("action-1"),
                        ActionResult.Rejected("action-2", RejectReason.ANCHORED),
                        ActionResult.Rejected("action-3", RejectReason.TOO_LATE),
                    ),
                )
            server.answerAll(HttpStatusCode.OK, StowJson.encodeToString(answer))

            assertOk(answer, stowApi(server).sendActions(someActions))
        }

    @Test
    fun `AC-14 gives TooLarge for a 413 so the batch can be split`() =
        runTest {
            val server = ScriptedServer()
            server.answerAll(HttpStatusCode.PayloadTooLarge, result(ResultResponse.TOO_LARGE))

            assertTooLarge(stowApi(server).sendActions(someActions))
        }

    @Test
    fun `AC-14 gives TooLarge for a 413 from the proxy without a JSON body`() =
        runTest {
            val server = ScriptedServer()
            server.answer = {
                respond(
                    "<html><body>413 Request Entity Too Large</body></html>",
                    HttpStatusCode.PayloadTooLarge,
                    headersOf(HttpHeaders.ContentType, "text/html"),
                )
            }

            assertTooLarge(stowApi(server).sendActions(someActions))
        }

    @Test
    fun `AC-14 gives Rejected invalid_actions for a 400 on api actions`() =
        runTest {
            val server = ScriptedServer()
            server.answerAll(HttpStatusCode.BadRequest, result(ResultResponse.INVALID_ACTIONS))

            assertRejected(ResultResponse.INVALID_ACTIONS, stowApi(server).sendActions(someActions))
        }

    // ---- GET /api/changes (AC-15) --------------------------------------------

    private val feed =
        ChangeFeed(
            cursor = 43,
            tasks = emptyList(),
            occurrences = emptyList(),
            moves = emptyList(),
            settings = null,
            tombstones = emptyList(),
        )

    @Test
    fun `AC-15 gives Ok with the full plan when pulling without a cursor`() =
        runTest {
            val server = ScriptedServer()
            server.answerAll(HttpStatusCode.OK, StowJson.encodeToString(feed))

            assertOk(feed, stowApi(server).changes(since = null))
        }

    @Test
    fun `AC-15 gives Ok with the changes and the new cursor when pulling with a cursor`() =
        runTest {
            val server = ScriptedServer()
            server.answerAll(HttpStatusCode.OK, StowJson.encodeToString(feed))

            assertOk(feed, stowApi(server).changes(since = 42L))
        }

    @Test
    fun `AC-15 gives Rejected invalid_cursor when the server does not know the cursor`() =
        runTest {
            val server = ScriptedServer()
            server.answerAll(HttpStatusCode.BadRequest, result(ResultResponse.INVALID_CURSOR))

            assertRejected(ResultResponse.INVALID_CURSOR, stowApi(server).changes(since = 999L))
        }

    // ---- GET /api/push-preview (AC-28) ---------------------------------------

    @Test
    fun `AC-28 gives Ok with the server push preview`() =
        runTest {
            val server = ScriptedServer()
            val preview = PushPreviewResponse(moves = emptyList(), occurrences = emptyList(), staying = emptyList())
            server.answerAll(HttpStatusCode.OK, StowJson.encodeToString(preview))

            assertOk(preview, stowApi(server).pushPreview())
        }

    // ---- GET /api/tasks/{id}/moves (AC-38) -----------------------------------

    @Test
    fun `AC-38 gives Ok with the moves of the task`() =
        runTest {
            val server = ScriptedServer()
            val moves = MovesResponse(emptyList())
            server.answerAll(HttpStatusCode.OK, StowJson.encodeToString(moves))

            assertOk(moves, stowApi(server).taskMoves("task-1"))
        }

    @Test
    fun `AC-38 gives Rejected not_found for a 404 on a task the account does not have`() =
        runTest {
            val server = ScriptedServer()
            server.answerAll(HttpStatusCode.NotFound, result(ResultResponse.NOT_FOUND))

            assertRejected(ResultResponse.NOT_FOUND, stowApi(server).taskMoves("task-gone"))
        }

    // ---- Every route ---------------------------------------------------------

    @Test
    fun `AC-9 gives Unauthorized for a 401 on every api route`() =
        runTest {
            val server = ScriptedServer()
            server.answerAll(HttpStatusCode.Unauthorized, result(ResultResponse.UNAUTHORIZED))
            val api = stowApi(server)

            apiRoutes.forEach { route ->
                val answer = route.call(api)
                assertTrue(answer is ApiResult.Unauthorized, "${route.name} gave $answer")
            }
        }

    @Test
    fun `AC-15 keeps a result value from a newer server as text`() =
        runTest {
            val server = ScriptedServer()
            server.answerAll(HttpStatusCode.BadRequest, result("some_new_value"))

            assertRejected("some_new_value", stowApi(server).changes(since = 42L))
        }

    @Test
    fun `AC-14 gives ServerError for a 500 on every route`() =
        runTest {
            val server = ScriptedServer()
            server.answerAll(HttpStatusCode.InternalServerError, result(ResultResponse.INTERNAL_ERROR))
            val api = stowApi(server)

            allRoutes.forEach { route ->
                val answer = route.call(api)
                assertTrue(answer is ApiResult.ServerError, "${route.name} gave $answer")
            }
        }

    @Test
    fun `AC-14 gives ServerError for 502 503 and 504 from the proxy without a JSON body`() =
        runTest {
            val statuses =
                listOf(HttpStatusCode.BadGateway, HttpStatusCode.ServiceUnavailable, HttpStatusCode.GatewayTimeout)
            statuses.forEach { status ->
                val server = ScriptedServer()
                server.answer = {
                    respond(
                        "<html>${status.value}</html>",
                        status,
                        headersOf(HttpHeaders.ContentType, "text/html"),
                    )
                }
                val api = stowApi(server)

                allRoutes.forEach { route ->
                    val answer = route.call(api)
                    assertTrue(answer is ApiResult.ServerError, "${route.name} gave $answer for ${status.value}")
                }
            }
        }

    @Test
    fun `AC-14 gives ServerError instead of throwing when a 200 body cannot be read`() =
        runTest {
            val server = ScriptedServer()
            server.answerAll(HttpStatusCode.OK, "this is not json")
            val api = stowApi(server)

            (apiRoutes + signInRoutes.drop(1)).forEach { route ->
                val answer = route.call(api)
                assertTrue(answer is ApiResult.ServerError, "${route.name} gave $answer")
            }
        }

    @Test
    fun `AC-9 gives Unauthorized for a 401 without a JSON body`() =
        runTest {
            val server = ScriptedServer()
            server.answer = { respond("", HttpStatusCode.Unauthorized, headersOf()) }
            val api = stowApi(server)

            apiRoutes.forEach { route ->
                val answer = route.call(api)
                assertTrue(answer is ApiResult.Unauthorized, "${route.name} gave $answer")
            }
        }

    @Test
    fun `AC-14 gives Rejected instead of throwing for a 4xx without a JSON body`() =
        runTest {
            val statuses = listOf(HttpStatusCode.BadRequest, HttpStatusCode.NotFound, HttpStatusCode.TooManyRequests)
            statuses.forEach { status ->
                val server = ScriptedServer()
                server.answer = {
                    respond("<html>${status.value}</html>", status, headersOf(HttpHeaders.ContentType, "text/html"))
                }
                val api = stowApi(server)

                allRoutes.forEach { route ->
                    val answer = route.call(api)
                    assertTrue(answer is ApiResult.Rejected, "${route.name} gave $answer for ${status.value}")
                }
            }
        }
}
