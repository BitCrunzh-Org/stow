package app.stow.server.routes

import app.stow.domain.helper.Permission
import app.stow.domain.helper.PermissionPreset
import app.stow.server.testing.HelperConnectingServerTest
import app.stow.server.testing.HelperWebTestSupport.send
import io.kotest.assertions.withClue
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import kotlin.test.Test

/**
 * Spec 005 T-7: answering an offer, asking for other permissions and changing
 * them (AC-8, AC-11). The contract is on [HelperConnectingServerTest].
 *
 * Alma is the user and Bo the helper; Carl is another user.
 */
class HelperPermissionRouteTest : HelperConnectingServerTest() {
    private companion object {
        val SUPPORT = PermissionPreset.SUPPORT.permissions
        val CO_PLANNER = PermissionPreset.CO_PLANNER.permissions
        const val DECLINE = """{"approve": false}"""

        fun approve(permissions: Set<Permission>) = """{"approve": true, "permissions": ${names(permissions)}}"""
    }

    // ---------------------------------------------------------------- AC-8, the helper's answer

    @Test
    fun `AC-8 accepting the offer connects both at once and the helper view opens`() =
        withServer {
            val alma = signUp("Alma")
            val bo = signUp("Bo")
            val offer = open(invite(alma, SUPPORT), bo)

            val answer = post(ANSWER, bo, """{"invitationId": $offer}""")

            answer.shouldBeJson(stateJson("CONNECTED", SUPPORT))
            read(STATE, bo).shouldBeJson(stateJson("CONNECTED", SUPPORT))
            read(HELPERS, alma).shouldBeJson(helperJson(SUPPORT))
            helperPlan(bo.token).permissions.toSet() shouldBe SUPPORT
        }

    @Test
    fun `AC-8 a helper who asks for other permissions waits and sees nothing until the user has answered`() =
        withServer {
            val alma = signUp("Alma")
            val bo = signUp("Bo")
            val offer = open(invite(alma, SUPPORT), bo)

            val answer = post(ANSWER, bo, """{"invitationId": $offer, "permissions": ${names(CO_PLANNER)}}""")

            answer.shouldBeJson(stateJson("WAITING", asked = CO_PLANNER))
            read(STATE, bo).shouldBeJson(stateJson("WAITING", asked = CO_PLANNER))
            val request = """{"id": ${requestId(alma)}, "permissions": ${ordered(CO_PLANNER)}}"""
            read(HELPERS, alma).shouldBeJson(helperJson(SUPPORT, waiting = true, request = request))
            getPlan(bo.token).shouldRefuse(HttpStatusCode.Forbidden, "not_connected")
        }

    @Test
    fun `AC-8 the user can approve or adjust or decline what the helper asked for before connecting`() {
        val fewer = SUPPORT - Permission.ADD_TASKS
        // Declined, the offer stands: the user made it, and once settled both are connected.
        val settled = mapOf(approve(CO_PLANNER) to CO_PLANNER, approve(fewer) to fewer, DECLINE to SUPPORT)
        settled.forEach { (answer, permissions) ->
            freshDatabase()
            withServer {
                val alma = signUp("Alma")
                val bo = signUp("Bo")
                join(alma, bo, offered = SUPPORT, asked = CO_PLANNER)

                val body = post("$HELPERS/requests/${requestId(alma)}", alma, answer)

                withClue(answer) {
                    body.shouldBeJson(helperJson(permissions))
                    read(STATE, bo).shouldBeJson(stateJson("CONNECTED", permissions))
                    helperPlan(bo.token).permissions.toSet() shouldBe permissions
                }
            }
        }
    }

    @Test
    fun `AC-8 an offer can be answered once and only by the helper who typed the code`() =
        withServer {
            val alma = signUp("Alma")
            val bo = signUp("Bo")
            val answer = """{"invitationId": ${open(invite(alma), bo)}}"""

            post(ANSWER, signUp("Dina"), answer).shouldRefuse(HttpStatusCode.NotFound, "invalid_invitation")
            post(ANSWER, bo, """{"invitationId": 999999}""").shouldRefuse(HttpStatusCode.NotFound, "invalid_invitation")
            post(ANSWER, bo, answer).ok()

            post(ANSWER, bo, answer).shouldRefuse(HttpStatusCode.NotFound, "invalid_invitation")
        }

    @Test
    fun `AC-8 an answer with a bad body is refused and never taken as accepting`() =
        withServer {
            val alma = signUp("Alma")
            val bo = signUp("Bo")
            val offer = open(invite(alma), bo)
            val bad = BAD_LISTS.map { """{"invitationId": $offer, "permissions": $it}""" } + listOf("", "{}", "[]")

            bad.forEach {
                withClue(it) { post(ANSWER, bo, it).shouldRefuse(HttpStatusCode.BadRequest, "invalid_request") }
            }

            connections.ofUser(alma.id) shouldBe null
        }

    @Test
    fun `AC-8 someone without a connection is told only that`() =
        withServer {
            val state = read(STATE, signUp("Bo"))

            state.shouldBeJson(stateJson("NONE", nickname = "null"))
            state.headers[HttpHeaders.CacheControl].shouldNotBeNull() shouldBe "no-store"
        }

    // ---------------------------------------------------------------- AC-11, the user changes permissions

    @Test
    fun `AC-11 a changed permission counts from the next request also for a page that is open`() =
        withServer {
            val alma = signUp("Alma")
            val bo = signUp("Bo")
            join(alma, bo, SUPPORT)
            val open = getPlan(bo.token)

            change(alma, WITHOUT_HISTORY).shouldBeJson(helperJson(WITHOUT_HISTORY))

            val next = getPlan(bo.token, ifNoneMatch = open.headers[HttpHeaders.ETag]).plan()
            next.permissions.toSet() shouldBe WITHOUT_HISTORY
            next.moves shouldBe null
        }

    @Test
    fun `AC-11 the helper is told what changed until they have seen it`() =
        withServer {
            val alma = signUp("Alma")
            val bo = signUp("Bo")
            join(alma, bo, SUPPORT)
            val now = SUPPORT - Permission.ADD_TASKS + Permission.MARK
            change(alma, SUPPORT - Permission.ADD_TASKS)
            change(alma, now)
            val told = stateJson("CONNECTED", now, changed = """{"added": ["MARK"], "removed": ["ADD_TASKS"]}""")

            repeat(2) { read(STATE, bo).shouldBeJson(told) }
            post(SEEN, bo, permissionsBody(now)).status shouldBe HttpStatusCode.NoContent

            read(STATE, bo).shouldBeJson(stateJson("CONNECTED", now))
        }

    @Test
    fun `AC-11 a change made after the page was shown is still told`() =
        withServer {
            val alma = signUp("Alma")
            val bo = signUp("Bo")
            join(alma, bo, SUPPORT)
            change(alma, WITHOUT_HISTORY)
            change(alma, SEE_ONLY)

            // Bo's page still showed the first change when he read it.
            post(SEEN, bo, permissionsBody(WITHOUT_HISTORY)).status shouldBe HttpStatusCode.NoContent

            val changed = """{"added": ["SEE_HISTORY"], "removed": []}"""
            read(STATE, bo).shouldBeJson(stateJson("CONNECTED", SEE_ONLY, changed = changed))
        }

    @Test
    fun `AC-11 a change with a bad list of permissions is refused whole`() =
        withServer {
            val alma = signUp("Alma")
            val bo = signUp("Bo")
            join(alma, bo, SUPPORT)

            (BAD_LISTS.map { """{"permissions": $it}""" } + listOf("", "{}", "[]")).forEach {
                withClue(it) {
                    send(HttpMethod.Patch, CONNECTION, it, bearer = alma.token)
                        .shouldRefuse(HttpStatusCode.BadRequest, "invalid_request")
                }
            }

            helperPlan(bo.token).permissions.toSet() shouldBe SUPPORT
        }

    @Test
    fun `AC-11 only a settled connection can be changed so a waiting one is not opened by it`() =
        withServer {
            val alma = signUp("Alma")
            val bo = signUp("Bo")
            change(alma, SEE_ONLY).shouldRefuse(HttpStatusCode.Conflict, "not_connected")
            join(alma, bo, SUPPORT, asked = CO_PLANNER)

            change(alma, CO_PLANNER).shouldRefuse(HttpStatusCode.Conflict, "not_connected")

            getPlan(bo.token).shouldRefuse(HttpStatusCode.Forbidden, "not_connected")
        }

    // ---------------------------------------------------------------- AC-11, the helper asks for more

    @Test
    fun `AC-11 asking for more changes nothing until the user approves`() =
        withServer {
            val alma = signUp("Alma")
            val bo = signUp("Bo")
            join(alma, bo, SUPPORT)

            post(ASK, bo, permissionsBody(CO_PLANNER)).shouldBeJson(stateJson("CONNECTED", SUPPORT, CO_PLANNER))

            helperPlan(bo.token).permissions.toSet() shouldBe SUPPORT
            val id = requestId(alma)
            val request = """{"id": $id, "permissions": ${ordered(CO_PLANNER)}}"""
            read(HELPERS, alma).shouldBeJson(helperJson(SUPPORT, request = request))

            post("$HELPERS/requests/$id", alma, approve(CO_PLANNER)).shouldBeJson(helperJson(CO_PLANNER))
            helperPlan(bo.token).permissions.toSet() shouldBe CO_PLANNER
        }

    @Test
    fun `AC-11 a declined request leaves the permissions as they are`() =
        withServer {
            val alma = signUp("Alma")
            val bo = signUp("Bo")
            join(alma, bo, SUPPORT)
            post(ASK, bo, permissionsBody(CO_PLANNER)).ok()

            post("$HELPERS/requests/${requestId(alma)}", alma, DECLINE).shouldBeJson(helperJson(SUPPORT))

            read(STATE, bo).shouldBeJson(stateJson("CONNECTED", SUPPORT))
        }

    @Test
    fun `AC-11 a new request replaces the open one so the user cannot approve what they have not seen`() =
        withServer {
            val alma = signUp("Alma")
            val bo = signUp("Bo")
            join(alma, bo, SEE_ONLY)
            post(ASK, bo, permissionsBody(SUPPORT)).ok()
            val shown = requestId(alma)

            post(ASK, bo, permissionsBody(CO_PLANNER)).ok()

            requestId(alma) shouldNotBe shown
            post("$HELPERS/requests/$shown", alma, approve(SUPPORT)).shouldRefuse(HttpStatusCode.NotFound, "not_found")
            read(STATE, bo).shouldBeJson(stateJson("CONNECTED", SEE_ONLY, CO_PLANNER))
        }

    @Test
    fun `AC-11 a request is settled once and only by the user it was made to`() =
        withServer {
            val alma = signUp("Alma")
            val bo = signUp("Bo")
            join(alma, bo, SUPPORT)
            post(ASK, bo, permissionsBody(CO_PLANNER)).ok()
            val request = "$HELPERS/requests/${requestId(alma)}"

            listOf(bo, signUp("Carl")).forEach {
                post(request, it, approve(CO_PLANNER)).shouldRefuse(HttpStatusCode.NotFound, "not_found")
            }
            post("$HELPERS/requests/x", alma, DECLINE).shouldRefuse(HttpStatusCode.NotFound, "not_found")
            post(request, alma, DECLINE).ok()

            post(request, alma, approve(CO_PLANNER)).shouldRefuse(HttpStatusCode.NotFound, "not_found")
            helperPlan(bo.token).permissions.toSet() shouldBe SUPPORT
        }

    @Test
    fun `AC-11 an unclear answer to a request is refused and the request stays open`() =
        withServer {
            val alma = signUp("Alma")
            join(alma, signUp("Bo"), SUPPORT, asked = CO_PLANNER)
            val id = requestId(alma)
            val bad =
                BAD_LISTS.map { """{"approve": true, "permissions": $it}""" } +
                    listOf("", "{}", """{"approve": true}""", permissionsBody(CO_PLANNER))

            bad.forEach {
                withClue(it) {
                    post("$HELPERS/requests/$id", alma, it).shouldRefuse(HttpStatusCode.BadRequest, "invalid_request")
                }
            }

            requestId(alma) shouldBe id
        }

    @Test
    fun `AC-11 a request with a bad list of permissions is not stored`() =
        withServer {
            val alma = signUp("Alma")
            val bo = signUp("Bo")
            join(alma, bo, SUPPORT)

            (BAD_LISTS.map { """{"permissions": $it}""" } + listOf("", "{}")).forEach {
                withClue(it) { post(ASK, bo, it).shouldRefuse(HttpStatusCode.BadRequest, "invalid_request") }
            }

            read(HELPERS, alma).shouldBeJson(helperJson(SUPPORT))
        }

    @Test
    fun `AC-11 the helper's own requests to the user's routes never change the connection`() =
        withServer {
            val alma = signUp("Alma")
            val bo = signUp("Bo")
            join(alma, bo, SUPPORT)

            change(bo, CO_PLANNER).shouldRefuse(HttpStatusCode.Conflict, "not_connected")
            send(HttpMethod.Delete, INVITATION, bearer = bo.token).status shouldBe HttpStatusCode.NoContent
            read(HELPERS, bo).shouldBeJson("""{"invitation": null, "helper": null}""")

            read(HELPERS, alma).shouldBeJson(helperJson(SUPPORT))
            read(STATE, bo).shouldBeJson(stateJson("CONNECTED", SUPPORT))
        }
}
