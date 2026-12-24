package app.stow.server.routes

import app.stow.api.Action
import app.stow.api.BusyBlockDto
import app.stow.api.RepeatRuleDto
import app.stow.domain.helper.Permission
import app.stow.domain.helper.PermissionPreset
import app.stow.server.db.MigrationsTest
import app.stow.server.testing.ActionTestSupport.applied
import app.stow.server.testing.ActionTestSupport.results
import app.stow.server.testing.HelperTransparencyServerTest
import app.stow.server.testing.PlanTestSupport.D
import app.stow.server.testing.PlanTestSupport.at
import app.stow.server.testing.PlanTestSupport.day
import app.stow.server.testing.PlanTestSupport.planTask
import app.stow.server.testing.PlanTestSupport.time
import app.stow.server.testing.SessionTestSupport.query
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.ApplicationTestBuilder
import kotlinx.datetime.DayOfWeek
import kotlin.test.Test

/**
 * Spec 005 T-19, first part: "See what <helper> sees" (AC-12, with AC-10, AC-15 to AC-17). The contract and the
 * readings are on [HelperTransparencyServerTest]. What a helper gets is tested with `GET /api/helper/plan`.
 */
class HelperPreviewRouteTest : HelperTransparencyServerTest() {
    private companion object {
        const val PRIVATE = "PrivatMarkør Vd31"
        val ALL = Permission.entries.toSet()

        /** Lists the plan must have something in, so that the comparison is about all of it. */
        val TOLD =
            "tasks occurrences busy moves alerts sliding toTell proposals slidingQuestions".split(" ")
    }

    /** At 10:00 on D: a late medicine, a move and a waiting proposal by Bo, and private content beside them. */
    private suspend fun ApplicationTestBuilder.fullPlan(): Pair<User, User> {
        val busy = BusyBlockDto(DayOfWeek.entries, time(20), time(21), 1, 0, emptyList(), PRIVATE, private = true)
        val settings = plan.copy(busy = listOf(busy))
        val hidden = planTask("p", title = PRIVATE, note = PRIVATE).copy(private = true)
        val alma = almaWith(settings, medicine(), planTask("s"), hidden)
        val bo = helperFor(alma, ALL)
        askFirst(alma).ok()
        propose(bo, planTask("wanted", date = day(3)))
        clock.setTo(at(D, time(10)))
        postAsHelper(bo.token, Action.MoveByHand("move", "s", D, day(1), null)).results() shouldContainExactly
            listOf(applied("move"))
        execute("UPDATE occurrences SET move_count = 3")
        askAboutSliding(alma, "s")
        return alma to bo
    }

    private suspend fun ApplicationTestBuilder.shouldSeeTheSame(
        alma: User,
        bo: User,
    ): String {
        val seen = getPlan(bo.token)
        val preview = read(PREVIEW, alma)
        (seen.status to preview.status) shouldBe (HttpStatusCode.OK to HttpStatusCode.OK)
        val text = preview.bodyAsText()
        text shouldBe seen.bodyAsText()
        text shouldNotContain PRIVATE
        return text
    }

    @Test
    fun `AC-12 AC-17 the preview is word for word what the helper gets with whatever they may do`() =
        withServer {
            val (alma, bo) = fullPlan()
            val whole = shouldSeeTheSame(alma, bo)
            TOLD.forEach { withClue(it) { whole shouldContain Regex(""""$it":\[[^]]""") } }

            listOf(PermissionPreset.CO_PLANNER.permissions, SUPPORT, SEE_ONLY, WITHOUT_HISTORY).forEach {
                change(alma, it).ok()
                withClue("$it") { shouldSeeTheSame(alma, bo) }
            }

            val before = shouldSeeTheSame(alma, bo)
            post("/api/helpers/setup", alma, """{"active": true}""").ok()
            withClue("with setup rights") {
                val now = shouldSeeTheSame(alma, bo)
                (now == before) shouldBe false
            }
        }

    @Test
    fun `AC-12 AC-15 during a pause the preview says until when as the helper then sees nothing`() =
        withServer {
            val (alma, bo) = fullPlan()
            post(PAUSE, alma, until(day(2))).ok()

            read(PREVIEW, alma).shouldBeJson(
                """{"result": "paused", "until": "2026-12-17"}""",
                HttpStatusCode.Conflict,
            )

            clock.setTo(at(day(2), time(0)))
            withClue("the pause has ended") { shouldSeeTheSame(alma, bo) }
            post(PAUSE, alma, until(day(4))).ok()
            post(PAUSE, alma, RESUME).ok()
            withClue("resumed early") { shouldSeeTheSame(alma, bo) }
        }

    @Test
    fun `AC-10 AC-16 there is a preview only for a user with a settled connection and only of their own`() =
        withServer {
            client.get(PREVIEW).status shouldBe HttpStatusCode.Unauthorized
            val alma = almaWith(plan, planTask("s"))
            read(PREVIEW, alma).shouldRefuse(HttpStatusCode.Conflict, "not_connected")
            val bo = helperFor(alma, ALL)
            withClue("the helper has no helper") {
                read(PREVIEW, bo).shouldRefuse(HttpStatusCode.Conflict, "not_connected")
            }
            val carl = signUp("Carl")
            join(carl, signUp("Dina"), asked = SUPPORT)
            withClue("waiting") { read(PREVIEW, carl).shouldRefuse(HttpStatusCode.Conflict, "not_connected") }

            read(PREVIEW, alma).ok()
            remove(CONNECTION, alma).status shouldBe HttpStatusCode.NoContent

            read(PREVIEW, alma).shouldRefuse(HttpStatusCode.Conflict, "not_connected")
        }

    /** A wait has ended that no look has seen, and Bo has not been shown his new permissions. */
    @Test
    fun `AC-12 looking at the preview changes nothing at all`() =
        withServer {
            val alma = almaWith(plan, medicine(repeat = RepeatRuleDto.Daily), planTask("s"))
            helperFor(alma, SEE_ONLY)
            change(alma, SUPPORT).ok()
            clock.setTo(at(day(1), time(10, 5)))
            val before = everythingStored()

            repeat(2) { read(PREVIEW, alma).ok() }

            val after = everythingStored()
            before.keys.filter { before[it] != after[it] }.shouldBeEmpty()
        }

    /** Every row of every table but the sessions, which a signed-in request may prolong. */
    private fun everythingStored(): Map<String, List<List<String?>>> =
        (MigrationsTest.STOW_TABLES - "sessions" + "scheduled_tasks").associateWith { table ->
            query("SELECT * FROM $table") { row -> (1..row.metaData.columnCount).map { row.getString(it) } }
        }
}
