package app.stow.server.actions

import app.stow.api.Action
import app.stow.api.ActionResult
import app.stow.api.TimeRangeDto
import app.stow.domain.OccurrenceStatus.PLANNED
import app.stow.server.testing.ActionTestSupport.accountIdOf
import app.stow.server.testing.ActionTestSupport.applied
import app.stow.server.testing.ActionTestSupport.postActions
import app.stow.server.testing.ActionTestSupport.rejected
import app.stow.server.testing.ActionTestSupport.results
import app.stow.server.testing.ActionTestSupport.tasks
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
import io.ktor.http.HttpStatusCode
import kotlinx.datetime.DayOfWeek
import kotlin.test.Test

/**
 * T-7 (AC-15, AC-16, AC-17): UpdatePlanSettings stores plan settings, day
 * limits, waking hours, busy time and the time zone.
 * Scenarios and the contract are described on [PlanServerTest].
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
}
