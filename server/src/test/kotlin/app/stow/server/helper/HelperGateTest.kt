package app.stow.server.helper

import app.stow.domain.helper.HelperAccess
import app.stow.domain.helper.Permission
import app.stow.server.auth.SESSION_AUTH
import app.stow.server.testing.ActionTestSupport.add
import app.stow.server.testing.HelperServerTest
import app.stow.server.testing.HelperWebTestSupport.send
import app.stow.server.testing.PlanTestSupport.D
import app.stow.server.testing.PlanTestSupport.at
import app.stow.server.testing.PlanTestSupport.day
import app.stow.server.testing.PlanTestSupport.kotlinInstant
import app.stow.server.testing.PlanTestSupport.planTask
import app.stow.server.testing.PlanTestSupport.time
import app.stow.server.testing.RequestLogSupport.withServer
import app.stow.server.testing.SessionTestSupport.signIn
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import io.ktor.client.request.header
import io.ktor.client.request.request
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.server.auth.authenticate
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.route
import io.ktor.server.testing.ApplicationTestBuilder
import kotlinx.datetime.TimeZone
import kotlin.test.Test

/**
 * Spec 005 T-4: the one gate in front of the helper plan routes (plan 005
 * "One gate"; AC-10, AC-15, AC-16).
 *
 * Contract assumed here (for the implementer), in `app.stow.server.helper`:
 *
 *     fun Route.helperGate(
 *         connectionOf: (helperId: Long) -> HelperConnection?,
 *         zoneOf: (userId: Long) -> TimeZone,
 *         clock: java.time.Clock,
 *         build: Route.() -> Unit,
 *     ): Route
 *     val ApplicationCall.helperConnection: HelperConnection   // set by the gate
 *
 * It sits inside `authenticate(SESSION_AUTH)` and looks the connection up for
 * every request. `403 {"result":"not_connected"}` when there is none or it
 * waits for the user; `403 {"result":"paused","until":"<day>"}` during a
 * pause, with the day it ends in the user's time zone.
 *
 * The gate is tested here with a given connection on a route of the test's
 * own; `HelperPauseRouteTest` has a stored pause on the real routes.
 */
class HelperGateTest : HelperServerTest() {
    private companion object {
        const val PROBE = "/test/gate"
        const val NOT_CONNECTED = """{"result":"not_connected"}"""
        const val PAUSED = """{"result":"paused","until":"2026-12-22"}"""

        const val NO_CONNECTION =
            """{"state":"NONE","nickname":null,"permissions":[],"asked":null,"changed":null}"""
        const val INVALID = """{"result":"invalid_request"}"""

        /** The routes a helper uses before or to end a connection, with what a stranger gets there (T-7). */
        val OUTSIDE_GATE =
            mapOf(
                "POST /api/helper/invitation" to (HttpStatusCode.BadRequest to INVALID),
                "POST /api/helper/answer" to (HttpStatusCode.BadRequest to INVALID),
                "GET /api/helper/connection" to (HttpStatusCode.OK to NO_CONNECTION),
                "DELETE /api/helper/connection" to (HttpStatusCode.NoContent to ""),
            )

        /** What would change something about the user, on each of their routes, with `{id}` in the path as theirs. */
        val USER_ROUTES =
            mapOf(
                "GET /api/helpers" to "",
                "GET /api/helpers/preview" to "",
                "GET /api/helpers/activity" to "",
                "GET /api/helpers/alerts" to "",
                "GET /api/helpers/proposals" to "",
                "POST /api/helpers/invitation" to """{"permissions":["SEE_PLAN"]}""",
                "DELETE /api/helpers/invitation" to "{}",
                "PATCH /api/helpers/connection" to """{"permissions":["SEE_PLAN"]}""",
                "DELETE /api/helpers/connection" to "{}",
                "POST /api/helpers/requests/{id}" to """{"approve":true,"permissions":["SEE_PLAN","PUSH_DAY"]}""",
                "POST /api/helpers/setup" to """{"active":true}""",
                "POST /api/helpers/pause" to """{"until":null}""",
                "POST /api/helpers/ask-first" to """{"active":false}""",
                "POST /api/helpers/proposals/{id}" to """{"approve":true}""",
            )
    }

    private suspend fun ApplicationTestBuilder.call(
        path: String,
        bearer: String,
        method: String = "GET",
    ): HttpResponse =
        client.request(path) {
            this.method = HttpMethod.parse(method)
            header(HttpHeaders.Authorization, "Bearer $bearer")
        }

    private suspend fun HttpResponse.shouldRefuseWith(body: String) {
        status shouldBe HttpStatusCode.Forbidden
        bodyAsText() shouldBe body
    }

    /** Runs [block] with a gated route that answers with the permissions the gate gave it. */
    private fun withGate(
        connection: () -> HelperConnection?,
        block: suspend ApplicationTestBuilder.() -> Unit,
    ) = withServer(
        clock,
        testRoutes = {
            authenticate(SESSION_AUTH) {
                route(PROBE) {
                    helperGate({ connection() }, { TimeZone.of("Europe/Copenhagen") }, clock) {
                        get {
                            call.respondText(
                                call.helperConnection.access.permissions
                                    .joinToString(),
                            )
                        }
                    }
                }
            }
        },
        block = block,
    )

    private fun connectionWith(
        pausedUntil: kotlin.time.Instant? = null,
        waiting: Boolean = false,
    ) = HelperConnection(
        id = 1,
        userId = 2,
        helperId = 3,
        waiting = waiting,
        asked = null,
        access = HelperAccess(setOf(Permission.SEE_PLAN), setupRightsUntil = null, pausedUntil = pausedUntil),
    )

    @Test
    fun `AC-10 the gate hands a connected helper's access to the route`() =
        withGate({ connectionWith() }) {
            val answer = call(PROBE, signIn(HELPER_EMAIL, clock))

            answer.status shouldBe HttpStatusCode.OK
            answer.bodyAsText() shouldBe "SEE_PLAN"
        }

    @Test
    fun `AC-10 the gate looks the connection up again for every request`() {
        var connection: HelperConnection? = connectionWith()
        withGate({ connection }) {
            val helper = signIn(HELPER_EMAIL, clock)
            call(PROBE, helper).status shouldBe HttpStatusCode.OK

            connection = null

            call(PROBE, helper).shouldRefuseWith(NOT_CONNECTED)
        }
    }

    @Test
    fun `AC-10 a connection that waits for the user gives no access`() =
        withGate({ connectionWith(waiting = true) }) {
            call(PROBE, signIn(HELPER_EMAIL, clock)).shouldRefuseWith(NOT_CONNECTED)
        }

    @Test
    fun `AC-15 a paused helper gets only the day the pause ends`() {
        // Midnight on Tuesday 22 December in Copenhagen is still 21 December in UTC.
        val until = kotlinInstant(at(day(7), time(0)))
        withGate({ connectionWith(pausedUntil = until) }) {
            call(PROBE, signIn(HELPER_EMAIL, clock)).shouldRefuseWith(PAUSED)
        }
    }

    @Test
    fun `AC-15 access is back when the pause has ended`() {
        val until = kotlinInstant(at(D, time(12)))
        withGate({ connectionWith(pausedUntil = until) }) {
            val helper = signIn(HELPER_EMAIL, clock)
            clock.setTo(at(D, time(11, 59)))
            call(PROBE, helper).status shouldBe HttpStatusCode.Forbidden

            clock.setTo(at(D, time(12)))

            call(PROBE, helper).status shouldBe HttpStatusCode.OK
        }
    }

    @Test
    fun `AC-10 every helper route refuses someone without a connection`() {
        // Only the routes a helper uses before or to end a connection may be left out here, each by name.
        var routes = emptyList<ServedRoute>()
        withServer(clock, testRoutes = { routes = servedRoutes().filter { it.isForHelpers } }) {
            signedIn(plan, planTask("s"))
            val stranger = signIn(HELPER_EMAIL, clock)

            routes shouldContain ServedRoute("GET", PLAN)
            routes shouldContain ServedRoute("POST", HELPER_ACTIONS)
            routes shouldContain ServedRoute("GET", HELPER_PUSH_PREVIEW)
            routes shouldContain ServedRoute("POST", "/api/helper/handled")
            routes shouldContain ServedRoute("PATCH", "/api/helper/alert-settings")
            val (outside, gated) = routes.partition { it.toString() in OUTSIDE_GATE }
            outside.map { it.toString() } shouldContainExactlyInAnyOrder OUTSIDE_GATE.keys
            outside.forEach { route ->
                withClue("$route tells a stranger nothing") {
                    val answer = call(route.path, stranger, route.method)
                    (answer.status to answer.bodyAsText()) shouldBe OUTSIDE_GATE[route.toString()]
                }
            }
            gated.forEach { route ->
                withClue(route) {
                    call(route.path.replace("{id}", "s"), stranger, route.method).shouldRefuseWith(NOT_CONNECTED)
                }
            }
        }
    }

    @Test
    fun `AC-10 AC-45 every route of a user and their helper refuses someone who is not signed in`() {
        var routes = emptyList<ServedRoute>()
        withServer(clock, testRoutes = { routes = servedRoutes().filter { it.path.startsWith("/api/helper") } }) {
            startApplication()
            routes.count { !it.isForHelpers } shouldBe USER_ROUTES.size
            routes.forEach { route ->
                withClue(route) {
                    val answer = send(HttpMethod.parse(route.method), route.path.replace("{id}", "1"))
                    answer.status shouldBe HttpStatusCode.Unauthorized
                }
            }
        }
    }

    /** A new route of the user's has to be put in [USER_ROUTES]. */
    @Test
    fun `AC-10 AC-13 a helper with every permission sees and changes nothing on the user's own routes`() {
        var routes = emptyList<ServedRoute>()
        withServer(clock, testRoutes = { routes = servedRoutes().filter { it.path.startsWith("/api/helpers") } }) {
            val user = signedIn(plan, planTask("s", title = "Delt opgave"))
            routes.map { it.toString() } shouldContainExactlyInAnyOrder USER_ROUTES.keys
            val helper = helperOf(user, Permission.entries.toSet() - Permission.PUSH_DAY)
            send(HttpMethod.Post, "/api/helpers/ask-first", """{"active":true}""", bearer = user.token)
            postAsHelper(helper, add("add", planTask("wanted", title = "Foreslået opgave")))
            val asked = """{"permissions":["SEE_PLAN","PUSH_DAY"]}"""
            send(HttpMethod.Post, "/api/helper/requests", asked, bearer = helper).status shouldBe HttpStatusCode.OK

            suspend fun userSees() =
                listOf("", "/proposals").map { call("/api/helpers$it", user.token).bodyAsText() } +
                    call(PLAN, helper).bodyAsText()
            val before = userSees()
            val ids = before.map { Regex(""""id":(\d+)""").find(it)?.groupValues?.get(1) }

            routes.forEach { route ->
                val id = if ("/requests/" in route.path) ids[0] else ids[1]
                val path = route.path.replace("{id}", checkNotNull(id))
                val body = USER_ROUTES.getValue(route.toString())
                val answer = send(HttpMethod.parse(route.method), path, body, bearer = helper).bodyAsText()
                withClue("$route shows $answer") {
                    listOf("Delt opgave", "Foreslået opgave").none { it in answer } shouldBe true
                }
                withClue("$route changes something") { userSees() shouldBe before }
            }
        }
    }

    @Test
    fun `AC-10 a waiting or ended connection gives no plan`() =
        withServer {
            val user = signedIn(plan, planTask("s"))
            val helper = helperOf(user, asked = SEE_ONLY)
            getPlan(helper).shouldRefuseWith(NOT_CONNECTED)

            connections.end(checkNotNull(connections.ofUser(user.id)).id)
            val connection = connect(user)
            val etag = getPlan(helper).also { it.status shouldBe HttpStatusCode.OK }.headers[HttpHeaders.ETag]
            connections.end(connection.id)

            withClue("also with the ETag of the last answer") {
                getPlan(helper, ifNoneMatch = etag).shouldRefuseWith(NOT_CONNECTED)
            }
        }

    @Test
    fun `AC-10 the plan needs a session and the permission to see it`() =
        withServer {
            val user = signedIn(plan, planTask("s"))
            val helper = helperOf(user, setOf(Permission.ADD_TASKS))

            getPlan(bearer = null).status shouldBe HttpStatusCode.Unauthorized
            getPlan(helper).shouldRefuseWith("""{"result":"not_allowed"}""")
        }
}
