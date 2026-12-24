package app.stow.server.routes

import app.stow.domain.helper.PermissionPreset
import app.stow.server.testing.ActionTestSupport.add
import app.stow.server.testing.ActionTestSupport.tasks
import app.stow.server.testing.HelperConnectingServerTest
import app.stow.server.testing.PlanTestSupport.day
import app.stow.server.testing.PlanTestSupport.planTask
import app.stow.server.testing.SessionTestSupport.count
import app.stow.server.testing.SubtaskTestSupport.shouldApply
import io.kotest.assertions.withClue
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.ktor.client.request.delete
import io.ktor.client.request.header
import io.ktor.client.statement.HttpResponse
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.ApplicationTestBuilder
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test

/**
 * Spec 005 T-7: removing the helper, leaving, and the note the other side gets
 * (AC-16). The contract is on [HelperConnectingServerTest].
 *
 * Alma is the user and Bo the helper.
 */
class HelperEndRouteTest : HelperConnectingServerTest() {
    private companion object {
        val SUPPORT = PermissionPreset.SUPPORT.permissions
        const val NOTHING = """{"invitation": null, "helper": null}"""
        const val PAUSE_A_WEEK = """{"until": "2026-12-22"}"""
    }

    private suspend fun ApplicationTestBuilder.almaAndBo(): Pair<User, User> {
        val alma = signUp("Alma")
        val bo = signUp("Bo")
        join(alma, bo)
        return alma to bo
    }

    private suspend fun ApplicationTestBuilder.delete(
        path: String,
        by: User,
    ): HttpResponse = client.delete(path) { header(HttpHeaders.Authorization, "Bearer ${by.token}") }

    /** Ends the connection of [by], or confirms a note with [query]. */
    private suspend fun ApplicationTestBuilder.end(
        path: String,
        by: User,
        query: String = "",
    ) = withClue("DELETE $path$query") { delete(path + query, by).status shouldBe HttpStatusCode.NoContent }

    /** Who [by] is told their connection has ended with, by the id of the note. */
    private suspend fun ApplicationTestBuilder.notes(
        path: String,
        by: User,
    ): Map<String, String> =
        read(path, by)
            .ok()["ended"]
            ?.jsonArray
            .orEmpty()
            .map { it.jsonObject }
            .associate { it.text("id") to it.text("nickname") }

    private fun JsonObject.text(key: String) = getValue(key).jsonPrimitive.content

    private fun ended(
        id: String,
        nickname: String,
    ) = """, "ended": [{"id": $id, "nickname": "$nickname"}]"""

    @Test
    fun `AC-16 removing the helper ends access at once and only the helper is told until they have seen it`() =
        withServer {
            val (alma, bo) = almaAndBo()
            shouldApply(alma.token, add("add", planTask("s")))
            val open = getPlan(bo.token)

            end(CONNECTION, alma)

            getPlan(bo.token, ifNoneMatch = open.headers[HttpHeaders.ETag])
                .shouldRefuse(HttpStatusCode.Forbidden, "not_connected")
            withClue("the tasks stay") { tasks.get(alma.id, "s").shouldNotBeNull() }
            read(HELPERS, alma).shouldBeJson(NOTHING)
            val id = notes(STATE, bo).keys.single()
            val told = stateJson("NONE", nickname = "null", more = ended(id, "Alma"))
            repeat(2) { read(STATE, bo).shouldBeJson(told) }

            repeat(2) { end(STATE, bo, "?ended=$id") }

            read(STATE, bo).shouldBeJson(stateJson("NONE", nickname = "null"))
        }

    @Test
    fun `AC-16 the helper can leave also during a pause and only the user is told until they have seen it`() =
        withServer {
            val (alma, bo) = almaAndBo()
            post(PAUSE, alma, PAUSE_A_WEEK).ok()

            end(STATE, bo)

            read(STATE, bo).shouldBeJson(stateJson("NONE", nickname = "null"))
            val id = notes(HELPERS, alma).keys.single()
            repeat(2) {
                read(HELPERS, alma).shouldBeJson("""{"invitation": null, "helper": null${ended(id, "Bo")}}""")
            }

            end(CONNECTION, alma, "?ended=$id")

            read(HELPERS, alma).shouldBeJson(NOTHING)
        }

    @Test
    fun `AC-16 confirming a note never ends the connection made after it`() =
        withServer {
            val (alma, bo) = almaAndBo()
            end(STATE, bo)
            val id = notes(HELPERS, alma).keys.single()
            join(alma, bo)

            repeat(2) { end(CONNECTION, alma, "?ended=$id") }
            end(STATE, bo, "?ended=$id")
            listOf(CONNECTION to alma, STATE to bo).forEach { (path, by) ->
                listOf("?ended=", "?ended=x").forEach {
                    withClue(path + it) {
                        delete(path + it, by).shouldRefuse(HttpStatusCode.BadRequest, "invalid_request")
                    }
                }
            }

            read(HELPERS, alma).shouldBeJson(helperJson(SEE_ONLY))
            getPlan(bo.token).status shouldBe HttpStatusCode.OK
        }

    @Test
    fun `AC-16 a note can be confirmed only by the one it is for`() =
        withServer {
            val (alma, bo) = almaAndBo()
            end(CONNECTION, alma)
            val id = notes(STATE, bo).keys.single()

            listOf(CONNECTION to alma, STATE to alma, STATE to signUp("Carl")).forEach { (path, by) ->
                end(path, by, "?ended=$id")
            }

            notes(STATE, bo) shouldBe mapOf(id to "Alma")
        }

    @Test
    fun `AC-16 each ending is told oldest first also when the first was not seen yet`() =
        withServer {
            val (alma, bo) = almaAndBo()
            end(STATE, bo)
            val carl = signUp("Carl")
            join(alma, carl)
            end(STATE, carl)

            notes(HELPERS, alma).values.toList() shouldBe listOf("Bo", "Carl")
        }

    @Test
    fun `AC-16 a waiting connection can be ended by either and its request is gone`() {
        listOf(true, false).forEach { byUser ->
            freshDatabase()
            withServer {
                val alma = signUp("Alma")
                val bo = signUp("Bo")
                join(alma, bo, asked = SUPPORT)
                val request = requestId(alma)

                if (byUser) end(CONNECTION, alma) else end(STATE, bo)

                withClue("by the user: $byUser") {
                    post("$HELPERS/requests/$request", alma, """{"approve": false}""")
                        .shouldRefuse(HttpStatusCode.NotFound, "not_found")
                    notes(HELPERS, alma).values.toList() shouldBe if (byUser) emptyList() else listOf("Bo")
                    notes(STATE, bo).values.toList() shouldBe if (byUser) listOf("Alma") else emptyList()
                    getPlan(bo.token).shouldRefuse(HttpStatusCode.Forbidden, "not_connected")
                }
            }
        }
    }

    @Test
    fun `AC-16 connecting anew starts without the old request and pause and setup rights`() =
        withServer {
            val (alma, bo) = almaAndBo()
            post(ASK, bo, permissionsBody(SUPPORT)).ok()
            post(SETUP, alma, """{"active": true}""").ok()
            post(PAUSE, alma, PAUSE_A_WEEK).ok()
            end(CONNECTION, alma)

            join(alma, bo)

            read(HELPERS, alma).shouldBeJson(helperJson(SEE_ONLY))
            helperPlan(bo.token).permissions.toSet() shouldBe SEE_ONLY
        }

    @Test
    fun `AC-16 an open invitation between the two is dropped and one to somebody else stays`() =
        withServer {
            val (alma, bo) = almaAndBo()
            // Bo has also invited Alma, who has typed the code but not answered.
            val offer = open(invite(bo), alma)
            val dina = signUp("Dina")
            val carls = open(invite(signUp("Carl")), dina)

            end(CONNECTION, alma)

            post(ANSWER, alma, """{"invitationId": $offer}""")
                .shouldRefuse(HttpStatusCode.NotFound, "invalid_invitation")
            read(HELPERS, bo).shouldBeJson(NOTHING)
            post(ANSWER, dina, """{"invitationId": $carls}""").ok()
        }

    @Test
    fun `AC-16 each side can end only their own connection`() =
        withServer {
            val (alma, bo) = almaAndBo()

            end(CONNECTION, bo)
            end(STATE, alma)
            end(CONNECTION, signUp("Carl"))

            read(HELPERS, alma).shouldBeJson(helperJson(SEE_ONLY))
            getPlan(bo.token).status shouldBe HttpStatusCode.OK
            count("helper_end_notes") shouldBe 0
        }

    @Test
    fun `AC-16 when both end it at the same moment there is one note`() =
        withServer {
            val (alma, bo) = almaAndBo()

            coroutineScope {
                listOf(async { delete(CONNECTION, alma) }, async { delete(STATE, bo) })
                    .awaitAll()
                    .forEach { it.status shouldBe HttpStatusCode.NoContent }
            }

            (notes(HELPERS, alma).size + notes(STATE, bo).size) shouldBe 1
        }

    @Test
    fun `AC-16 a note is deleted with the account it is for`() =
        withServer {
            val (alma, bo) = almaAndBo()
            end(CONNECTION, alma)
            count("helper_end_notes") shouldBe 1

            execute("DELETE FROM accounts WHERE id = ${bo.id}")

            count("helper_end_notes") shouldBe 0
        }
}
