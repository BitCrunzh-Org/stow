package app.stow.server.routes

import app.stow.api.Action
import app.stow.domain.helper.Permission
import app.stow.server.testing.ActionTestSupport.applied
import app.stow.server.testing.ActionTestSupport.results
import app.stow.server.testing.HelperTransparencyServerTest
import app.stow.server.testing.PlanTestSupport.D
import app.stow.server.testing.PlanTestSupport.at
import app.stow.server.testing.PlanTestSupport.day
import app.stow.server.testing.PlanTestSupport.planTask
import app.stow.server.testing.PlanTestSupport.time
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.ApplicationTestBuilder
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test

/**
 * Spec 005 T-19, first part: which day the helper was last active (AC-12, OQ-5 no. 5; AC-15, AC-16). The contract and
 * the readings are on [HelperTransparencyServerTest].
 */
class HelperLastActiveRouteTest : HelperTransparencyServerTest() {
    /** The day as `GET /api/helpers` has it, or null when the field is left out. */
    private suspend fun ApplicationTestBuilder.lastActive(alma: User): String? =
        read(HELPERS, alma)
            .ok()
            .getValue("helper")
            .jsonObject["lastActive"]
            ?.jsonPrimitive
            ?.content

    @Test
    fun `AC-12 the user sees the last day the helper's page asked for the plan as days go where the user is`() =
        withServer {
            val alma = almaWith(plan, planTask("s"))
            val bo = helperFor(alma)
            withClue("before the first time") { lastActive(alma) shouldBe null }

            val open = getPlan(bo.token)
            lastActive(alma) shouldBe "$D"

            clock.setTo(at(day(3), time(9)))
            read(PREVIEW, alma).ok()
            withClue("the user looking is not the helper") { lastActive(alma) shouldBe "$D" }

            // 23:15 on D+3 in UTC.
            clock.setTo(at(day(4), time(0, 15)))
            getPlan(bo.token, ifNoneMatch = open.headers[HttpHeaders.ETag])
            lastActive(alma) shouldBe "${day(4)}"
        }

    @Test
    fun `AC-12 a helper who does something was active that day`() =
        withServer {
            val alma = almaWith(plan, planTask("s"))
            val bo = helperFor(alma, Permission.entries.toSet())

            postAsHelper(bo.token, Action.MarkDone("1", "s", D)).results() shouldContainExactly listOf(applied("1"))

            lastActive(alma) shouldBe "$D"
        }

    @Test
    fun `AC-12 AC-15 AC-16 being refused is not being active and a new connection starts without a day`() =
        withServer {
            val alma = almaWith(plan, planTask("s"))
            val bo = signUp("Bo")
            join(alma, bo, asked = SUPPORT)
            getPlan(bo.token).status shouldBe HttpStatusCode.Forbidden
            withClue("waiting for the user") { lastActive(alma) shouldBe null }
            val yes = """{"approve": true, "permissions": ${names(SUPPORT)}}"""
            post("$HELPERS/requests/${requestId(alma)}", alma, yes).ok()
            helperPlan(bo.token)

            post(PAUSE, alma, until(day(2))).ok()
            clock.setTo(at(day(1), time(9)))
            getPlan(bo.token).status shouldBe HttpStatusCode.Forbidden
            withClue("during a pause") { lastActive(alma) shouldBe "$D" }

            remove(CONNECTION, alma).status shouldBe HttpStatusCode.NoContent
            join(alma, bo, SUPPORT)
            withClue("the same helper again") { lastActive(alma) shouldBe null }
        }

    /** The page asks every minute. */
    @Test
    fun `AC-12 the day is written once and not for every poll`() =
        withServer {
            val alma = almaWith(plan, planTask("s"))
            val bo = helperFor(alma)
            helperPlan(bo.token)
            val fail = "SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'no'"
            execute("CREATE TRIGGER broken BEFORE UPDATE ON helper_connections FOR EACH ROW $fail")

            clock.setTo(at(D, time(23, 59)))
            helperPlan(bo.token)

            execute("DROP TRIGGER broken")
            lastActive(alma) shouldBe "$D"
        }
}
