package app.stow.server.actions

import app.stow.api.Action
import app.stow.api.CheckInDto
import app.stow.api.RejectReason
import app.stow.domain.CheckInAnswer
import app.stow.domain.CheckInAnswer.AS_PLANNED
import app.stow.domain.CheckInAnswer.HEAVIER
import app.stow.domain.CheckInAnswer.KEEP
import app.stow.domain.CheckInAnswer.LET_GO
import app.stow.domain.CheckInAnswer.LIGHTER
import app.stow.domain.CheckInAnswer.NO
import app.stow.domain.CheckInAnswer.SMALLER
import app.stow.domain.CheckInAnswer.YES
import app.stow.domain.CheckInKind
import app.stow.domain.CheckInKind.APPOINTMENT
import app.stow.domain.CheckInKind.DAY_FEELING
import app.stow.domain.CheckInKind.KEEPS_SLIDING
import app.stow.domain.OccurrenceStatus
import app.stow.server.testing.ActionTestSupport.actionJson
import app.stow.server.testing.ActionTestSupport.applied
import app.stow.server.testing.ActionTestSupport.batchJson
import app.stow.server.testing.ActionTestSupport.postActions
import app.stow.server.testing.ActionTestSupport.postActionsBody
import app.stow.server.testing.ActionTestSupport.rejected
import app.stow.server.testing.ActionTestSupport.results
import app.stow.server.testing.ActionTestSupport.with
import app.stow.server.testing.ChangeFeedTestSupport.snapshot
import app.stow.server.testing.PlanServerTest
import app.stow.server.testing.PlanTestSupport.D
import app.stow.server.testing.PlanTestSupport.at
import app.stow.server.testing.PlanTestSupport.day
import app.stow.server.testing.PlanTestSupport.occurrence
import app.stow.server.testing.PlanTestSupport.planTask
import app.stow.server.testing.PlanTestSupport.tick
import app.stow.server.testing.PlanTestSupport.time
import app.stow.server.testing.SessionTestSupport.json
import app.stow.server.testing.SessionTestSupport.signIn
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.ApplicationTestBuilder
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test

/**
 * Slice 004 T-3 (spec 004 AC-17 to AC-20; plan 004 "Domain and API":
 * `CheckIn`, `AnswerCheckIn(kind, taskId?, date, answer?)` with "answer null
 * = dismissed"; plan "Server": "`AnswerCheckIn` is idempotent per key"; OQ-2
 * (#133) decided: end-of-day answers live on the server, per day, for the
 * user only): the answers and dismissals of the three check-in questions are
 * stored per account on the server, so a question is never asked twice on
 * any of the user's phones.
 *
 * Stored check-ins are read only through `GET /api/changes`
 * (`ChangeFeed.checkIns`); the store behind them is the implementer's choice
 * (table `check_ins`, created by migration V8; see `CheckInsMigrationTest`).
 * The feed rules are in `CheckInFeedTest`.
 *
 * Scenarios are told in the user's time (Copenhagen, waking hours 08:00 to
 * 22:00); "D" is Tuesday 15 December 2026 (see [PlanServerTest]).
 *
 * Contract assumed here (for the implementer):
 * - Answers per kind: APPOINTMENT `YES`/`NO` and KEEPS_SLIDING
 *   `KEEP`/`SMALLER`/`LET_GO` name a task; DAY_FEELING
 *   `LIGHTER`/`AS_PLANNED`/`HEAVIER` names no task, only its day. An answer
 *   of null is a dismissal (AC-20).
 * - The key of a check-in is (account, kind, task or none, date). The first
 *   `AnswerCheckIn` for a key is stored and `Applied`. A later one for the
 *   same key, with another action id, is also `Applied` but changes nothing:
 *   the first answer or dismissal is kept (a question is never asked twice,
 *   AC-20). The same action id sent again gets its first result, as for
 *   every action.
 * - `AnswerCheckIn` only records the answer: it never changes a task,
 *   occurrence or move. "Yes" (`MarkDone`), "No" (`AddTask` for "Ny tid"),
 *   "Let it go" (`MarkSkipped` / `DeleteTask`) are separate actions the app
 *   sends (AC-17, AC-18).
 * - A task-bound `AnswerCheckIn` naming a task the account does not have
 *   (unknown, or another account's) gets `Rejected(TASK_NOT_FOUND)` and
 *   stores nothing. The server does not check whether the question was due
 *   (that the appointment was Missed or the task had a keeps-sliding
 *   signal); the app decides when to ask.
 * - A DAY_FEELING `AnswerCheckIn` names no task, so it needs no plan settings
 *   (like `UpdateViewSettings`).
 * - An `AnswerCheckIn` that cannot be decoded (unknown kind or answer, no
 *   kind, no date, a date that is not a date), has an answer that does not
 *   belong to its kind, or whose task id does not fit its kind (none for
 *   APPOINTMENT or KEEPS_SLIDING, one for DAY_FEELING) makes the whole
 *   request `400 {"result":"invalid_actions"}` and applies nothing, as any
 *   malformed action.
 * - Check-ins hold only the task id, the date and the enums, never task text.
 */
class CheckInActionTest : PlanServerTest() {
    /** An Anchored appointment at 10:00 on D. */
    private val appointment = planTask("appt", time = time(10), anchored = true)

    private fun answer(
        id: String,
        kind: CheckInKind,
        taskId: String?,
        date: LocalDate,
        answer: CheckInAnswer?,
    ): Action = Action.AnswerCheckIn(id, kind, taskId, date, answer)

    /** Signs Alice in on D with the appointment and movable "m"; the next morning the appointment is Missed. */
    private suspend fun ApplicationTestBuilder.morningAfterMissedAppointment(): User {
        clock.setTo(at(D, time(9)))
        val user = signedIn(plan, appointment, planTask("m"))
        clock.setTo(at(day(1), time(9)))
        tick(user.token, plan)
        withClue("precondition: the appointment ended Missed") {
            occurrence(user.id, "appt", D).status shouldBe OccurrenceStatus.MISSED
        }
        return user
    }

    private suspend fun ApplicationTestBuilder.checkInsOf(token: String): List<CheckInDto> = snapshot(token).feed.checkIns

    // ---- Answers are stored ----

    @Test
    fun `AC-17 a yes to the appointment question is applied and stored`() =
        withServer {
            val alice = morningAfterMissedAppointment()

            postActions(alice.token, answer("c1", APPOINTMENT, "appt", D, YES)).results() shouldContainExactly
                listOf(applied("c1"))

            checkInsOf(alice.token) shouldContainExactly listOf(CheckInDto(APPOINTMENT, "appt", D, YES))
        }

    @Test
    fun `AC-17 a no to the appointment question is applied and stored`() =
        withServer {
            val alice = morningAfterMissedAppointment()

            postActions(alice.token, answer("c1", APPOINTMENT, "appt", D, NO)).results() shouldContainExactly
                listOf(applied("c1"))

            checkInsOf(alice.token) shouldContainExactly listOf(CheckInDto(APPOINTMENT, "appt", D, NO))
        }

    @Test
    fun `AC-18 each answer to the keeps sliding question can be stored`() =
        withServer {
            val alice = signedIn(plan, planTask("k1"), planTask("k2"), planTask("k3"))

            postActions(
                alice.token,
                answer("c1", KEEPS_SLIDING, "k1", D, KEEP),
                answer("c2", KEEPS_SLIDING, "k2", D, SMALLER),
                answer("c3", KEEPS_SLIDING, "k3", D, LET_GO),
            ).results() shouldContainExactly listOf(applied("c1"), applied("c2"), applied("c3"))

            checkInsOf(alice.token) shouldContainExactlyInAnyOrder
                listOf(
                    CheckInDto(KEEPS_SLIDING, "k1", D, KEEP),
                    CheckInDto(KEEPS_SLIDING, "k2", D, SMALLER),
                    CheckInDto(KEEPS_SLIDING, "k3", D, LET_GO),
                )
        }

    @Test
    fun `AC-19 each end-of-day answer is stored for its own day`() =
        withServer {
            val alice = signedIn(plan)

            postActions(
                alice.token,
                answer("c1", DAY_FEELING, null, D, LIGHTER),
                answer("c2", DAY_FEELING, null, day(1), AS_PLANNED),
                answer("c3", DAY_FEELING, null, day(2), HEAVIER),
            ).results() shouldContainExactly listOf(applied("c1"), applied("c2"), applied("c3"))

            checkInsOf(alice.token) shouldContainExactlyInAnyOrder
                listOf(
                    CheckInDto(DAY_FEELING, null, D, LIGHTER),
                    CheckInDto(DAY_FEELING, null, day(1), AS_PLANNED),
                    CheckInDto(DAY_FEELING, null, day(2), HEAVIER),
                )
        }

    @Test
    fun `AC-19 an end-of-day answer can be stored before the account has plan settings`() =
        withServer {
            val token = signIn("alice@example.test", clock)

            postActions(token, answer("c1", DAY_FEELING, null, D, HEAVIER)).results() shouldContainExactly
                listOf(applied("c1"))

            checkInsOf(token) shouldContainExactly listOf(CheckInDto(DAY_FEELING, null, D, HEAVIER))
        }

    @Test
    fun `AC-20 a new account has no check-ins`() =
        withServer {
            val alice = signedIn(plan, planTask("a"))

            checkInsOf(alice.token).shouldBeEmpty()
        }

    // ---- Dismissed without an answer ----

    @Test
    fun `AC-20 every question can be dismissed without an answer and the dismissal is stored`() =
        withServer {
            val alice = morningAfterMissedAppointment()

            postActions(
                alice.token,
                answer("c1", APPOINTMENT, "appt", D, null),
                answer("c2", KEEPS_SLIDING, "m", day(1), null),
                answer("c3", DAY_FEELING, null, D, null),
            ).results() shouldContainExactly listOf(applied("c1"), applied("c2"), applied("c3"))

            val stored = checkInsOf(alice.token)
            stored shouldContainExactlyInAnyOrder
                listOf(
                    CheckInDto(APPOINTMENT, "appt", D, null),
                    CheckInDto(KEEPS_SLIDING, "m", day(1), null),
                    CheckInDto(DAY_FEELING, null, D, null),
                )
            stored.forEach { withClue(it) { it.dismissed shouldBe true } }
        }

    // ---- Never asked twice ----

    @Test
    fun `AC-20 a second answer to the same question keeps the first answer`() =
        withServer {
            val alice = morningAfterMissedAppointment()
            postActions(alice.token, answer("c1", APPOINTMENT, "appt", D, YES))

            postActions(alice.token, answer("c2", APPOINTMENT, "appt", D, NO)).results() shouldContainExactly
                listOf(applied("c2"))

            checkInsOf(alice.token) shouldContainExactly listOf(CheckInDto(APPOINTMENT, "appt", D, YES))
        }

    @Test
    fun `AC-20 a second end-of-day answer for the same day keeps the first`() =
        withServer {
            val alice = signedIn(plan)

            postActions(
                alice.token,
                answer("c1", DAY_FEELING, null, D, LIGHTER),
                answer("c2", DAY_FEELING, null, D, HEAVIER),
            ).results() shouldContainExactly listOf(applied("c1"), applied("c2"))

            checkInsOf(alice.token) shouldContainExactly listOf(CheckInDto(DAY_FEELING, null, D, LIGHTER))
        }

    @Test
    fun `AC-20 an answer after a dismissal keeps the dismissal`() =
        withServer {
            val alice = signedIn(plan, planTask("k"))
            postActions(alice.token, answer("c1", KEEPS_SLIDING, "k", D, null))

            postActions(alice.token, answer("c2", KEEPS_SLIDING, "k", D, LET_GO)).results() shouldContainExactly
                listOf(applied("c2"))

            checkInsOf(alice.token) shouldContainExactly listOf(CheckInDto(KEEPS_SLIDING, "k", D, null))
        }

    @Test
    fun `AC-20 a dismissal after an answer keeps the answer`() =
        withServer {
            val alice = signedIn(plan)
            postActions(alice.token, answer("c1", DAY_FEELING, null, D, AS_PLANNED))

            postActions(alice.token, answer("c2", DAY_FEELING, null, D, null)).results() shouldContainExactly
                listOf(applied("c2"))

            checkInsOf(alice.token) shouldContainExactly listOf(CheckInDto(DAY_FEELING, null, D, AS_PLANNED))
        }

    @Test
    fun `AC-20 an answer sent again with the same id is not applied again`() =
        withServer {
            val alice = signedIn(plan)
            postActions(alice.token, answer("c1", DAY_FEELING, null, D, LIGHTER))

            postActions(alice.token, answer("c1", DAY_FEELING, null, day(1), HEAVIER)).results() shouldContainExactly
                listOf(applied("c1"))

            checkInsOf(alice.token) shouldContainExactly listOf(CheckInDto(DAY_FEELING, null, D, LIGHTER))
        }

    @Test
    fun `AC-20 the answer from one phone is kept when another phone answers the same question`() =
        withServer {
            val alice = signedIn(plan, planTask("k"))
            val otherPhone = signIn("alice@example.test", clock, nickname = null)
            postActions(alice.token, answer("phone1-c1", KEEPS_SLIDING, "k", D, KEEP))

            postActions(otherPhone, answer("phone2-c1", KEEPS_SLIDING, "k", D, LET_GO)).results() shouldContainExactly
                listOf(applied("phone2-c1"))

            checkInsOf(otherPhone) shouldContainExactly listOf(CheckInDto(KEEPS_SLIDING, "k", D, KEEP))
        }

    @Test
    fun `AC-20 questions differing in kind task or day are kept apart`() =
        withServer {
            val alice = signedIn(plan, planTask("a"), planTask("b"))

            postActions(
                alice.token,
                answer("c1", APPOINTMENT, "a", D, YES),
                answer("c2", KEEPS_SLIDING, "a", D, KEEP),
                answer("c3", APPOINTMENT, "b", D, NO),
                answer("c4", APPOINTMENT, "a", day(1), NO),
                answer("c5", DAY_FEELING, null, D, LIGHTER),
                answer("c6", DAY_FEELING, null, day(1), HEAVIER),
            ).results() shouldContainExactly (1..6).map { applied("c$it") }

            checkInsOf(alice.token) shouldContainExactlyInAnyOrder
                listOf(
                    CheckInDto(APPOINTMENT, "a", D, YES),
                    CheckInDto(KEEPS_SLIDING, "a", D, KEEP),
                    CheckInDto(APPOINTMENT, "b", D, NO),
                    CheckInDto(APPOINTMENT, "a", day(1), NO),
                    CheckInDto(DAY_FEELING, null, D, LIGHTER),
                    CheckInDto(DAY_FEELING, null, day(1), HEAVIER),
                )
        }

    @Test
    fun `AC-20 answers and dismissals follow the user to a new phone`() =
        withServer {
            val alice = morningAfterMissedAppointment()
            postActions(
                alice.token,
                answer("c1", APPOINTMENT, "appt", D, YES),
                answer("c2", DAY_FEELING, null, D, null),
            )

            val newPhone = signIn("alice@example.test", clock, nickname = null)

            checkInsOf(newPhone) shouldContainExactlyInAnyOrder
                listOf(CheckInDto(APPOINTMENT, "appt", D, YES), CheckInDto(DAY_FEELING, null, D, null))
        }

    @Test
    fun `AC-19 answers are kept per account`() =
        withServer {
            val alice = signedIn(plan, planTask("k"))
            val bob = signedIn(plan, planTask("k"), email = "bob@example.test")

            postActions(
                alice.token,
                answer("c1", DAY_FEELING, null, D, LIGHTER),
                answer("c2", KEEPS_SLIDING, "k", D, KEEP),
            )
            postActions(bob.token, answer("c1", DAY_FEELING, null, D, HEAVIER)).results() shouldContainExactly
                listOf(applied("c1"))

            checkInsOf(alice.token) shouldContainExactlyInAnyOrder
                listOf(CheckInDto(DAY_FEELING, null, D, LIGHTER), CheckInDto(KEEPS_SLIDING, "k", D, KEEP))
            checkInsOf(bob.token) shouldContainExactly listOf(CheckInDto(DAY_FEELING, null, D, HEAVIER))
        }

    // ---- Answering does not change the plan ----

    @Test
    fun `AC-17 answering the appointment question leaves tasks occurrences and moves as they were`() =
        withServer {
            val alice = morningAfterMissedAppointment()
            val before = snapshot(alice.token).feed

            postActions(alice.token, answer("c1", APPOINTMENT, "appt", D, YES)).results() shouldContainExactly
                listOf(applied("c1"))

            val after = snapshot(alice.token).feed
            after.tasks shouldBe before.tasks
            after.occurrences shouldBe before.occurrences
            after.moves shouldBe before.moves
            after.settings shouldBe before.settings
            occurrence(alice.id, "appt", D).status shouldBe OccurrenceStatus.MISSED
        }

    @Test
    fun `AC-17 a yes sent with MarkDone marks the missed appointment done late and keeps the answer`() =
        withServer {
            val alice = morningAfterMissedAppointment()

            postActions(
                alice.token,
                answer("c1", APPOINTMENT, "appt", D, YES),
                Action.MarkDone("c2", "appt", D),
            ).results() shouldContainExactly listOf(applied("c1"), applied("c2"))

            occurrence(alice.id, "appt", D).status shouldBe OccurrenceStatus.DONE
            checkInsOf(alice.token) shouldContainExactly listOf(CheckInDto(APPOINTMENT, "appt", D, YES))
        }

    @Test
    fun `AC-17 a no sent with AddTask for a follow-up task adds it and keeps the answer`() =
        withServer {
            val alice = morningAfterMissedAppointment()
            val followUp = planTask("follow-up", date = day(1), title = "Ny tid: Task appt")

            postActions(
                alice.token,
                answer("c1", APPOINTMENT, "appt", D, NO),
                Action.AddTask("c2", followUp),
            ).results() shouldContainExactly listOf(applied("c1"), applied("c2"))

            snapshot(alice.token).feed.tasks.map { it.id } shouldContainExactlyInAnyOrder
                listOf("appt", "m", "follow-up")
            checkInsOf(alice.token) shouldContainExactly listOf(CheckInDto(APPOINTMENT, "appt", D, NO))
        }

    @Test
    fun `AC-18 letting a sliding task go with MarkSkipped skips it and keeps the answer`() =
        withServer {
            val alice = signedIn(plan, planTask("k"))

            postActions(
                alice.token,
                answer("c1", KEEPS_SLIDING, "k", D, LET_GO),
                Action.MarkSkipped("c2", "k", D),
            ).results() shouldContainExactly listOf(applied("c1"), applied("c2"))

            occurrence(alice.id, "k", D).status shouldBe OccurrenceStatus.SKIPPED
            checkInsOf(alice.token) shouldContainExactly listOf(CheckInDto(KEEPS_SLIDING, "k", D, LET_GO))
        }

    @Test
    fun `AC-18 keeping a sliding task leaves it where it is`() =
        withServer {
            val alice = signedIn(plan, planTask("k"))
            val before = occurrence(alice.id, "k", D)

            postActions(alice.token, answer("c1", KEEPS_SLIDING, "k", D, KEEP)).results() shouldContainExactly
                listOf(applied("c1"))

            occurrence(alice.id, "k", D) shouldBe before
        }

    // ---- Refused ----

    @Test
    fun `AC-17 an answer about a task the account does not have is rejected and stores nothing`() =
        withServer {
            val alice = signedIn(plan, planTask("a"))

            postActions(
                alice.token,
                answer("c1", APPOINTMENT, "no-such-task", D, YES),
                answer("c2", KEEPS_SLIDING, "no-such-task", D, null),
            ).results() shouldContainExactly
                listOf(rejected("c1", RejectReason.TASK_NOT_FOUND), rejected("c2", RejectReason.TASK_NOT_FOUND))

            checkInsOf(alice.token).shouldBeEmpty()
        }

    @Test
    fun `AC-17 an answer about another account's task is rejected and stores nothing`() =
        withServer {
            val alice = signedIn(plan)
            signedIn(plan, planTask("bobs"), email = "bob@example.test")

            postActions(alice.token, answer("c1", KEEPS_SLIDING, "bobs", D, KEEP)).results() shouldContainExactly
                listOf(rejected("c1", RejectReason.TASK_NOT_FOUND))

            checkInsOf(alice.token).shouldBeEmpty()
        }

    @Test
    fun `AC-17 an answer that does not belong to its kind of question gets 400 invalid_actions`() =
        withServer {
            val alice = signedIn(plan, planTask("a"))
            val wrong =
                listOf(
                    "appointment answered keep" to answer("c1", APPOINTMENT, "a", D, KEEP),
                    "appointment answered lighter" to answer("c1", APPOINTMENT, "a", D, LIGHTER),
                    "keeps sliding answered yes" to answer("c1", KEEPS_SLIDING, "a", D, YES),
                    "keeps sliding answered heavier" to answer("c1", KEEPS_SLIDING, "a", D, HEAVIER),
                    "day feeling answered no" to answer("c1", DAY_FEELING, null, D, NO),
                    "day feeling answered smaller" to answer("c1", DAY_FEELING, null, D, SMALLER),
                )

            wrong.forEach { (name, action) ->
                withClue(name) { refused(alice.token, actionJson(action)) }
            }
            checkInsOf(alice.token).shouldBeEmpty()
        }

    @Test
    fun `AC-17 an answer whose task does not fit its kind of question gets 400 invalid_actions`() =
        withServer {
            val alice = signedIn(plan, planTask("a"))
            val wrong =
                listOf(
                    "appointment without a task" to answer("c1", APPOINTMENT, null, D, YES),
                    "keeps sliding without a task" to answer("c1", KEEPS_SLIDING, null, D, KEEP),
                    "dismissed appointment without a task" to answer("c1", APPOINTMENT, null, D, null),
                    "day feeling with a task" to answer("c1", DAY_FEELING, "a", D, LIGHTER),
                    "dismissed day feeling with a task" to answer("c1", DAY_FEELING, "a", D, null),
                )

            wrong.forEach { (name, action) ->
                withClue(name) { refused(alice.token, actionJson(action)) }
            }
            checkInsOf(alice.token).shouldBeEmpty()
        }

    @Test
    fun `AC-17 an answer that cannot be read gets 400 invalid_actions`() =
        withServer {
            val alice = signedIn(plan, planTask("a"))
            val valid = actionJson(answer("c1", APPOINTMENT, "a", D, YES))
            val bad =
                listOf(
                    "unknown kind" to valid.with("kind", JsonPrimitive("MOOD")),
                    "unknown answer" to valid.with("answer", JsonPrimitive("MAYBE")),
                    "no kind" to JsonObject(valid - "kind"),
                    "kind is null" to valid.with("kind", JsonNull),
                    "no date" to JsonObject(valid - "date"),
                    "date that is not a date" to valid.with("date", JsonPrimitive("2026-13-40")),
                    "task id not a string" to valid.with("taskId", JsonPrimitive(true)),
                )

            bad.forEach { (name, action) ->
                withClue(name) { refused(alice.token, action) }
            }
            checkInsOf(alice.token).shouldBeEmpty()
        }

    @Test
    fun `AC-20 a batch with a refused answer applies none of its other actions`() =
        withServer {
            val alice = signedIn(plan, planTask("a"))
            val good = actionJson(answer("c1", DAY_FEELING, null, D, LIGHTER))
            val goodDone = actionJson(Action.MarkDone("c2", "a", D))
            val bad = actionJson(answer("c3", DAY_FEELING, null, day(1), YES))

            val response = postActionsBody(alice.token, batchJson(listOf(good, goodDone, bad)))

            response.status shouldBe HttpStatusCode.BadRequest
            checkInsOf(alice.token).shouldBeEmpty()
            occurrence(alice.id, "a", D).status shouldBe OccurrenceStatus.PLANNED
        }

    @Test
    fun `AC-20 a refused answer uses up no action id`() =
        withServer {
            val alice = signedIn(plan)
            refused(alice.token, actionJson(answer("c1", DAY_FEELING, null, D, KEEP)))

            postActions(alice.token, answer("c1", DAY_FEELING, null, D, HEAVIER)).results() shouldContainExactly
                listOf(applied("c1"))

            checkInsOf(alice.token) shouldContainExactly listOf(CheckInDto(DAY_FEELING, null, D, HEAVIER))
        }

    private suspend fun ApplicationTestBuilder.refused(
        token: String,
        action: JsonObject,
    ) {
        val response = postActionsBody(token, batchJson(listOf(action)))
        response.status shouldBe HttpStatusCode.BadRequest
        response.json() shouldBe invalidActions
    }

    private val invalidActions = buildJsonObject { put("result", "invalid_actions") }
}
