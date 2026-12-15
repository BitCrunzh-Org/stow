package app.stow.client.net

import io.ktor.client.network.sockets.ConnectTimeoutException
import io.ktor.client.network.sockets.SocketTimeoutException
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.io.IOException
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * T-4 API client: no answer at all (AC-14 "after a network error, a timeout
 * or a 5xx, it sends the same actions again"; AC-9 "skips sign-out when
 * offline"). The client gives `NetworkError` instead of throwing, on every
 * route, so the sync engine can back off and resend.
 */
class StowApiNetworkTest {
    private suspend fun assertNetworkErrorOnEveryRoute(error: Throwable) {
        val server = ScriptedServer()
        server.failAll(error)
        val api = stowApi(server)

        allRoutes.forEach { route ->
            val answer = route.call(api)
            assertTrue(answer is ApiResult.NetworkError, "${route.name} gave $answer for $error")
        }
    }

    @Test
    fun `AC-14 gives NetworkError on every route when the connection fails`() =
        runTest {
            assertNetworkErrorOnEveryRoute(IOException("connection refused"))
        }

    @Test
    fun `AC-14 gives NetworkError on every route when the request times out`() =
        runTest {
            assertNetworkErrorOnEveryRoute(HttpRequestTimeoutException("$BASE_URL/api/actions", 10_000L))
        }

    @Test
    fun `AC-14 gives NetworkError on every route when connecting times out`() =
        runTest {
            assertNetworkErrorOnEveryRoute(ConnectTimeoutException("connect timeout"))
        }

    @Test
    fun `AC-14 gives NetworkError on every route when reading the answer times out`() =
        runTest {
            assertNetworkErrorOnEveryRoute(SocketTimeoutException("socket timeout"))
        }

    @Test
    fun `AC-14 gives NetworkError when the server never answers within the request timeout`() =
        runTest {
            val server = ScriptedServer()
            server.answer = {
                delay(60_000)
                respondJson(HttpStatusCode.OK, "{}")
            }
            val api = stowApi(server, requestTimeoutMillis = 50)

            allRoutes.forEach { route ->
                val answer = route.call(api)
                assertTrue(answer is ApiResult.NetworkError, "${route.name} gave $answer for a hung server")
            }
        }

    @Test
    fun `AC-14 lets a cancelled call stay cancelled instead of giving NetworkError`() =
        runTest {
            // When the app stops syncing (sign-out, app closed), cancelling must
            // not be mistaken for "offline" and trigger a resend.
            val server = ScriptedServer()
            server.failAll(CancellationException("sync stopped"))
            val api = stowApi(server)

            allRoutes.forEach { route ->
                assertFailsWith<CancellationException>("${route.name} swallowed the cancellation") {
                    route.call(api)
                }
            }
        }
}
