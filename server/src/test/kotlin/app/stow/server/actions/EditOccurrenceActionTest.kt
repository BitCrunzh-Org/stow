package app.stow.server.actions

import app.stow.api.Action
import app.stow.api.OccurrenceOverridesDto
import app.stow.api.RejectReason.TASK_NOT_FOUND
import app.stow.api.RepeatRuleDto
import app.stow.api.ResultResponse
import app.stow.api.StowJson
import app.stow.domain.OccurrenceStatus.PLANNED
import app.stow.planner.Planner
import app.stow.server.testing.ActionTestSupport.actionJson
import app.stow.server.testing.ActionTestSupport.applied
import app.stow.server.testing.ActionTestSupport.batchJson
import app.stow.server.testing.ActionTestSupport.edit
import app.stow.server.testing.ActionTestSupport.postActions
import app.stow.server.testing.ActionTestSupport.postActionsBody
import app.stow.server.testing.ActionTestSupport.rejected
import app.stow.server.testing.ActionTestSupport.results
import app.stow.server.testing.ActionTestSupport.tasks
import app.stow.server.testing.ActionTestSupport.with
import app.stow.server.testing.PlanServerTest
import app.stow.server.testing.PlanTestSupport.D
import app.stow.server.testing.PlanTestSupport.at
import app.stow.server.testing.PlanTestSupport.day
import app.stow.server.testing.PlanTestSupport.movesOf
import app.stow.server.testing.PlanTestSupport.occurrence
import app.stow.server.testing.PlanTestSupport.occurrencesOf
import app.stow.server.testing.PlanTestSupport.planTask
import app.stow.server.testing.PlanTestSupport.plannerInput
import app.stow.server.testing.PlanTestSupport.plans
import app.stow.server.testing.PlanTestSupport.settings
import app.stow.server.testing.PlanTestSupport.tick
import app.stow.server.testing.PlanTestSupport.time
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test

/**
 * T-35 (spec 003 AC-48; Tasks "Task status and repetition" rule 5; OQ-4 (b)
 * #73): `EditOccurrence(taskId, repeatDate, title?, energy?,
 * durationMinutes?, note?)` through `POST /api/actions`.
 *
 * Contract assumed here (for the implementer), beyond [PlanServerTest]:
 * - `Action.EditOccurrence(clientActionId, taskId, repeatDate, title = null,
 *   energy = null, durationMinutes = null, note = null)`, wire name
 *   `edit_occurrence`.
 * - It stores the values for that one occurrence in the new V4 columns and
 *   `PlanStore.occurrences` reads them back as `OccurrenceDto.overrides`
 *   (`OccurrenceOverridesDto(title, energy, durationMinutes, note)`). A null
 *   field means "same as the series". Each `EditOccurrence` states the whole
 *   set of changes for that time, so it replaces the earlier ones, and one
 *   with every field null leaves the occurrence with `overrides == null`.
 * - The task (the series) and every other occurrence stay exactly as they
 *   were. The occurrence keeps its id, task, repeat date, day, time and
 *   status, so it still counts in its series.
 * - A later `EditTask` of the series leaves the overrides of that occurrence
 *   as they are.
 * - Re-planning uses the override's energy and duration for that occurrence
 *   (the shared planner does, through `OccurrenceDto.toDomain()`).
 * - Editing one time is not a move: also for an Anchored task it is applied
 *   and moves nothing (CLAUDE.md "Anchored tasks never move").
 * - An occurrence the account does not have gets `Rejected(TASK_NOT_FOUND)`.
 * - Limits as `AddTask` (`ActionBatch`, slice 002 `ActionsRouteTest`): an
 *   energy outside 1 to 3, a blank title, or a title or note over 65,535
 *   UTF-8 bytes makes the whole request `400 {"result":"invalid_actions"}`;
 *   nothing in it is applied and no action id is used up.
 * - Sent again with the same id, it is applied once.
 *
 * Scenarios: "D" is Tuesday 15 December 2026, 09:00 in Copenhagen unless a
 * test says otherwise; 20 points and 10 tasks a day. "w" is a weekly task on
 * Tuesdays (D, D+7, D+14 in the look-ahead), 1 point, 30 minutes.
 */
class EditOccurrenceActionTest : PlanServerTest() {
    private companion object {
        const val MAX_TEXT_BYTES = 65_535
    }

    private val weekly =
        planTask("w", repeat = RepeatRuleDto.Weekdays(listOf(DayOfWeek.TUESDAY)), title = "Vande blomster")

    private val allChanged =
        OccurrenceOverridesDto(
            title = "Vande blomster og krydderurter",
            energy = 3,
            durationMinutes = 60,
            note = "Brug den blå kande",
        )

    private fun editOccurrence(
        id: String,
        taskId: String = "w",
        repeatDate: LocalDate = D,
        changes: OccurrenceOverridesDto = allChanged,
    ): Action =
        Action.EditOccurrence(
            id,
            taskId = taskId,
            repeatDate = repeatDate,
            title = changes.title,
            energy = changes.energy,
            durationMinutes = changes.durationMinutes,
            note = changes.note,
        )

    // ---- stored for that one time ----

    @Test
    fun `AC-48 EditOccurrence stores the changed values for that one time`() =
        withServer {
            val alice = signedIn(plan, weekly)

            postActions(alice.token, editOccurrence("c1")).results() shouldContainExactly listOf(applied("c1"))

            occurrence(alice.id, "w", D).overrides shouldBe allChanged
        }

    @Test
    fun `AC-48 EditOccurrence leaves the series and its other times as they were`() =
        withServer {
            val alice = signedIn(plan, weekly)
            val laterTimes = occurrencesOf(alice.id, "w").filter { it.repeatDate != D }
            withClue("precondition: later times in the look-ahead") { laterTimes.size shouldNotBe 0 }

            postActions(alice.token, editOccurrence("c1"))

            tasks.get(alice.id, "w") shouldBe weekly
            occurrencesOf(alice.id, "w").filter { it.repeatDate != D } shouldBe laterTimes
            laterTimes.forEach { withClue(it.repeatDate) { it.overrides.shouldBeNull() } }
        }

    @Test
    fun `AC-48 the edited time stays the same occurrence of its series on its day`() =
        withServer {
            val alice = signedIn(plan, weekly)
            val before = occurrence(alice.id, "w", D)

            postActions(alice.token, editOccurrence("c1"))

            occurrence(alice.id, "w", D) shouldBe before.copy(overrides = allChanged)
        }

    @Test
    fun `AC-48 an edit that changes only the energy keeps the other fields as the series`() =
        withServer {
            val alice = signedIn(plan, weekly)

            postActions(alice.token, editOccurrence("c1", changes = OccurrenceOverridesDto(energy = 2)))

            occurrence(alice.id, "w", D).overrides shouldBe
                OccurrenceOverridesDto(title = null, energy = 2, durationMinutes = null, note = null)
        }

    @Test
    fun `AC-48 a later EditOccurrence of the same time replaces the values changed before`() =
        withServer {
            val alice = signedIn(plan, weekly)
            postActions(alice.token, editOccurrence("c1"))

            postActions(alice.token, editOccurrence("c2", changes = OccurrenceOverridesDto(title = "Kun i dag")))
                .results() shouldContainExactly listOf(applied("c2"))

            occurrence(alice.id, "w", D).overrides shouldBe OccurrenceOverridesDto(title = "Kun i dag")
        }

    @Test
    fun `AC-48 an EditOccurrence with every field empty makes the time the same as the series again`() =
        withServer {
            val alice = signedIn(plan, weekly)
            val before = occurrence(alice.id, "w", D)
            postActions(alice.token, editOccurrence("c1"))

            postActions(alice.token, editOccurrence("c2", changes = OccurrenceOverridesDto()))
                .results() shouldContainExactly listOf(applied("c2"))

            occurrence(alice.id, "w", D) shouldBe before
        }

    @Test
    fun `AC-48 EditOccurrence keeps text in any language exactly as sent`() =
        withServer {
            val alice = signedIn(plan, weekly)
            val text = OccurrenceOverridesDto(title = "Ærø – øl & æbler ✓", note = "Linje 1\nLinje 2 😊")

            postActions(alice.token, editOccurrence("c1", changes = text))

            occurrence(alice.id, "w", D).overrides shouldBe text
        }

    @Test
    fun `AC-48 EditOccurrence sent again with the same id is applied once`() =
        withServer {
            val alice = signedIn(plan, weekly)
            postActions(alice.token, editOccurrence("c1"))

            postActions(alice.token, editOccurrence("c1", changes = OccurrenceOverridesDto(title = "Noget andet")))
                .results() shouldContainExactly listOf(applied("c1"))

            occurrence(alice.id, "w", D).overrides shouldBe allChanged
        }

    // ---- a later EditTask of the series ----

    @Test
    fun `AC-48 a later EditTask of the series keeps the changed fields of this time`() =
        withServer {
            val alice = signedIn(plan, weekly)
            postActions(alice.token, editOccurrence("c1"))
            val edited = weekly.copy(title = "Vande alle planter", energy = 2, durationMinutes = 45, note = "Søndag")

            postActions(alice.token, edit("c2", edited)).results() shouldContainExactly listOf(applied("c2"))

            tasks.get(alice.id, "w") shouldBe edited
            occurrence(alice.id, "w", D).overrides shouldBe allChanged
            occurrencesOf(alice.id, "w").filter { it.repeatDate != D }.forEach { other ->
                withClue(other.repeatDate) { other.overrides.shouldBeNull() }
            }
        }

    @Test
    fun `AC-48 a later EditTask of the series adds no changes to the fields this time left as the series`() =
        withServer {
            val alice = signedIn(plan, weekly)
            val onlyTitle = OccurrenceOverridesDto(title = "Kun i dag")
            postActions(alice.token, editOccurrence("c1", changes = onlyTitle))

            postActions(alice.token, edit("c2", weekly.copy(title = "Ny titel", energy = 3, note = "Ny note")))

            occurrence(alice.id, "w", D).overrides shouldBe onlyTitle
        }

    // ---- planning uses the changed energy and duration ----

    @Test
    fun `AC-48 a postpone counts the changed energy of another time on that day`() =
        withServer {
            // 4 points a day. Wednesday (D+1) holds the weekly physio, 1 point in the series but 3 this time.
            // Laundry (2 points) postponed from today would fit next to 1 point, but not next to 3.
            val fourPoints = settings(energyPerDay = 4)
            val wednesdays = RepeatRuleDto.Weekdays(listOf(DayOfWeek.WEDNESDAY))
            val physio = planTask("p", date = day(1), anchored = true, repeat = wednesdays)
            val alice = signedIn(fourPoints, physio, planTask("laundry", energy = 2))
            postActions(alice.token, editOccurrence("c1", "p", day(1), OccurrenceOverridesDto(energy = 3)))

            postActions(alice.token, Action.PostponeToAnotherDay("c2", "laundry", D)).results() shouldContainExactly
                listOf(applied("c2"))

            occurrence(alice.id, "laundry", D).date shouldBe day(2)
        }

    @Test
    fun `AC-48 a postpone keeps other tasks clear of the whole changed duration of a fixed time`() =
        withServer {
            // Wednesday (D+1): the weekly physio at 12:00 lasts 30 minutes in the series but 3 hours this time
            // (12:00 to 15:00). The 16:00 call postponed from today prefers the afternoon (12:00 to 17:00);
            // on Wednesday it may not start before 15:00.
            val physio =
                planTask(
                    "p",
                    date = day(1),
                    time = time(12),
                    anchored = true,
                    repeat = RepeatRuleDto.Weekdays(listOf(DayOfWeek.WEDNESDAY)),
                )
            val alice = signedIn(plan, physio, planTask("call", time = time(16)))
            postActions(alice.token, editOccurrence("c1", "p", day(1), OccurrenceOverridesDto(durationMinutes = 180)))

            postActions(alice.token, Action.PostponeToAnotherDay("c2", "call", D)).results() shouldContainExactly
                listOf(applied("c2"))

            val call = occurrence(alice.id, "call", D)
            val start = call.time
            withClue("the call stays clear of 12:00 to 15:00 on Wednesday: $call") {
                (call.date != day(1) || (start != null && start >= LocalTime(15, 0))) shouldBe true
            }
        }

    @Test
    fun `AC-48 a postpone of a time with changed values places it where the shared planner places it`() =
        withServer {
            clock.setTo(at(D, time(14)))
            val weeklyCall = planTask("p", time = time(16), repeat = RepeatRuleDto.Weekdays(listOf(DayOfWeek.TUESDAY)))
            val alice =
                signedIn(
                    plan,
                    weeklyCall,
                    planTask("x", date = day(1), time = time(13), anchored = true),
                    planTask("y", date = day(1), energy = 3, anchored = true),
                )
            val changes = OccurrenceOverridesDto(energy = 3, durationMinutes = 120)
            postActions(alice.token, editOccurrence("c1", "p", D, changes))
            val input = plannerInput(alice.id, at(D, time(14)))
            val p = input.occurrences.single { it.taskId.value == "p" && it.date == D }
            withClue("the planner input carries the changes") { p.overrides shouldNotBe null }
            val otherTimes = input.occurrences.filter { it.taskId.value == "p" && it != p }
            val planned =
                Planner
                    .postponeToAnotherDay(input, p, input.now)
                    .occurrences
                    .single { it.taskId.value == "p" && it !in otherTimes }

            postActions(alice.token, Action.PostponeToAnotherDay("c2", "p", D)).results() shouldContainExactly
                listOf(applied("c2"))

            val stored = occurrence(alice.id, "p", D)
            Triple(stored.date, stored.time, stored.status) shouldBe Triple(planned.date, planned.time, planned.status)
            stored.overrides shouldBe changes
        }

    @Test
    fun `AC-48 a time moved by hand keeps its changed values`() =
        withServer {
            val alice = signedIn(plan, weekly)
            postActions(alice.token, editOccurrence("c1"))

            postActions(alice.token, Action.MoveByHand("c2", "w", D, toDate = day(2), toTime = null))
                .results() shouldContainExactly listOf(applied("c2"))

            val moved = occurrence(alice.id, "w", D)
            moved.date shouldBe day(2)
            moved.overrides shouldBe allChanged
        }

    // ---- Anchored tasks never move ----

    @Test
    fun `AC-48 EditOccurrence of an Anchored time is applied and moves nothing`() =
        withServer {
            val anchored =
                planTask(
                    "a",
                    time = time(20),
                    anchored = true,
                    repeat = RepeatRuleDto.Weekdays(listOf(DayOfWeek.TUESDAY)),
                )
            val alice = signedIn(plan, anchored)
            val before = occurrence(alice.id, "a", D)

            postActions(alice.token, editOccurrence("c1", "a")).results() shouldContainExactly listOf(applied("c1"))

            occurrence(alice.id, "a", D) shouldBe before.copy(overrides = allChanged)
            movesOf(alice.id, "a").shouldBeEmpty()
        }

    @Test
    fun `AC-48 an Anchored time changed to more energy than its day holds stays on its day when the planner runs`() =
        withServer {
            // 2 points a day; the Anchored weekly task is changed from 1 to 3 points today, so today is over.
            val twoPoints = settings(energyPerDay = 2)
            val anchored = planTask("a", anchored = true, repeat = RepeatRuleDto.Weekdays(listOf(DayOfWeek.TUESDAY)))
            val alice = signedIn(twoPoints, anchored)
            postActions(alice.token, editOccurrence("c1", "a", changes = OccurrenceOverridesDto(energy = 3)))
            clock.setTo(at(D, time(15)))

            tick(alice.token, twoPoints)

            val stored = occurrence(alice.id, "a", D)
            (stored.date to stored.status) shouldBe (D to PLANNED)
            movesOf(alice.id, "a").shouldBeEmpty()
        }

    // ---- rejections ----

    @Test
    fun `AC-48 EditOccurrence of a time the account does not have is rejected TASK_NOT_FOUND`() =
        withServer {
            val alice = signedIn(plan, weekly)
            val bob = signedIn(plan, planTask("b"), email = "bob@example.test")
            val before = plans.occurrences(alice.id)

            val results =
                postActions(
                    alice.token,
                    editOccurrence("c1", taskId = "no-such-task"),
                    editOccurrence("c2", repeatDate = day(1)),
                    editOccurrence("c3", taskId = "b"),
                ).results()

            results shouldContainExactly
                listOf(rejected("c1", TASK_NOT_FOUND), rejected("c2", TASK_NOT_FOUND), rejected("c3", TASK_NOT_FOUND))
            plans.occurrences(alice.id) shouldBe before
            occurrence(bob.id, "b", D).overrides.shouldBeNull()
        }

    // ---- limits as AddTask ----

    @Test
    fun `AC-48 EditOccurrence with values AddTask refuses gets 400 and nothing in the request is applied`() =
        withServer {
            val alice = signedIn(plan, weekly)
            val valid = actionJson(editOccurrence("c1", changes = OccurrenceOverridesDto(title = "Gyldig")))
            val bad = actionJson(editOccurrence("c2", changes = OccurrenceOverridesDto(title = "Kun i dag")))
            val tooLong = "x".repeat(MAX_TEXT_BYTES + 1)
            val cases =
                listOf(
                    "energy 4" to bad.with("energy", JsonPrimitive(4)),
                    "energy 0" to bad.with("energy", JsonPrimitive(0)),
                    "blank title" to bad.with("title", JsonPrimitive("   ")),
                    "title over 65535 bytes" to bad.with("title", JsonPrimitive(tooLong)),
                    "note over 65535 bytes" to bad.with("note", JsonPrimitive(tooLong)),
                    "title of 65535 bytes in two-byte letters plus one" to
                        bad.with("title", JsonPrimitive("æ".repeat(MAX_TEXT_BYTES / 2 + 1))),
                    "blank client action id" to bad.with("clientActionId", JsonPrimitive(" ")),
                )
            cases.forEach { (name, action) ->
                withClue(name) {
                    val response = postActionsBody(alice.token, batchJson(listOf(valid, action)))
                    response.status shouldBe HttpStatusCode.BadRequest
                    StowJson.decodeFromString(ResultResponse.serializer(), response.bodyAsText()).result shouldBe
                        "invalid_actions"
                    occurrence(alice.id, "w", D).overrides.shouldBeNull()
                }
            }

            postActions(alice.token, editOccurrence("c1", changes = OccurrenceOverridesDto(title = "Gyldig")))
                .results() shouldContainExactly listOf(applied("c1"))
        }

    @Test
    fun `AC-48 EditOccurrence with text of exactly 65535 bytes is accepted as for AddTask`() =
        withServer {
            val alice = signedIn(plan, weekly)
            val longest = "x".repeat(MAX_TEXT_BYTES)

            val changes = OccurrenceOverridesDto(title = longest, note = longest)
            postActions(alice.token, editOccurrence("c1", changes = changes))
                .results() shouldContainExactly listOf(applied("c1"))

            occurrence(alice.id, "w", D).overrides shouldBe OccurrenceOverridesDto(title = longest, note = longest)
        }
}
