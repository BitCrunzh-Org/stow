package app.stow.server.actions

import app.stow.api.Action
import app.stow.api.CancelNearNextRepeatDto
import app.stow.api.MoveReasonDto
import app.stow.api.OccurrenceDto
import app.stow.api.RejectReason.ANCHORED
import app.stow.api.RejectReason.NOT_APPLICABLE
import app.stow.api.RepeatRuleDto
import app.stow.domain.OccurrenceStatus.DONE
import app.stow.domain.OccurrenceStatus.MISSED
import app.stow.domain.OccurrenceStatus.PLANNED
import app.stow.domain.OccurrenceStatus.SKIPPED
import app.stow.server.testing.ActionTestSupport.applied
import app.stow.server.testing.ActionTestSupport.postActions
import app.stow.server.testing.ActionTestSupport.rejected
import app.stow.server.testing.ActionTestSupport.results
import app.stow.server.testing.PlanServerTest
import app.stow.server.testing.PlanTestSupport.D
import app.stow.server.testing.PlanTestSupport.at
import app.stow.server.testing.PlanTestSupport.day
import app.stow.server.testing.PlanTestSupport.movesOf
import app.stow.server.testing.PlanTestSupport.occurrence
import app.stow.server.testing.PlanTestSupport.planTask
import app.stow.server.testing.PlanTestSupport.tick
import app.stow.server.testing.PlanTestSupport.time
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import kotlinx.datetime.DayOfWeek
import kotlin.test.Test

/**
 * T-31a (spec 003 AC-47 and AC-24 "Another day"; OQ-15 (b) #96):
 * `PostponeToAnotherDay` for a task that repeats every day, through
 * `POST /api/actions`, plus the guards T-31a names.
 *
 * Contract assumed here (for the implementer):
 * - "A task that repeats every day" is a task whose repeat rule gives an
 *   occurrence on every calendar day: `RepeatRuleDto.Daily`,
 *   `RepeatRuleDto.EveryNDays(1)`, and `RepeatRuleDto.Weekdays` with all
 *   seven weekdays. Any other rule (every 2 days, six weekdays, None, ...)
 *   is postponed by the push rules as in T-31.
 * - For such a task the server applies the action as a skip of that one
 *   occurrence: status Skipped, on its own day and time, with no move
 *   stored, the same stored occurrence `MarkSkipped` would give. Its other
 *   occurrences (tomorrow's repeat) are left as they are.
 * - The guards come first: an Anchored task gets `ANCHORED`; an occurrence
 *   that is not Planned (Done, Skipped, Expired, Waiting, Missed) gets
 *   `NOT_APPLICABLE`, also for a task that repeats every day.
 * - An occurrence already on a later day is searched from the day after its
 *   own day, never earlier.
 *
 * Scenarios: "D" is Tuesday 15 December 2026, 09:00 in Copenhagen unless a
 * test says otherwise; 20 points and 10 tasks a day.
 */
class PostponeDailyTaskActionTest : PlanServerTest() {
    private val allWeek = RepeatRuleDto.Weekdays(DayOfWeek.entries.toList())

    /** The parts of a stored occurrence a skip may change, without its ids. */
    private fun OccurrenceDto.state() = copy(id = "", taskId = "")

    // ---- a task that repeats every day is skipped ----

    @Test
    fun `AC-47 Another day on a daily task skips that time and leaves it on its day`() =
        withServer {
            val alice = signedIn(plan, planTask("d", repeat = RepeatRuleDto.Daily))

            postActions(alice.token, Action.PostponeToAnotherDay("c1", "d", D)).results() shouldContainExactly
                listOf(applied("c1"))

            val stored = occurrence(alice.id, "d", D)
            (stored.date to stored.status) shouldBe (D to SKIPPED)
            stored.moveCount shouldBe 0
        }

    @Test
    fun `AC-47 Another day on a daily task stores no move`() =
        withServer {
            val alice = signedIn(plan, planTask("d", repeat = RepeatRuleDto.Daily))

            postActions(alice.token, Action.PostponeToAnotherDay("c1", "d", D))

            movesOf(alice.id, "d").shouldBeEmpty()
        }

    @Test
    fun `AC-47 Another day on a daily task leaves tomorrows repeat as it was`() =
        withServer {
            val alice = signedIn(plan, planTask("d", repeat = RepeatRuleDto.Daily))
            val tomorrowBefore = occurrence(alice.id, "d", day(1))
            withClue("precondition: tomorrow is planned") { tomorrowBefore.status shouldBe PLANNED }

            postActions(alice.token, Action.PostponeToAnotherDay("c1", "d", D))

            occurrence(alice.id, "d", day(1)) shouldBe tomorrowBefore
        }

    @Test
    fun `AC-47 Another day on a daily task stores the same occurrence as MarkSkipped`() =
        withServer {
            val alice =
                signedIn(
                    plan,
                    planTask("d1", time = time(16), repeat = RepeatRuleDto.Daily),
                    planTask("d2", time = time(16), repeat = RepeatRuleDto.Daily),
                )

            postActions(
                alice.token,
                Action.PostponeToAnotherDay("c1", "d1", D),
                Action.MarkSkipped("c2", "d2", D),
            ).results() shouldContainExactly listOf(applied("c1"), applied("c2"))

            occurrence(alice.id, "d1", D).state() shouldBe occurrence(alice.id, "d2", D).state()
        }

    @Test
    fun `AC-47 Another day on a fixed-time daily task keeps its time when skipped`() =
        withServer {
            val alice = signedIn(plan, planTask("d", time = time(16), repeat = RepeatRuleDto.Daily))

            postActions(alice.token, Action.PostponeToAnotherDay("c1", "d", D))

            val stored = occurrence(alice.id, "d", D)
            Triple(stored.date, stored.time, stored.status) shouldBe Triple(D, time(16), SKIPPED)
        }

    @Test
    fun `AC-47 Another day on a later time of a daily task skips that time only`() =
        withServer {
            val alice = signedIn(plan, planTask("d", repeat = RepeatRuleDto.Daily))
            val todayBefore = occurrence(alice.id, "d", D)

            postActions(alice.token, Action.PostponeToAnotherDay("c1", "d", day(2))).results() shouldContainExactly
                listOf(applied("c1"))

            val stored = occurrence(alice.id, "d", day(2))
            (stored.date to stored.status) shouldBe (day(2) to SKIPPED)
            occurrence(alice.id, "d", D) shouldBe todayBefore
            movesOf(alice.id, "d").shouldBeEmpty()
        }

    @Test
    fun `AC-47 Another day on a task repeating every 1 day skips that time`() =
        withServer {
            val alice = signedIn(plan, planTask("d", repeat = RepeatRuleDto.EveryNDays(1)))

            postActions(alice.token, Action.PostponeToAnotherDay("c1", "d", D))

            val stored = occurrence(alice.id, "d", D)
            (stored.date to stored.status) shouldBe (D to SKIPPED)
            movesOf(alice.id, "d").shouldBeEmpty()
        }

    @Test
    fun `AC-47 Another day on a task repeating on all seven weekdays skips that time`() =
        withServer {
            val alice = signedIn(plan, planTask("d", repeat = allWeek))

            postActions(alice.token, Action.PostponeToAnotherDay("c1", "d", D))

            val stored = occurrence(alice.id, "d", D)
            (stored.date to stored.status) shouldBe (D to SKIPPED)
            movesOf(alice.id, "d").shouldBeEmpty()
        }

    @Test
    fun `AC-47 a daily task skipped by Another day stays skipped when the planner runs later`() =
        withServer {
            val alice = signedIn(plan, planTask("d", repeat = RepeatRuleDto.Daily))
            postActions(alice.token, Action.PostponeToAnotherDay("c1", "d", D))
            clock.setTo(at(D, time(22, 30)))

            tick(alice.token, plan)

            val stored = occurrence(alice.id, "d", D)
            (stored.date to stored.status) shouldBe (D to SKIPPED)
            movesOf(alice.id, "d").shouldBeEmpty()
        }

    // ---- tasks that do not repeat every day are still postponed ----

    @Test
    fun `AC-47 Another day on a task repeating every 2 days is still postponed by the push rules`() =
        withServer {
            val everyOther =
                planTask("e", repeat = RepeatRuleDto.EveryNDays(2))
                    .copy(cancelNearNextRepeat = CancelNearNextRepeatDto.Off)
            val alice = signedIn(plan, everyOther)

            postActions(alice.token, Action.PostponeToAnotherDay("c1", "e", D)).results() shouldContainExactly
                listOf(applied("c1"))

            val stored = occurrence(alice.id, "e", D)
            stored.status shouldNotBe SKIPPED
            (stored.date to stored.status) shouldBe (day(1) to PLANNED)
            movesOf(alice.id, "e").single().reason shouldBe MoveReasonDto.Postponed
        }

    @Test
    fun `AC-47 Another day on a task repeating on six weekdays is still postponed by the push rules`() =
        withServer {
            // Every day but Wednesday (D + 1), so Wednesday has no repeat of its own.
            val sixDays =
                planTask("s", repeat = RepeatRuleDto.Weekdays(DayOfWeek.entries - DayOfWeek.WEDNESDAY))
                    .copy(cancelNearNextRepeat = CancelNearNextRepeatDto.Off)
            val alice = signedIn(plan, sixDays)

            postActions(alice.token, Action.PostponeToAnotherDay("c1", "s", D)).results() shouldContainExactly
                listOf(applied("c1"))

            val stored = occurrence(alice.id, "s", D)
            (stored.date to stored.status) shouldBe (day(1) to PLANNED)
            movesOf(alice.id, "s").single().reason shouldBe MoveReasonDto.Postponed
        }

    // ---- the guards come before the skip ----

    @Test
    fun `AC-47 Another day on an Anchored daily task is still rejected ANCHORED and not skipped`() =
        withServer {
            val alice = signedIn(plan, dailyAnchored)
            val before = occurrence(alice.id, "r", D)

            postActions(alice.token, Action.PostponeToAnotherDay("c1", "r", D)).results() shouldContainExactly
                listOf(rejected("c1", ANCHORED))

            occurrence(alice.id, "r", D) shouldBe before
        }

    @Test
    fun `AC-47 Another day on a daily task already done is rejected NOT_APPLICABLE and stays done`() =
        withServer {
            val alice = signedIn(plan, planTask("d", repeat = RepeatRuleDto.Daily))
            postActions(alice.token, Action.MarkDone("c0", "d", D))
            val before = occurrence(alice.id, "d", D)
            withClue("precondition: done") { before.status shouldBe DONE }

            postActions(alice.token, Action.PostponeToAnotherDay("c1", "d", D)).results() shouldContainExactly
                listOf(rejected("c1", NOT_APPLICABLE))

            occurrence(alice.id, "d", D) shouldBe before
        }

    @Test
    fun `AC-47 a second Another day on a daily task already skipped is rejected NOT_APPLICABLE`() =
        withServer {
            val alice = signedIn(plan, planTask("d", repeat = RepeatRuleDto.Daily))

            val results =
                postActions(
                    alice.token,
                    Action.PostponeToAnotherDay("c1", "d", D),
                    Action.PostponeToAnotherDay("c2", "d", D),
                ).results()

            results shouldContainExactly listOf(applied("c1"), rejected("c2", NOT_APPLICABLE))
            occurrence(alice.id, "d", D).status shouldBe SKIPPED
        }

    @Test
    fun `AC-47 Another day on a missed daily task is rejected NOT_APPLICABLE after Unanchor`() =
        withServer {
            // The Anchored daily task is Missed once D has ended; unanchoring it leaves it Missed.
            val alice = signedIn(plan, dailyAnchored)
            clock.setTo(at(D, time(22, 30)))
            tick(alice.token, plan)
            withClue("precondition: missed") { occurrence(alice.id, "r", D).status shouldBe MISSED }

            val results =
                postActions(alice.token, Action.Unanchor("c1", "r"), Action.PostponeToAnotherDay("c2", "r", D))
                    .results()

            results shouldContainExactly listOf(applied("c1"), rejected("c2", NOT_APPLICABLE))
            occurrence(alice.id, "r", D).status shouldBe MISSED
            movesOf(alice.id, "r").shouldBeEmpty()
        }

    @Test
    fun `AC-47 Another day on a missed one-off task is rejected NOT_APPLICABLE after Unanchor`() =
        withServer {
            val alice = signedIn(plan, planTask("a", time = time(10), anchored = true))
            clock.setTo(at(D, time(22, 30)))
            tick(alice.token, plan)
            withClue("precondition: missed") { occurrence(alice.id, "a", D).status shouldBe MISSED }
            val before = occurrence(alice.id, "a", D)

            val results =
                postActions(alice.token, Action.Unanchor("c1", "a"), Action.PostponeToAnotherDay("c2", "a", D))
                    .results()

            results shouldContainExactly listOf(applied("c1"), rejected("c2", NOT_APPLICABLE))
            occurrence(alice.id, "a", D) shouldBe before
            movesOf(alice.id, "a").shouldBeEmpty()
        }

    @Test
    fun `AC-47 Another day on a task on the waiting list is rejected NOT_APPLICABLE and changes nothing`() =
        withServer {
            val alice = withBWaiting()
            val before = occurrence(alice.id, "b", D)
            val movesBefore = movesOf(alice.id, "b")

            postActions(alice.token, Action.PostponeToAnotherDay("c1", "b", D)).results() shouldContainExactly
                listOf(rejected("c1", NOT_APPLICABLE))

            occurrence(alice.id, "b", D) shouldBe before
            movesOf(alice.id, "b") shouldBe movesBefore
        }

    // ---- an occurrence already on a later day ----

    @Test
    fun `AC-47 Another day on a task already on a later day lands on the day after its own day`() =
        withServer {
            // Every day has room, so the first day searched is where it lands.
            val alice = signedIn(plan, planTask("o", date = day(3)))

            postActions(alice.token, Action.PostponeToAnotherDay("c1", "o", day(3))).results() shouldContainExactly
                listOf(applied("c1"))

            occurrence(alice.id, "o", day(3)).date shouldBe day(4)
            movesOf(alice.id, "o") shouldHaveSize 1
        }

    @Test
    fun `AC-47 Another day on a task moved by hand to a later day searches from the day after that day`() =
        withServer {
            val alice = signedIn(plan, planTask("t1"))
            postActions(alice.token, Action.MoveByHand("c0", "t1", D, day(2), null))
            withClue("precondition: on D + 2") { occurrence(alice.id, "t1", D).date shouldBe day(2) }

            postActions(alice.token, Action.PostponeToAnotherDay("c1", "t1", D)).results() shouldContainExactly
                listOf(applied("c1"))

            occurrence(alice.id, "t1", D).date shouldBe day(3)
        }
}
