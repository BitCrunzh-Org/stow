package app.stow.server.routes

import app.stow.api.Action
import app.stow.domain.helper.Permission
import app.stow.domain.helper.PermissionPreset
import app.stow.server.testing.ActionTestSupport.add
import app.stow.server.testing.HelperConnectingServerTest
import app.stow.server.testing.HelperWebTestSupport.send
import app.stow.server.testing.PlanTestSupport.D
import app.stow.server.testing.PlanTestSupport.at
import app.stow.server.testing.PlanTestSupport.day
import app.stow.server.testing.PlanTestSupport.planTask
import app.stow.server.testing.PlanTestSupport.time
import app.stow.server.testing.RequestLogSupport.withServer
import app.stow.server.testing.SubtaskTestSupport.shouldApply
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.shouldBe
import io.ktor.client.statement.HttpResponse
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.ApplicationTestBuilder
import kotlin.test.Test

/**
 * Spec 005 T-7: temporary setup rights and pausing the helper (AC-14, AC-15).
 * The contract is on [HelperConnectingServerTest].
 *
 * Alma is the user and Bo the helper. It is 09:00 on day D, Tuesday 15
 * December 2026, in Copenhagen, where Alma is; that is 08:00 in UTC.
 */
class HelperPauseRouteTest : HelperConnectingServerTest() {
    private companion object {
        const val GIVE = """{"active": true}"""
        const val DONE = """{"active": false}"""
        const val RESUME = """{"until": null}"""
        const val SETUP_UNTIL = """, "setupUntil": "2026-12-16T08:00:00Z""""
        const val PAUSED_UNTIL = """, "pausedUntil": "2026-12-17""""
        const val PAUSED = """{"result": "paused", "until": "2026-12-17"}"""
        const val LEAVE = "DELETE /api/helper/connection"
        val SETUP_RIGHTS = setOf(Permission.ADD_TASKS, Permission.EDIT_ALL, Permission.CHANGE_CAPACITY)

        fun until(day: Any) = """{"until": "$day"}"""
    }

    /** Alma with a plan and Bo, who may only see it. */
    private suspend fun ApplicationTestBuilder.almaAndBo(): Pair<User, User> {
        val alma = signUp("Alma")
        val bo = signUp("Bo")
        shouldApply(alma.token, Action.UpdatePlanSettings("settings", plan), add("add", planTask("s")))
        join(alma, bo)
        return alma to bo
    }

    private suspend fun ApplicationTestBuilder.permissionsOf(by: User) = helperPlan(by.token).permissions.toSet()

    private suspend fun HttpResponse.shouldBePaused() = shouldBeJson(PAUSED, HttpStatusCode.Forbidden)

    // ---------------------------------------------------------------- AC-14

    @Test
    fun `AC-14 setup rights hold for 24 hours and then only the chosen permissions are left`() =
        withServer {
            val (alma, bo) = almaAndBo()

            post(SETUP, alma, GIVE).shouldBeJson(helperJson(SEE_ONLY, more = SETUP_UNTIL))

            read(HELPERS, alma).shouldBeJson(helperJson(SEE_ONLY, more = SETUP_UNTIL))
            read(STATE, bo).shouldBeJson(stateJson("CONNECTED", SEE_ONLY, more = SETUP_UNTIL))
            clock.setTo(at(day(1), time(8, 59)))
            permissionsOf(bo) shouldBe SEE_ONLY + SETUP_RIGHTS

            clock.setTo(at(day(1), time(9)))

            permissionsOf(bo) shouldBe SEE_ONLY
            read(HELPERS, alma).shouldBeJson(helperJson(SEE_ONLY))
            read(STATE, bo).shouldBeJson(stateJson("CONNECTED", SEE_ONLY))
        }

    @Test
    fun `AC-14 Setup done ends the setup rights at once`() =
        withServer {
            val (alma, bo) = almaAndBo()
            post(SETUP, alma, GIVE).ok()
            permissionsOf(bo) shouldBe SEE_ONLY + SETUP_RIGHTS

            repeat(2) { post(SETUP, alma, DONE).shouldBeJson(helperJson(SEE_ONLY)) }

            permissionsOf(bo) shouldBe SEE_ONLY
            read(STATE, bo).shouldBeJson(stateJson("CONNECTED", SEE_ONLY))
        }

    @Test
    fun `AC-14 giving setup rights that still hold does not make them last longer`() =
        withServer {
            val (alma, bo) = almaAndBo()
            post(SETUP, alma, GIVE).ok()
            clock.setTo(at(D, time(20)))

            post(SETUP, alma, GIVE).shouldBeJson(helperJson(SEE_ONLY, more = SETUP_UNTIL))

            clock.setTo(at(day(1), time(9)))
            permissionsOf(bo) shouldBe SEE_ONLY
            // They have ended, so these are new ones.
            val anew = """, "setupUntil": "2026-12-17T08:00:00Z""""
            post(SETUP, alma, GIVE).shouldBeJson(helperJson(SEE_ONLY, more = anew))
        }

    @Test
    fun `AC-14 an unclear setup request is refused and gives nothing`() =
        withServer {
            val (alma, bo) = almaAndBo()

            listOf("", "{}", "[]", """{"active": null}""", """{"active": "perhaps"}""").forEach {
                withClue(it) { post(SETUP, alma, it).shouldRefuse(HttpStatusCode.BadRequest, "invalid_request") }
            }

            permissionsOf(bo) shouldBe SEE_ONLY
        }

    // ---------------------------------------------------------------- AC-15

    @Test
    fun `AC-15 during a pause every helper route but leaving gives only the day it ends`() {
        var routes = emptyList<ServedRoute>()
        withServer(clock, testRoutes = { routes = servedRoutes().filter { it.isForHelpers } }) {
            val (alma, bo) = almaAndBo()
            val open = getPlan(bo.token)

            post(PAUSE, alma, until(day(2))).shouldBeJson(helperJson(SEE_ONLY, more = PAUSED_UNTIL))

            read(HELPERS, alma).shouldBeJson(helperJson(SEE_ONLY, more = PAUSED_UNTIL))
            withClue("a page that is open") {
                getPlan(bo.token, ifNoneMatch = open.headers[HttpHeaders.ETag]).shouldBePaused()
            }
            routes.map { it.toString() } shouldContain LEAVE
            routes.filter { it.toString() != LEAVE }.forEach { route ->
                val path = route.path.replace("{id}", "s")
                withClue("$route") {
                    send(HttpMethod.parse(route.method), path, bearer = bo.token).shouldBePaused()
                }
            }
        }
    }

    @Test
    fun `AC-15 a pause ends by itself when the chosen day starts where the user is`() =
        withServer {
            val (alma, bo) = almaAndBo()
            post(PAUSE, alma, until(day(2))).ok()

            clock.setTo(at(day(1), time(23, 59)))
            getPlan(bo.token).shouldBePaused()

            clock.setTo(at(day(2), time(0)))

            permissionsOf(bo) shouldBe SEE_ONLY
            read(STATE, bo).shouldBeJson(stateJson("CONNECTED", SEE_ONLY))
            read(HELPERS, alma).shouldBeJson(helperJson(SEE_ONLY))
        }

    @Test
    fun `AC-15 the user can choose another day and resume early`() =
        withServer {
            val (alma, bo) = almaAndBo()
            post(PAUSE, alma, until(day(7))).ok()
            post(PAUSE, alma, until(day(2))).shouldBeJson(helperJson(SEE_ONLY, more = PAUSED_UNTIL))
            getPlan(bo.token).shouldBePaused()

            repeat(2) { post(PAUSE, alma, RESUME).shouldBeJson(helperJson(SEE_ONLY)) }

            permissionsOf(bo) shouldBe SEE_ONLY
        }

    @Test
    fun `AC-15 a pause without a later day is refused and an earlier pause stays`() =
        withServer {
            val (alma, bo) = almaAndBo()
            // Already Wednesday where Alma is, but still Tuesday in UTC.
            clock.setTo(at(day(1), time(0, 30)))
            post(PAUSE, alma, until(day(2))).ok()
            val bad = listOf(D, day(1), "2026-02-30", "soon", "+99999-12-31").map(::until)

            (bad + listOf("", "{}", "[]", """{"until": 7}""")).forEach {
                withClue(it) { post(PAUSE, alma, it).shouldRefuse(HttpStatusCode.BadRequest, "invalid_request") }
            }

            getPlan(bo.token).shouldBePaused()
        }

    @Test
    fun `AC-15 only the user can give setup rights or resume and only with a settled connection`() =
        withServer {
            val (alma, bo) = almaAndBo()
            post(PAUSE, alma, until(day(2))).ok()
            val carl = signUp("Carl")
            join(carl, signUp("Dina"), asked = PermissionPreset.SUPPORT.permissions)

            listOf(bo, carl).forEach { by ->
                listOf(SETUP to GIVE, SETUP to DONE, PAUSE to until(day(3)), PAUSE to RESUME).forEach { (path, body) ->
                    withClue("$path $body") {
                        post(path, by, body).shouldRefuse(HttpStatusCode.Conflict, "not_connected")
                    }
                }
            }

            getPlan(bo.token).shouldBePaused()
            read(HELPERS, alma).shouldBeJson(helperJson(SEE_ONLY, more = PAUSED_UNTIL))
        }
}
