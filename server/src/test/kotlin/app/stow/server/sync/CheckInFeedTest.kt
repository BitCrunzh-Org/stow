package app.stow.server.sync

import app.stow.api.Action
import app.stow.api.CheckInDto
import app.stow.api.SignalDto
import app.stow.api.SignalKindDto
import app.stow.domain.CheckInAnswer.HEAVIER
import app.stow.domain.CheckInAnswer.KEEP
import app.stow.domain.CheckInAnswer.LIGHTER
import app.stow.domain.CheckInAnswer.YES
import app.stow.domain.CheckInKind.APPOINTMENT
import app.stow.domain.CheckInKind.DAY_FEELING
import app.stow.domain.CheckInKind.KEEPS_SLIDING
import app.stow.server.testing.ActionTestSupport.add
import app.stow.server.testing.ActionTestSupport.applied
import app.stow.server.testing.ActionTestSupport.postActions
import app.stow.server.testing.ActionTestSupport.results
import app.stow.server.testing.ChangeFeedTestSupport.changesSince
import app.stow.server.testing.ChangeFeedTestSupport.isEmpty
import app.stow.server.testing.ChangeFeedTestSupport.snapshot
import app.stow.server.testing.LogCapture
import app.stow.server.testing.PlanServerTest
import app.stow.server.testing.PlanTestSupport.D
import app.stow.server.testing.PlanTestSupport.at
import app.stow.server.testing.PlanTestSupport.day
import app.stow.server.testing.PlanTestSupport.planTask
import app.stow.server.testing.PlanTestSupport.plans
import app.stow.server.testing.PlanTestSupport.tick
import app.stow.server.testing.PlanTestSupport.time
import app.stow.server.testing.TestDatabase
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.comparables.shouldBeGreaterThan
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain
import io.ktor.server.testing.ApplicationTestBuilder
import kotlin.test.Test

/**
 * Slice 004 T-3 (spec 004 AC-17 to AC-20; plan 004 "Domain and API": "The
 * change feed carries reminder settings and check-in answers like view
 * settings"; plan "Server": "Signals (`SignalRows`) are already stored; the
 * feed sends `KEEPS_SLIDING`"; OQ-2 decided: answers visible to the user
 * only): check-in answers and the planner's keeps-sliding signals reach the
 * user's phones through `GET /api/changes`.
 *
 * Scenarios are told in the user's time (Copenhagen, waking hours 08:00 to
 * 22:00); "D" is Tuesday 15 December 2026 (see [PlanServerTest]).
 *
 * Contract assumed here (for the implementer):
 * - `ChangeFeed.checkIns`: in the full plan (no cursor) every stored check-in
 *   of the account (answers and dismissals), in any order; with a cursor,
 *   the check-ins stored after it. A second answer to the same question
 *   changes nothing (see `CheckInActionTest`), so it brings no other answer.
 * - `ChangeFeed.signals`: in the full plan every stored `KEEPS_SLIDING`
 *   signal of the account; with a cursor, the `KEEPS_SLIDING` signals stored
 *   after it. Whether other signal kinds are sent too is the implementer's
 *   choice (the morning note, AC-16, will use moves and waiting-list
 *   signals); these tests only require `KEEPS_SLIDING`.
 * - Storing a check-in, or a keeps-sliding signal, moves the account's cursor
 *   like any other change. Another account's check-ins and signals never
 *   show up and never move this account's cursor.
 * - There is no helper-facing route in this slice (helpers come in phase 6);
 *   check-ins are only ever sent to the account that stored them.
 * - Nothing about a check-in is logged: no task title and no answer.
 */
class CheckInFeedTest : PlanServerTest() {
    /** Asks "keeps sliding" after one move. */
    private val askAfterOneMove = plan.copy(askAfterMoves = 1)

    /**
     * Movable "s" is open on D. When D ends (22:30) it was not done; the planner
     * moves it to D+1, its first move, which with "ask after 1 move" makes a
     * `KEEPS_SLIDING` signal for "s" on D+1.
     */
    private suspend fun ApplicationTestBuilder.withSSliding(user: User) {
        clock.setTo(at(D, time(22, 30)))
        tick(user.token, askAfterOneMove)
        withClue("precondition: the planner said s keeps sliding") {
            plans.signals(user.id) shouldContain keepsSlidingS
        }
    }

    private val keepsSlidingS = SignalDto(SignalKindDto.KEEPS_SLIDING, "s", day(1))

    private suspend fun ApplicationTestBuilder.slidingUser(email: String = "alice@example.test"): User {
        clock.setTo(at(D, time(9)))
        return signedIn(askAfterOneMove, planTask("s"), email = email)
    }

    // ---- Check-ins in the full plan ----

    @Test
    fun `AC-20 the full plan carries every stored answer and dismissal`() =
        withServer {
            val alice = signedIn(plan, planTask("a"))
            postActions(
                alice.token,
                Action.AnswerCheckIn("c1", APPOINTMENT, "a", D, YES),
                Action.AnswerCheckIn("c2", KEEPS_SLIDING, "a", D, null),
                Action.AnswerCheckIn("c3", DAY_FEELING, null, D, HEAVIER),
            )

            snapshot(alice.token).feed.checkIns shouldContainExactlyInAnyOrder
                listOf(
                    CheckInDto(APPOINTMENT, "a", D, YES),
                    CheckInDto(KEEPS_SLIDING, "a", D, null),
                    CheckInDto(DAY_FEELING, null, D, HEAVIER),
                )
        }

    @Test
    fun `AC-20 the full plan still carries the answers after a later pull`() =
        withServer {
            val alice = signedIn(plan)
            postActions(alice.token, Action.AnswerCheckIn("c1", DAY_FEELING, null, D, LIGHTER))
            val first = snapshot(alice.token)
            changesSince(alice.token, first.cursor)

            snapshot(alice.token).feed.checkIns shouldContainExactly listOf(CheckInDto(DAY_FEELING, null, D, LIGHTER))
        }

    // ---- Check-ins after a cursor ----

    @Test
    fun `AC-20 an answer after the cursor comes in the feed with a higher cursor`() =
        withServer {
            val alice = signedIn(plan, planTask("a"))
            val before = snapshot(alice.token)

            postActions(alice.token, Action.AnswerCheckIn("c1", APPOINTMENT, "a", D, YES))
                .results() shouldContainExactly listOf(applied("c1"))
            val next = changesSince(alice.token, before.cursor)

            next.feed.checkIns shouldContainExactly listOf(CheckInDto(APPOINTMENT, "a", D, YES))
            next.feed.tasks.shouldBeEmpty()
            next.feed.occurrences.shouldBeEmpty()
            next.feed.tombstones.shouldBeEmpty()
            next.feed.settings.shouldBeNull()
            next.feed.cursor shouldBeGreaterThan before.feed.cursor
        }

    @Test
    fun `AC-20 a dismissal after the cursor comes in the feed so other phones stop asking`() =
        withServer {
            val alice = signedIn(plan)
            val otherPhone = snapshot(alice.token)

            postActions(alice.token, Action.AnswerCheckIn("c1", DAY_FEELING, null, D, null))

            changesSince(alice.token, otherPhone.cursor).feed.checkIns shouldContainExactly
                listOf(CheckInDto(DAY_FEELING, null, D, null))
        }

    @Test
    fun `AC-20 nothing is new straight after an answer was pulled`() =
        withServer {
            val alice = signedIn(plan)
            val before = snapshot(alice.token)
            postActions(alice.token, Action.AnswerCheckIn("c1", DAY_FEELING, null, D, LIGHTER))
            val pulled = changesSince(alice.token, before.cursor)

            val next = changesSince(alice.token, pulled.cursor)

            withClue(next.feed) { next.feed.isEmpty() shouldBe true }
        }

    @Test
    fun `AC-20 a second answer to the same question never brings another answer to the phones`() =
        withServer {
            val alice = signedIn(plan)
            postActions(alice.token, Action.AnswerCheckIn("c1", DAY_FEELING, null, D, LIGHTER))
            val before = snapshot(alice.token)

            postActions(alice.token, Action.AnswerCheckIn("c2", DAY_FEELING, null, D, HEAVIER))

            changesSince(alice.token, before.cursor).feed.checkIns shouldNotContain
                CheckInDto(DAY_FEELING, null, D, HEAVIER)
        }

    @Test
    fun `AC-20 the feed after a cursor has no check-ins when only tasks or settings changed`() =
        withServer {
            val alice = signedIn(plan, planTask("a"))
            postActions(alice.token, Action.AnswerCheckIn("c1", DAY_FEELING, null, D, LIGHTER))
            val before = snapshot(alice.token)

            postActions(
                alice.token,
                add("t1", planTask("b", date = day(2))),
                Action.UpdatePlanSettings("p1", plan.copy(gracePeriodMinutes = 30)),
            )

            changesSince(alice.token, before.cursor).feed.checkIns.shouldBeEmpty()
        }

    @Test
    fun `AC-19 another account's answers never show up and never move this account's cursor`() =
        withServer {
            val alice = signedIn(plan)
            val bob = signedIn(plan, email = "bob@example.test")
            val aliceBefore = snapshot(alice.token)

            postActions(bob.token, Action.AnswerCheckIn("b1", DAY_FEELING, null, D, HEAVIER))
            val aliceAfter = changesSince(alice.token, aliceBefore.cursor)

            withClue(aliceAfter.feed) { aliceAfter.feed.isEmpty() shouldBe true }
            aliceAfter.cursor shouldBe aliceBefore.cursor
            snapshot(alice.token).feed.checkIns.shouldBeEmpty()
        }

    // ---- Keeps sliding signals reach the phone ----

    @Test
    fun `AC-18 a keeps sliding signal from the planner is in the full plan`() =
        withServer {
            val alice = slidingUser()
            withSSliding(alice)

            snapshot(alice.token).feed.signals shouldContain keepsSlidingS
        }

    @Test
    fun `AC-18 a keeps sliding signal made after the cursor comes in the feed after it`() =
        withServer {
            val alice = slidingUser()
            val before = snapshot(alice.token)
            withClue("precondition: no signal yet") {
                before.feed.signals
                    .filter { it.kind == SignalKindDto.KEEPS_SLIDING }
                    .shouldBeEmpty()
            }

            withSSliding(alice)
            val next = changesSince(alice.token, before.cursor)

            next.feed.signals shouldContain keepsSlidingS
            next.feed.cursor shouldBeGreaterThan before.feed.cursor
        }

    @Test
    fun `AC-18 a keeps sliding signal pulled once does not come again`() =
        withServer {
            val alice = slidingUser()
            val before = snapshot(alice.token)
            withSSliding(alice)
            val pulled = changesSince(alice.token, before.cursor)

            changesSince(alice.token, pulled.cursor).feed.signals shouldNotContain keepsSlidingS
        }

    @Test
    fun `AC-18 a keeps sliding signal stored before is in the full plan`() =
        withServer {
            val alice = signedIn(plan, planTask("old"))
            storeSignal(alice.id, "old", SignalKindDto.KEEPS_SLIDING, day(-2))

            snapshot(alice.token).feed.signals shouldContain SignalDto(SignalKindDto.KEEPS_SLIDING, "old", day(-2))
        }

    @Test
    fun `AC-18 another account's keeps sliding signal never reaches this account`() =
        withServer {
            val alice = signedIn(askAfterOneMove)
            val bob = slidingUser(email = "bob@example.test")
            val aliceBefore = snapshot(alice.token)

            withSSliding(bob)

            snapshot(alice.token).feed.signals.shouldBeEmpty()
            changesSince(alice.token, aliceBefore.cursor).feed.signals.shouldBeEmpty()
        }

    @Test
    fun `AC-18 the keeps sliding question can be answered for the signal's task and day`() =
        withServer {
            val alice = slidingUser()
            withSSliding(alice)
            val signal = snapshot(alice.token).feed.signals.first { it.kind == SignalKindDto.KEEPS_SLIDING }

            postActions(alice.token, Action.AnswerCheckIn("c1", KEEPS_SLIDING, signal.taskId, signal.date, KEEP))
                .results() shouldContainExactly listOf(applied("c1"))

            snapshot(alice.token).feed.checkIns shouldContainExactly
                listOf(CheckInDto(KEEPS_SLIDING, "s", day(1), KEEP))
        }

    // ---- Privacy ----

    @Test
    fun `AC-19 answering check-ins logs no task title and no answer`() {
        val title = "CheckInTitleMarker Jx41 tandlaege"
        LogCapture().use { logs ->
            withServer {
                val alice = signedIn(plan, planTask("a", title = title))
                val before = snapshot(alice.token)

                postActions(
                    alice.token,
                    Action.AnswerCheckIn("c1", APPOINTMENT, "a", D, YES),
                    Action.AnswerCheckIn("c2", DAY_FEELING, null, D, HEAVIER),
                ).results() shouldContainExactly listOf(applied("c1"), applied("c2"))
                changesSince(alice.token, before.cursor)
                snapshot(alice.token)
            }

            val text = logs.text()
            text shouldNotContain "Jx41"
            text shouldNotContain "CheckInTitleMarker"
            text shouldNotContain "HEAVIER"
        }
    }

    /** Inserts one signal row with plain SQL, as the planner stores them (table `signals`, V1). */
    private fun storeSignal(
        accountId: Long,
        taskId: String,
        kind: SignalKindDto,
        date: kotlinx.datetime.LocalDate,
    ) {
        TestDatabase.connect().use { connection ->
            connection
                .prepareStatement(
                    "INSERT INTO signals (account_id, task_id, kind, signal_date, created_at) VALUES (?, ?, ?, ?, ?)",
                ).use { statement ->
                    statement.setLong(1, accountId)
                    statement.setString(2, taskId)
                    statement.setString(3, kind.name)
                    statement.setString(4, date.toString())
                    statement.setString(5, "2026-12-13 08:00:00.000000")
                    statement.executeUpdate()
                }
        }
    }
}
