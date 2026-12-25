package app.stow.server.actions

import app.stow.api.Action
import app.stow.api.ActionResult
import app.stow.api.PlanSettingsDto
import app.stow.api.TimeRangeDto
import app.stow.domain.MissedTasks
import app.stow.domain.OccurrenceStatus.PLANNED
import app.stow.server.testing.ActionTestSupport.accountIdOf
import app.stow.server.testing.ActionTestSupport.actionJson
import app.stow.server.testing.ActionTestSupport.applied
import app.stow.server.testing.ActionTestSupport.batchJson
import app.stow.server.testing.ActionTestSupport.postActions
import app.stow.server.testing.ActionTestSupport.postActionsBody
import app.stow.server.testing.ActionTestSupport.rejected
import app.stow.server.testing.ActionTestSupport.results
import app.stow.server.testing.ActionTestSupport.tasks
import app.stow.server.testing.ChangeFeedTestSupport.snapshot
import app.stow.server.testing.PlanServerTest
import app.stow.server.testing.PlanTestSupport.D
import app.stow.server.testing.PlanTestSupport.busyAllDayEnergy
import app.stow.server.testing.PlanTestSupport.day
import app.stow.server.testing.PlanTestSupport.occurrence
import app.stow.server.testing.PlanTestSupport.plans
import app.stow.server.testing.PlanTestSupport.settings
import app.stow.server.testing.PlanTestSupport.time
import app.stow.server.testing.SessionTestSupport.signIn
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import kotlinx.datetime.DayOfWeek
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test

/**
 * T-7 (AC-15, AC-16, AC-17): UpdatePlanSettings stores plan settings, day
 * limits, waking hours, busy time and the time zone.
 * Scenarios and the contract are described on [PlanServerTest].
 *
 * T-7a (AC-17, PR #56 review): the time zone is an IANA region name (a
 * tz database id such as `Europe/Copenhagen`, `UTC` or `Etc/GMT-2`). A
 * fixed offset or offset-style id that is not in the tz database (`+02:00`,
 * `Z`, `GMT+1`, `UTC+01:00`, `UT+01:00`) or an unknown name makes the whole
 * request `400 {"result":"invalid_actions"}`, like any other refused value:
 * nothing in the request is applied, the stored settings stay and the action
 * id is not used up.
 */
class PlanSettingsActionTest : PlanServerTest() {
    // ---- UpdatePlanSettings ----

    @Test
    fun `AC-15 UpdatePlanSettings stores the settings, day limits, waking hours and busy time`() =
        withServer {
            val token = signIn("alice@example.test", clock)
            val full =
                settings(timeZone = "Europe/Oslo", energyPerDay = 7, tasksPerDay = 4, lookAheadDays = 10)
                    .copy(
                        gracePeriodMinutes = 45,
                        missedTasks = MissedTasks.END_OF_DAY,
                        wakingHours =
                            settings().wakingHours +
                                (DayOfWeek.SATURDAY to TimeRangeDto(time(9), time(23))),
                        autoMove = false,
                        cancelNearNextRepeatDays = null,
                        askAfterMoves = 5,
                        busy = busyAllDayEnergy(3, day(1), day(4)),
                    )

            postActions(token, Action.UpdatePlanSettings("c1", full)).results() shouldContainExactly
                listOf(applied("c1"))

            plans.settings(accountIdOf("alice@example.test")) shouldBe full
        }

    @Test
    fun `AC-15 AC-41a each choice for missed tasks is stored and sent to the phone also with no wait`() =
        withServer {
            val alice = signedIn(plan)

            MissedTasks.entries.forEach { choice ->
                val chosen = plan.copy(missedTasks = choice, gracePeriodMinutes = 0)
                withClue(choice) {
                    val sent = postActions(alice.token, Action.UpdatePlanSettings("c-$choice", chosen))
                    sent.results() shouldContainExactly listOf(applied("c-$choice"))
                    plans.settings(alice.id) shouldBe chosen
                    snapshot(alice.token).feed.settings shouldBe chosen
                }
            }
        }

    /** UpdatePlanSettings with [id] and [settings] as JSON, whose missed tasks are [choice], or left out. */
    private fun rawSettings(
        id: String,
        settings: PlanSettingsDto,
        choice: String?,
    ): String {
        val action = actionJson(Action.UpdatePlanSettings(id, settings))
        val without = action.getValue("settings").jsonObject - "missedTasks"
        val sent = if (choice == null) without else without + ("missedTasks" to JsonPrimitive(choice))
        return batchJson(listOf(JsonObject(action + ("settings" to JsonObject(sent)))))
    }

    @Test
    fun `AC-15 AC-41a settings from an older phone without the choice are stored with the default`() =
        withServer {
            val token = signIn("alice@example.test", clock)

            postActionsBody(token, rawSettings("c1", plan, choice = null)).results() shouldContainExactly
                listOf(applied("c1"))

            plans.settings(accountIdOf("alice@example.test")) shouldBe
                plan.copy(missedTasks = MissedTasks.END_OF_DAY_EXCEPT_DUE_TODAY)
        }

    @Test
    fun `AC-16 AC-41a a choice for missed tasks the server does not know is refused and the settings stay`() =
        withServer {
            val alice = signedIn(plan)

            listOf("NEVER", "", "same_day").forEachIndexed { i, choice ->
                withClue("'$choice'") {
                    postActionsBody(alice.token, rawSettings("c$i", plan, choice)).status shouldBe
                        HttpStatusCode.BadRequest
                }
            }

            plans.settings(alice.id) shouldBe plan
        }

    @Test
    fun `AC-15 a later UpdatePlanSettings replaces the earlier one, including the time zone`() =
        withServer {
            val alice = signedIn(plan)
            val moved = settings(timeZone = "America/New_York", tasksPerDay = 3)

            postActions(alice.token, Action.UpdatePlanSettings("c1", moved)).results() shouldContainExactly
                listOf(applied("c1"))

            plans.settings(alice.id) shouldBe moved
        }

    @Test
    fun `AC-15 raising the day limits places a waiting task`() =
        withServer {
            val alice = withBWaiting()
            val roomier = waitingPlan.copy(dayLimits = waitingPlan.dayLimits.mapValues { it.value.copy(tasks = 2) })

            postActions(alice.token, Action.UpdatePlanSettings("c1", roomier)).results() shouldContainExactly
                listOf(applied("c1"))

            val b = occurrence(alice.id, "b", D)
            b.status shouldBe PLANNED
            b.date shouldBe day(1)
        }

    @Test
    fun `AC-16 settings with an unknown time zone are refused, never a 500, and the stored settings stay`() =
        withServer {
            val alice = signedIn(plan)
            val bad = plan.copy(timeZone = "Mars/Olympus_Mons")

            val response = postActions(alice.token, Action.UpdatePlanSettings("c1", bad))

            withClue("400 for the request, or 200 with the action rejected") {
                if (response.status == HttpStatusCode.OK) {
                    response.results().single().shouldBeInstanceOf<ActionResult.Rejected>()
                } else {
                    response.status shouldBe HttpStatusCode.BadRequest
                }
            }
            plans.settings(alice.id) shouldBe plan
        }

    @Test
    fun `AC-16 settings with huge day or minute counts are refused with 400 and the stored settings stay`() =
        withServer {
            val alice = signedIn(plan)
            val huge =
                listOf(
                    plan.copy(lateMarkingDays = 2_000_000_000),
                    plan.copy(gracePeriodMinutes = 2_000_000_000),
                    plan.copy(askAfterMoves = 2_000_000_000),
                    plan.copy(cancelNearNextRepeatDays = 2_000_000_000),
                    plan.copy(lateMarkingDays = 367),
                    plan.copy(gracePeriodMinutes = 1441),
                )

            huge.forEachIndexed { i, bad ->
                withClue("case $i") {
                    postActions(alice.token, Action.UpdatePlanSettings("c$i", bad)).status shouldBe
                        HttpStatusCode.BadRequest
                }
            }
            plans.settings(alice.id) shouldBe plan
        }

    // ---- T-7a: IANA time zones only ----

    @Test
    fun `AC-17 a time zone that is not an IANA region name gets 400 invalid_actions and the settings stay`() =
        withServer {
            val alice = signedIn(plan)
            val notIana =
                listOf("+02:00", "-05:00", "Z", "GMT+1", "UTC+01:00", "UT+01:00", "GMT+01:00", "Mars/Olympus_Mons", "")

            notIana.forEachIndexed { i, zone ->
                withClue("time zone '$zone'") {
                    val action = Action.UpdatePlanSettings("z$i", plan.copy(timeZone = zone))
                    val response = postActions(alice.token, action)
                    response.status shouldBe HttpStatusCode.BadRequest
                    Json.parseToJsonElement(response.bodyAsText()) shouldBe invalidActions
                }
            }
            plans.settings(alice.id) shouldBe plan
        }

    @Test
    fun `AC-17 a refused time zone uses up no action id and applies nothing else in the request`() =
        withServer {
            val alice = signedIn(plan)
            val moved = settings(timeZone = "Europe/Oslo", tasksPerDay = 3)

            val refused =
                postActions(
                    alice.token,
                    Action.UpdatePlanSettings("c1", moved),
                    Action.UpdatePlanSettings("c2", plan.copy(timeZone = "+01:00")),
                )
            refused.status shouldBe HttpStatusCode.BadRequest
            plans.settings(alice.id) shouldBe plan

            postActions(alice.token, Action.UpdatePlanSettings("c2", moved)).results() shouldContainExactly
                listOf(applied("c2"))
            plans.settings(alice.id) shouldBe moved
        }

    @Test
    fun `AC-17 IANA time zone names are accepted and stored exactly as sent`() =
        withServer {
            val alice = signedIn(plan)
            val iana =
                listOf("UTC", "Etc/GMT-2", "Etc/UTC", "America/Argentina/Buenos_Aires", "Asia/Kolkata", "Europe/Oslo")

            iana.forEachIndexed { i, zone ->
                withClue("time zone '$zone'") {
                    val sent = plan.copy(timeZone = zone)
                    postActions(alice.token, Action.UpdatePlanSettings("z$i", sent)).results() shouldContainExactly
                        listOf(applied("z$i"))
                    plans.settings(alice.id) shouldBe sent
                }
            }
        }

    private val invalidActions = buildJsonObject { put("result", "invalid_actions") }
}
