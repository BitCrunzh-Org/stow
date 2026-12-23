package app.stow.server.routes

import app.stow.server.testing.HelperWebTestSupport
import app.stow.server.testing.HelperWebTestSupport.OWN_ORIGIN
import app.stow.server.testing.HelperWebTestSupport.send
import app.stow.server.testing.HelperWebTestSupport.withServer
import app.stow.server.testing.MutableClock
import app.stow.server.testing.SessionTestSupport.getMe
import app.stow.server.testing.SessionTestSupport.setCookies
import app.stow.server.testing.SessionTestSupport.signIn
import app.stow.server.testing.TestDatabase
import app.stow.server.testing.TestEnv
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainAll
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.server.routing.HttpMethodRouteSelector
import io.ktor.server.routing.PathSegmentConstantRouteSelector
import io.ktor.server.routing.PathSegmentParameterRouteSelector
import io.ktor.server.routing.RoutingNode
import io.ktor.server.routing.getAllRoutes
import io.ktor.server.routing.routing
import org.junit.jupiter.api.BeforeAll
import java.time.Instant
import kotlin.test.BeforeTest
import kotlin.test.Test

/**
 * Slice 005 T-5, server half (AC-5; plan 005 "Web session"): a request that
 * changes something with the web app's cookie must carry this server's own
 * `Origin`, the one of `STOW_PUBLIC_BASE_URL` and never of the `Host` header.
 *
 * Contract assumed here (for the implementer): such a request without it, or
 * with another one, gets `403`, changes nothing and sets no cookie. Reading
 * with the cookie, and requests with a bearer token (the phones, which send no
 * `Origin`), are not affected.
 */
class CookieOriginTest {
    companion object {
        /** These two start a sign-in; they do not act on the session of the cookie. */
        private val SIGN_IN_ROUTES = setOf("/auth/link", "/auth/session")
        private val READING = setOf(HttpMethod.Get, HttpMethod.Head, HttpMethod.Options)

        @BeforeAll
        @JvmStatic
        fun startTestDatabase() {
            TestDatabase.target
        }
    }

    private val clock = MutableClock(Instant.parse("2026-12-23T08:00:00Z"))
    private val newName = """{"nickname": "Changed"}"""

    @BeforeTest
    fun freshDatabase() = HelperWebTestSupport.freshDatabase()

    /** Method and path of a route that changes something, with `x` for each path parameter; null for others. */
    private fun changing(route: RoutingNode): Pair<HttpMethod, String>? {
        val selectors = generateSequence(route) { it.parent }.map { it.selector }.toList().asReversed()
        val method = selectors.filterIsInstance<HttpMethodRouteSelector>().singleOrNull()?.method
        val path =
            selectors.mapNotNull {
                when (it) {
                    is PathSegmentConstantRouteSelector -> "/${it.value}"
                    is PathSegmentParameterRouteSelector -> "/x"
                    else -> null
                }
            }
        return method?.takeIf { it !in READING }?.let { it to path.joinToString("") }
    }

    @Test
    fun `AC-5 every route that changes something refuses the cookie without this server's origin`() {
        var routes = emptyList<Pair<HttpMethod, String>>()
        withServer(
            clock,
            afterModule = { routes = routing {}.getAllRoutes().mapNotNull(::changing) },
        ) {
            val session = signIn("hanne@example.test", clock)
            val guarded = routes.filter { it.second !in SIGN_IN_ROUTES }
            guarded.map { it.second } shouldContainAll listOf("/api/me", "/api/actions", "/auth/sign-out")

            guarded.forEach { (method, path) ->
                listOf(null, "https://evil.example.test").forEach { origin ->
                    withClue("${method.value} $path from $origin") {
                        val answer = send(method, path, origin = origin, cookie = session)
                        answer.status shouldBe HttpStatusCode.Forbidden
                        answer.setCookies().shouldBeEmpty()
                    }
                }
            }
            getMe(cookie = session).status shouldBe HttpStatusCode.OK
        }
    }

    @Test
    fun `AC-5 an origin that only looks like this server is refused and nothing changes`() =
        withServer(clock) {
            val session = signIn("hanne@example.test", clock, nickname = "Hanne")
            listOf(
                "null",
                "",
                "http://stow.example.test",
                "https://stow.example.test:8443",
                "https://stow.example.test.evil.test",
                "https://sub.stow.example.test",
                "https://evil.test/https://stow.example.test",
                "http://localhost",
            ).forEach { origin ->
                withClue("Origin: $origin") {
                    val answer = send(HttpMethod.Patch, "/api/me", newName, origin, cookie = session)
                    answer.status shouldBe HttpStatusCode.Forbidden
                }
            }
            getMe(cookie = session).bodyAsText() shouldContain "Hanne"
        }

    @Test
    fun `AC-5 the web app's own changes with the cookie work`() {
        listOf(OWN_ORIGIN, "$OWN_ORIGIN/").forEach { baseUrl ->
            withServer(clock, mapOf(TestEnv.PUBLIC_BASE_URL to baseUrl)) {
                val session = signIn("hanne@example.test", clock)
                withClue("base URL $baseUrl") {
                    val renamed = send(HttpMethod.Patch, "/api/me", newName, OWN_ORIGIN, cookie = session)
                    renamed.status shouldBe HttpStatusCode.OK
                    renamed.bodyAsText() shouldContain "Changed"
                    val signedOut = send(HttpMethod.Post, "/auth/sign-out", origin = OWN_ORIGIN, cookie = session)
                    signedOut.status shouldBe HttpStatusCode.NoContent
                    getMe(cookie = session).status shouldBe HttpStatusCode.Unauthorized
                }
            }
        }
    }

    @Test
    fun `AC-5 the phone's requests with a bearer token need no origin`() =
        withServer(clock) {
            val phone = signIn("kim@example.test", clock)
            val web = signIn("kim@example.test", clock)
            listOf(null, "https://elsewhere.example.test").forEach { origin ->
                listOf(null, web).forEach { cookie ->
                    withClue("origin $origin, with cookie ${cookie != null}") {
                        val answer = send(HttpMethod.Patch, "/api/me", newName, origin, cookie, bearer = phone)
                        answer.status shouldBe HttpStatusCode.OK
                    }
                }
            }
            send(HttpMethod.Post, "/auth/sign-out", bearer = phone).status shouldBe HttpStatusCode.NoContent
        }
}
