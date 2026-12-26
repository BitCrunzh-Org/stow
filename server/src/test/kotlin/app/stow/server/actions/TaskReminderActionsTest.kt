package app.stow.server.actions

import app.stow.api.Action
import app.stow.api.OccurrenceOverridesDto
import app.stow.api.RejectReason.NOT_APPLICABLE
import app.stow.api.RepeatRuleDto
import app.stow.api.ResultResponse
import app.stow.api.StowJson
import app.stow.domain.RemindBefore
import app.stow.server.testing.ActionTestSupport.actionJson
import app.stow.server.testing.ActionTestSupport.add
import app.stow.server.testing.ActionTestSupport.applied
import app.stow.server.testing.ActionTestSupport.batchJson
import app.stow.server.testing.ActionTestSupport.edit
import app.stow.server.testing.ActionTestSupport.postActions
import app.stow.server.testing.ActionTestSupport.postActionsBody
import app.stow.server.testing.ActionTestSupport.rejected
import app.stow.server.testing.ActionTestSupport.results
import app.stow.server.testing.ActionTestSupport.tasks
import app.stow.server.testing.PlanServerTest
import app.stow.server.testing.PlanTestSupport.D
import app.stow.server.testing.PlanTestSupport.at
import app.stow.server.testing.PlanTestSupport.movesOf
import app.stow.server.testing.PlanTestSupport.occurrence
import app.stow.server.testing.PlanTestSupport.occurrencesOf
import app.stow.server.testing.PlanTestSupport.planTask
import app.stow.server.testing.PlanTestSupport.tick
import app.stow.server.testing.PlanTestSupport.time
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.comparables.shouldBeGreaterThan
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test

/**
 * Slice 004 T-1 (spec 004 AC-1, AC-2; plan 004 "Server"): the reminder
 * fields of a task through `POST /api/actions`.
 *
 * Contract assumed here (for the implementer), beyond [PlanServerTest]:
 * - `TaskDto.remindBefore` ("Remind", default `AT_TIME`) and
 *   `TaskDto.ownReminder` (`LocalTime?`, default null) are stored by
 *   `AddTask` and `EditTask` (migration V6) and `TaskStore.get` gives them
 *   back exactly as sent. Task JSON without them (an older app) is stored as
 *   at the time with no own reminder.
 * - An own reminder is only for a task open for the day: an `AddTask` or
 *   `EditTask` whose task is fixed-time and has an own reminder is invalid
 *   (`ActionBatch`): the whole request gets `400 {"result":"invalid_actions"}`
 *   and nothing in it is applied, as for other values `AddTask` refuses.
 * - `Action.EditOccurrence(..., ownReminder = <time>)` stores the own
 *   reminder changed for that one time as `OccurrenceDto.overrides.ownReminder`
 *   (AC-2 "Only this time can change the own reminder time"). For an
 *   occurrence of a fixed-time task it does not apply:
 *   `Rejected(NOT_APPLICABLE)` and nothing is stored.
 * - Moves by the planner never change the task's reminder fields, and a moved
 *   occurrence keeps the own reminder changed for it (same clock time on the
 *   new day). An own reminder does not give an open task a time in the plan.
 *
 * Scenarios: "D" is Tuesday 15 December 2026, 09:00 in Copenhagen unless a
 * test says otherwise; 20 points and 10 tasks a day; grace period 30 minutes;
 * waking hours 08:00 to 22:00.
 */
class TaskReminderActionsTest : PlanServerTest() {
    private val quarterToEight = time(7, 45)

    /** "bank": movable, fixed time at 10:00 on D, reminded 30 minutes before. */
    private val bank = planTask("bank", time = time(10)).copy(remindBefore = RemindBefore.MIN_30)

    /** "laundry": movable, open for the day on D, own reminder at 07:45. */
    private val laundry = planTask("laundry").copy(ownReminder = quarterToEight)

    /** "w": weekly on Tuesdays, open for the day, no own reminder. */
    private val weekly = planTask("w", repeat = RepeatRuleDto.Weekdays(listOf(DayOfWeek.TUESDAY)))

    private fun editOwnReminder(
        id: String,
        taskId: String,
        repeatDate: LocalDate = D,
        ownReminder: LocalTime? = quarterToEight,
        title: String? = null,
    ): Action =
        Action.EditOccurrence(
            id,
            taskId = taskId,
            repeatDate = repeatDate,
            title = title,
            ownReminder = ownReminder,
        )

    private suspend fun HttpResponse.shouldBeInvalidActions() {
        status shouldBe HttpStatusCode.BadRequest
        StowJson.decodeFromString(ResultResponse.serializer(), bodyAsText()).result shouldBe "invalid_actions"
    }

    // ---- AddTask and EditTask store the fields ----

    @Test
    fun `AC-1 AddTask stores each Remind choice of a fixed-time task`() =
        withServer {
            val alice = signedIn(plan)
            val choices =
                RemindBefore.entries.mapIndexed {
                    index,
                    choice,
                    ->
                    planTask("f$index", time = time(10)).copy(remindBefore = choice)
                }

            postActions(alice.token, *choices.mapIndexed { index, task -> add("a$index", task) }.toTypedArray())
                .results() shouldContainExactly choices.indices.map { applied("a$it") }

            choices.forEach { sent -> withClue(sent.remindBefore) { tasks.get(alice.id, sent.id) shouldBe sent } }
        }

    @Test
    fun `AC-1 AddTask stores the own reminder of a task open for the day`() =
        withServer {
            val alice = signedIn(plan)

            postActions(alice.token, add("a1", laundry)).results() shouldContainExactly listOf(applied("a1"))

            tasks.get(alice.id, "laundry") shouldBe laundry
            tasks.get(alice.id, "laundry")?.ownReminder shouldBe quarterToEight
        }

    @Test
    fun `AC-1 a task added by an older app without reminder fields reminds at the time with no own reminder`() =
        withServer {
            val alice = signedIn(plan)
            val sent = planTask("old", time = time(10))
            val json = actionJson(add("a1", sent))
            val task = JsonObject(json.getValue("task").let { it as JsonObject } - "remindBefore" - "ownReminder")
            val old = JsonObject(json + ("task" to task))

            postActionsBody(alice.token, batchJson(listOf(old))).results() shouldContainExactly listOf(applied("a1"))

            val stored = tasks.get(alice.id, "old")
            stored?.remindBefore shouldBe RemindBefore.AT_TIME
            stored?.ownReminder.shouldBeNull()
            stored shouldBe sent
        }

    @Test
    fun `AC-1 EditTask changes the Remind choice of a fixed-time task`() =
        withServer {
            val alice = signedIn(plan, bank)
            val edited = bank.copy(remindBefore = RemindBefore.MIN_5)

            postActions(alice.token, edit("e1", edited)).results() shouldContainExactly listOf(applied("e1"))

            tasks.get(alice.id, "bank") shouldBe edited
        }

    @Test
    fun `AC-1 EditTask changes and removes the own reminder of a task open for the day`() =
        withServer {
            val alice = signedIn(plan, laundry)
            val later = laundry.copy(ownReminder = time(18, 30))

            postActions(alice.token, edit("e1", later)).results() shouldContainExactly listOf(applied("e1"))
            tasks.get(alice.id, "laundry") shouldBe later

            val none = laundry.copy(ownReminder = null)
            postActions(alice.token, edit("e2", none)).results() shouldContainExactly listOf(applied("e2"))
            tasks.get(alice.id, "laundry") shouldBe none
        }

    @Test
    fun `AC-1 EditTask can turn an open task with an own reminder into a fixed-time task that drops it`() =
        withServer {
            val alice = signedIn(plan, laundry)
            val fixed = planTask("laundry", time = time(17)).copy(remindBefore = RemindBefore.MIN_15)

            postActions(alice.token, edit("e1", fixed)).results() shouldContainExactly listOf(applied("e1"))

            tasks.get(alice.id, "laundry") shouldBe fixed
        }

    // ---- an own reminder only on a task open for the day ----

    @Test
    fun `AC-1 AddTask of a fixed-time task with an own reminder gets 400 and nothing in the request is applied`() =
        withServer {
            val alice = signedIn(plan)
            val valid = actionJson(add("a1", laundry))
            val bad = actionJson(add("a2", bank.copy(ownReminder = quarterToEight)))

            postActionsBody(alice.token, batchJson(listOf(valid, bad))).shouldBeInvalidActions()

            tasks.get(alice.id, "laundry").shouldBeNull()
            tasks.get(alice.id, "bank").shouldBeNull()
            postActions(alice.token, add("a1", laundry)).results() shouldContainExactly listOf(applied("a1"))
        }

    @Test
    fun `AC-1 EditTask that makes a task fixed-time but keeps its own reminder gets 400 and the task stays`() =
        withServer {
            val alice = signedIn(plan, laundry)
            val bad = laundry.copy(timeMode = bank.timeMode, time = time(17), preferredTime = bank.preferredTime)

            postActionsBody(alice.token, batchJson(listOf(actionJson(edit("e1", bad))))).shouldBeInvalidActions()

            tasks.get(alice.id, "laundry") shouldBe laundry
        }

    // ---- only this time ----

    @Test
    fun `AC-2 EditOccurrence stores an own reminder changed for that one time`() =
        withServer {
            val alice = signedIn(plan, weekly)

            postActions(alice.token, editOwnReminder("c1", "w")).results() shouldContainExactly listOf(applied("c1"))

            occurrence(alice.id, "w", D).overrides shouldBe OccurrenceOverridesDto(ownReminder = quarterToEight)
            tasks.get(alice.id, "w") shouldBe weekly
            occurrencesOf(alice.id, "w").filter { it.repeatDate != D }.forEach { other ->
                withClue(other.repeatDate) { other.overrides.shouldBeNull() }
            }
        }

    @Test
    fun `AC-2 EditOccurrence keeps an own reminder next to other values changed for that time`() =
        withServer {
            val alice = signedIn(plan, weekly)

            postActions(alice.token, editOwnReminder("c1", "w", title = "Kun i dag"))

            occurrence(alice.id, "w", D).overrides shouldBe
                OccurrenceOverridesDto(title = "Kun i dag", ownReminder = quarterToEight)
        }

    @Test
    fun `AC-2 an EditOccurrence without an own reminder makes the time use the series reminder again`() =
        withServer {
            val alice = signedIn(plan, weekly)
            postActions(alice.token, editOwnReminder("c1", "w"))

            postActions(alice.token, editOwnReminder("c2", "w", ownReminder = null))
                .results() shouldContainExactly listOf(applied("c2"))

            occurrence(alice.id, "w", D).overrides.shouldBeNull()
        }

    @Test
    fun `AC-2 EditOccurrence with an own reminder for a fixed-time task is not applicable and stores nothing`() =
        withServer {
            val alice = signedIn(plan, bank)

            postActions(alice.token, editOwnReminder("c1", "bank")).results() shouldContainExactly
                listOf(rejected("c1", NOT_APPLICABLE))

            occurrence(alice.id, "bank", D).overrides.shouldBeNull()
        }

    // ---- kept when the planner moves the task ----

    @Test
    fun `AC-1 a fixed-time task moved by the planner keeps its Remind choice`() =
        withServer {
            // 11:30: Call the bank at 10:00 was not done and the grace period has passed.
            val alice = signedIn(plan, bank)
            clock.setTo(at(D, time(11, 30)))

            tick(alice.token, plan)

            withClue("precondition: the planner moved it") { movesOf(alice.id, "bank") shouldHaveSize 1 }
            val moved = occurrence(alice.id, "bank", D)
            (moved.date to moved.time) shouldNotBe (D to time(10))
            tasks.get(alice.id, "bank") shouldBe bank
        }

    @Test
    fun `AC-1 an open task moved by the planner keeps its own reminder and stays open for the day`() =
        withServer {
            // 22:30: D has ended with Laundry not done, so it is re-planned to a later day.
            val alice = signedIn(plan, laundry)
            clock.setTo(at(D, time(22, 30)))

            tick(alice.token, plan)

            val moved = occurrence(alice.id, "laundry", D)
            moved.date shouldBeGreaterThan D
            moved.time.shouldBeNull()
            tasks.get(alice.id, "laundry") shouldBe laundry
        }

    @Test
    fun `AC-1 a time moved by the planner keeps the clock time of the own reminder changed for it`() =
        withServer {
            val alice = signedIn(plan, weekly)
            postActions(alice.token, editOwnReminder("c1", "w"))
            clock.setTo(at(D, time(22, 30)))

            tick(alice.token, plan)

            val moved = occurrence(alice.id, "w", D)
            withClue("precondition: the planner moved it") { moved.date shouldNotBe D }
            moved.overrides shouldBe OccurrenceOverridesDto(ownReminder = quarterToEight)
        }

    @Test
    fun `AC-1 a time postponed to another day keeps the clock time of the own reminder changed for it`() =
        withServer {
            val alice = signedIn(plan, weekly)
            postActions(alice.token, editOwnReminder("c1", "w"))

            postActions(alice.token, Action.PostponeToAnotherDay("c2", "w", D)).results() shouldContainExactly
                listOf(applied("c2"))

            val moved = occurrence(alice.id, "w", D)
            moved.date shouldBeGreaterThan D
            moved.overrides shouldBe OccurrenceOverridesDto(ownReminder = quarterToEight)
        }
}
