package app.stow.server.routes

import app.stow.api.Action
import app.stow.api.ActionResult
import app.stow.api.DayLimitDto
import app.stow.api.PlanSettingsDto
import app.stow.api.RejectReason.NOT_APPLICABLE
import app.stow.api.RejectReason.TASK_NOT_FOUND
import app.stow.api.TimeRangeDto
import app.stow.api.TimesOfDayDto
import app.stow.server.config.ServerConfig
import app.stow.server.db.Migrations
import app.stow.server.module
import app.stow.server.testing.ActionTestSupport.accountIdOf
import app.stow.server.testing.ActionTestSupport.actionJson
import app.stow.server.testing.ActionTestSupport.add
import app.stow.server.testing.ActionTestSupport.applied
import app.stow.server.testing.ActionTestSupport.batchJson
import app.stow.server.testing.ActionTestSupport.batchOf
import app.stow.server.testing.ActionTestSupport.delete
import app.stow.server.testing.ActionTestSupport.edit
import app.stow.server.testing.ActionTestSupport.fullTask
import app.stow.server.testing.ActionTestSupport.fullTaskEdited
import app.stow.server.testing.ActionTestSupport.postActions
import app.stow.server.testing.ActionTestSupport.postActionsBody
import app.stow.server.testing.ActionTestSupport.rejected
import app.stow.server.testing.ActionTestSupport.results
import app.stow.server.testing.ActionTestSupport.task
import app.stow.server.testing.ActionTestSupport.tasks
import app.stow.server.testing.ActionTestSupport.with
import app.stow.server.testing.FakeMailer
import app.stow.server.testing.LogCapture
import app.stow.server.testing.MutableClock
import app.stow.server.testing.SessionTestSupport
import app.stow.server.testing.SessionTestSupport.json
import app.stow.server.testing.SessionTestSupport.signIn
import app.stow.server.testing.TestDatabase
import app.stow.server.testing.TestEnv
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.config.MapApplicationConfig
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.BeforeAll
import org.slf4j.LoggerFactory
import java.time.Instant
import kotlin.test.BeforeTest
import kotlin.test.Test

/**
 * T-6 (AC-13, AC-14, AC-16 and the task actions of AC-15; ADR-0007, design
 * §8.5, §8.6): the action endpoint and adding, editing and deleting tasks.
 *
 * Contract assumed here (for the implementer):
 * - `POST /api/actions`, inside `authenticate(SESSION_AUTH)` (401 without a
 *   session, as every `/api` route). The body is a JSON object
 *   `{"actions": [<Action>, ...]}`, each action in the shared `StowJson`
 *   format (`"type"` names the subclass). Other keys are ignored.
 * - The answer is `200` JSON `{"results": [<ActionResult>, ...]}`: one result
 *   per action, in the order sent, each with the action's `clientActionId`.
 *   An empty list gets an empty list.
 * - Actions are applied one after another in the order sent; a rejected
 *   action changes nothing and the ones after it are still applied (AC-16).
 * - Idempotency (AC-14): the first result for an `(account, clientActionId)`
 *   is stored. Any later action with that id, in the same batch or a later
 *   request, whatever its content, gets that same result and is not applied
 *   again. Ids are per account: another account's ids do not count.
 * - Validation happens before anything is applied. The whole request gets
 *   `400 {"result":"invalid_actions"}` (exactly that body, never task text,
 *   never a 500), nothing is applied and no action id is used up, when: the
 *   body is not JSON or not that object; `actions` is missing or not a list;
 *   an action has an unknown `type`, misses a field or has a value its class
 *   refuses (`PostponeReminder` minutes 20, `UndoMoves` with no ids); a
 *   `clientActionId` is blank or over 64 characters; the task of an
 *   `AddTask` or `EditTask` has a blank id, an id over 64 characters, or a
 *   field `TaskDto.toDomain()` refuses (energy 4, blank title).
 * - Limits: at most 500 actions and 1 MiB (1,048,576 bytes) of body per
 *   request, read with a bounded read. Over either gets
 *   `413 {"result":"too_large"}` and nothing is applied.
 * - `AddTask` stores the task under the account with the id the client chose
 *   (1 to 64 characters). An id the account already has gets
 *   `Rejected(NOT_APPLICABLE)` and leaves the stored task as it was.
 * - `EditTask` replaces every field of the account's task with `task.id`;
 *   `DeleteTask` removes it and its occurrences. A task id the account does
 *   not have (missing, deleted, or another account's) gets
 *   `Rejected(TASK_NOT_FOUND)`; another account's task is never touched.
 * - `app.stow.server.store.TaskStore(database: Database)` with
 *   `fun get(accountId: Long, taskId: String): TaskDto?` reads one task of one
 *   account, exactly as it was sent (tests use it to check round trips).
 * - The other AC-15 actions (T-7) are accepted by the endpoint: a batch of
 *   them gets `200` with one result each. What they do is pinned in T-7.
 * - No task title or note is ever logged, also for rejected and refused
 *   requests (design §8.5, §8.6).
 *
 * Every test starts from an empty, migrated database.
 */
class ActionsRouteTest {
    companion object {
        /** Starts the test database before any test runs (see `AuthLinkRouteTest`). */
        @BeforeAll
        @JvmStatic
        fun startTestDatabase() {
            TestDatabase.target
        }

        private const val MAX_ACTIONS = 500
        private const val MAX_BODY_BYTES = 1_048_576
        private const val MAX_ID_LENGTH = 64
    }

    private val clock = MutableClock(Instant.parse("2026-12-15T08:00:00Z"))

    @BeforeTest
    fun freshDatabase() {
        TestDatabase.dropAllTables()
        Migrations.migrate(TestDatabase.dataSource())
    }

    private fun withServer(block: suspend ApplicationTestBuilder.() -> Unit) =
        testApplication {
            environment { config = MapApplicationConfig() }
            application { module(ServerConfig.fromEnv(TestEnv.forTestDatabase()), clock, FakeMailer()) }
            block()
        }

    private fun taskCount(accountId: Long): Int = SessionTestSupport.count("tasks", "account_id = ?", accountId)

    private val invalidActions = buildJsonObject { put("result", "invalid_actions") }
    private val tooLarge = buildJsonObject { put("result", "too_large") }

    // ---- AC-14: the endpoint, results and order ----

    @Test
    fun `AC-14 a batch gets one result per action in the order sent`() =
        withServer {
            val token = signIn("alice@example.test", clock)

            val response =
                postActions(
                    token,
                    delete("c1", "missing"),
                    add("c2", task("t1")),
                    edit("c3", task("other-missing")),
                    add("c4", task("t2")),
                )

            response.status shouldBe HttpStatusCode.OK
            response.results() shouldContainExactly
                listOf(rejected("c1", TASK_NOT_FOUND), applied("c2"), rejected("c3", TASK_NOT_FOUND), applied("c4"))
        }

    @Test
    fun `AC-14 the answer is a JSON object holding only the results`() =
        withServer {
            val token = signIn("alice@example.test", clock)

            val response = postActions(token, add("c1", task("t1")))

            response.contentType()?.withoutParameters() shouldBe ContentType.Application.Json
            response.json().keys shouldBe setOf("results")
        }

    @Test
    fun `AC-14 an empty batch gets an empty list of results`() =
        withServer {
            val token = signIn("alice@example.test", clock)

            val response = postActions(token)

            response.status shouldBe HttpStatusCode.OK
            response.results() shouldBe emptyList()
        }

    @Test
    fun `AC-14 actions are applied in order so a task added in a batch can be edited later in it`() =
        withServer {
            val token = signIn("alice@example.test", clock)

            val response = postActions(token, add("c1", fullTask("t1")), edit("c2", fullTaskEdited("t1")))

            response.results() shouldContainExactly listOf(applied("c1"), applied("c2"))
            tasks.get(accountIdOf("alice@example.test"), "t1") shouldBe fullTaskEdited("t1")
        }

    @Test
    fun `AC-14 a batch of 500 actions is applied`() =
        withServer {
            val token = signIn("alice@example.test", clock)
            val actions = (0 until MAX_ACTIONS).map { add("c$it", task("t$it")) }

            val response = postActions(token, *actions.toTypedArray())

            response.status shouldBe HttpStatusCode.OK
            response.results() shouldContainExactly (0 until MAX_ACTIONS).map { applied("c$it") }
            taskCount(accountIdOf("alice@example.test")) shouldBe MAX_ACTIONS
        }

    @Test
    fun `AC-14 a batch of more than 500 actions gets 413 and nothing is applied`() =
        withServer {
            val token = signIn("alice@example.test", clock)
            val actions = (0..MAX_ACTIONS).map { add("c$it", task("t$it")) }

            val response = postActions(token, *actions.toTypedArray())

            response.status shouldBe HttpStatusCode.PayloadTooLarge
            response.json() shouldBe tooLarge
            taskCount(accountIdOf("alice@example.test")) shouldBe 0
        }

    @Test
    fun `AC-14 a body over 1 MiB gets 413 and nothing is applied`() =
        withServer {
            val token = signIn("alice@example.test", clock)
            val body = batchOf(listOf(add("c1", task("t1", note = "x".repeat(MAX_BODY_BYTES)))))

            val response = postActionsBody(token, body)

            response.status shouldBe HttpStatusCode.PayloadTooLarge
            response.json() shouldBe tooLarge
            taskCount(accountIdOf("alice@example.test")) shouldBe 0
        }

    // ---- AC-14: idempotency by client action id ----

    @Test
    fun `AC-14 sending an AddTask again in a later request gives the same result and adds no second task`() =
        withServer {
            val token = signIn("alice@example.test", clock)

            postActions(token, add("c1", task("t1"))).results() shouldContainExactly listOf(applied("c1"))
            postActions(token, add("c1", task("t1"))).results() shouldContainExactly listOf(applied("c1"))

            taskCount(accountIdOf("alice@example.test")) shouldBe 1
        }

    @Test
    fun `AC-14 an action repeated in the same batch gets the same result and is applied once`() =
        withServer {
            val token = signIn("alice@example.test", clock)

            val response = postActions(token, add("c1", task("t1")), add("c1", task("t1")))

            response.results() shouldContainExactly listOf(applied("c1"), applied("c1"))
            taskCount(accountIdOf("alice@example.test")) shouldBe 1
        }

    @Test
    fun `AC-14 a repeated edit does not overwrite a newer edit`() =
        withServer {
            val token = signIn("alice@example.test", clock)
            postActions(token, add("c1", task("t1", title = "First")), edit("c2", task("t1", title = "Second")))
            postActions(token, edit("c3", task("t1", title = "Third")))

            val response = postActions(token, edit("c2", task("t1", title = "Second")))

            response.results() shouldContainExactly listOf(applied("c2"))
            tasks.get(accountIdOf("alice@example.test"), "t1")?.title shouldBe "Third"
        }

    @Test
    fun `AC-14 a repeated rejected action stays rejected with the same reason even when it would apply now`() =
        withServer {
            val token = signIn("alice@example.test", clock)
            postActions(token, delete("c1", "t1")).results() shouldContainExactly
                listOf(rejected("c1", TASK_NOT_FOUND))
            postActions(token, add("c2", task("t1")))

            val response = postActions(token, delete("c1", "t1"))

            response.results() shouldContainExactly listOf(rejected("c1", TASK_NOT_FOUND))
            tasks.get(accountIdOf("alice@example.test"), "t1") shouldBe task("t1")
        }

    @Test
    fun `AC-14 a used action id with different content gets the stored result and changes nothing`() =
        withServer {
            val token = signIn("alice@example.test", clock)
            postActions(token, add("c1", task("t1")))

            val response = postActions(token, add("c1", task("t2")), delete("c1", "t1"))

            response.results() shouldContainExactly listOf(applied("c1"), applied("c1"))
            val alice = accountIdOf("alice@example.test")
            tasks.get(alice, "t2").shouldBeNull()
            tasks.get(alice, "t1") shouldBe task("t1")
        }

    @Test
    fun `AC-14 the same action id from another account is applied for that account`() =
        withServer {
            val alice = signIn("alice@example.test", clock)
            val bob = signIn("bob@example.test", clock)
            postActions(alice, add("c1", task("alice-task")))

            val response = postActions(bob, add("c1", task("bob-task")))

            response.results() shouldContainExactly listOf(applied("c1"))
            tasks.get(accountIdOf("bob@example.test"), "bob-task") shouldBe task("bob-task")
            tasks.get(accountIdOf("alice@example.test"), "bob-task").shouldBeNull()
        }

    @Test
    fun `AC-14 a client action id of 64 characters is accepted`() =
        withServer {
            val token = signIn("alice@example.test", clock)
            val id = "c".repeat(MAX_ID_LENGTH)

            postActions(token, add(id, task("t1"))).results() shouldContainExactly listOf(applied(id))
            postActions(token, add(id, task("t1"))).results() shouldContainExactly listOf(applied(id))
            taskCount(accountIdOf("alice@example.test")) shouldBe 1
        }

    // ---- AC-14: refused requests ----

    @Test
    fun `AC-14 a malformed request gets 400 invalid_actions, never a 500, and nothing is applied`() =
        withServer {
            val token = signIn("alice@example.test", clock)
            malformedBodies().forEach { (name, body) ->
                withClue(name) {
                    val response = postActionsBody(token, body)
                    response.status shouldBe HttpStatusCode.BadRequest
                    response.json() shouldBe invalidActions
                }
            }
            val alice = accountIdOf("alice@example.test")
            taskCount(alice) shouldBe 0

            postActions(token, add("c1", task("t1"))).results() shouldContainExactly listOf(applied("c1"))
            tasks.get(alice, "t1") shouldBe task("t1")
        }

    /** Request bodies that must get 400; each list starts with a valid `AddTask c1 t1` where it can. */
    private fun malformedBodies(): List<Pair<String, String>> {
        val valid = actionJson(add("c1", task("t1")))
        val postpone = actionJson(Action.PostponeReminder("c2", "t1", LocalDate(2026, 12, 16), 15))
        val undo = actionJson(Action.UndoMoves("c2", listOf(1L)))
        val unknown = buildJsonObject { put("type", "fly_to_the_moon") }.with("clientActionId", JsonPrimitive("c2"))
        val noId = JsonObject(actionJson(add("c2", task("t2"))) - "clientActionId")
        val noTask = JsonObject(actionJson(add("c2", task("t2"))) - "task")
        val single = { action: Action -> batchJson(listOf(valid, actionJson(action))) }
        return listOf(
            "not JSON" to "this is not json",
            "empty body" to "",
            "cut-off JSON" to batchJson(listOf(valid)).dropLast(3),
            "a bare list" to "[" + valid + "]",
            "no actions key" to "{}",
            "actions null" to """{"actions": null}""",
            "actions not a list" to """{"actions": {}}""",
            "an action that is not an object" to batchJson(listOf(valid, JsonPrimitive(42))),
            "unknown action type" to batchJson(listOf(valid, unknown)),
            "postpone by 20 minutes" to batchJson(listOf(valid, postpone.with("minutes", JsonPrimitive(20)))),
            "undo with no moves" to batchJson(listOf(valid, undo.with("moveIds", JsonArray(emptyList())))),
            "no client action id" to batchJson(listOf(valid, noId)),
            "client action id null" to batchJson(listOf(valid, noId.with("clientActionId", JsonNull))),
            "add without task" to batchJson(listOf(valid, noTask)),
            "blank client action id" to single(add(" ", task("t2"))),
            "empty client action id" to single(add("", task("t2"))),
            "client action id of 65" to single(add("c".repeat(MAX_ID_LENGTH + 1), task("t2"))),
            "energy 4" to single(add("c2", task("t2", energy = 4))),
            "energy 0" to single(add("c2", task("t2", energy = 0))),
            "blank title" to single(add("c2", task("t2", title = "  "))),
            "edit with energy 4" to single(edit("c2", task("t1", energy = 4))),
            "empty task id" to single(add("c2", task(""))),
            "blank task id" to single(add("c2", task("   "))),
            "task id of 65" to single(add("c2", task("t".repeat(MAX_ID_LENGTH + 1)))),
        )
    }

    // ---- AC-15: add, edit and delete a task ----

    @Test
    fun `AC-15 AddTask stores every field of the task`() =
        withServer {
            val token = signIn("alice@example.test", clock)

            postActions(token, add("c1", fullTask("t1"))).results() shouldContainExactly listOf(applied("c1"))

            tasks.get(accountIdOf("alice@example.test"), "t1") shouldBe fullTask("t1")
        }

    @Test
    fun `AC-15 the client chooses the task id, up to 64 characters`() =
        withServer {
            val token = signIn("alice@example.test", clock)
            val id = "9f1c2d3e-uuid-like-" + "x".repeat(MAX_ID_LENGTH - 19)

            postActions(token, add("c1", task(id))).results() shouldContainExactly listOf(applied("c1"))

            tasks.get(accountIdOf("alice@example.test"), id) shouldBe task(id)
        }

    @Test
    fun `AC-15 AddTask with an id the account already has is rejected and keeps the stored task`() =
        withServer {
            val token = signIn("alice@example.test", clock)
            postActions(token, add("c1", task("t1", title = "Original")))

            val response = postActions(token, add("c2", task("t1", title = "Replacement")), add("c3", task("t2")))

            response.results() shouldContainExactly listOf(rejected("c2", NOT_APPLICABLE), applied("c3"))
            val alice = accountIdOf("alice@example.test")
            tasks.get(alice, "t1") shouldBe task("t1", title = "Original")
            taskCount(alice) shouldBe 2
        }

    @Test
    fun `AC-15 EditTask replaces every field of the task`() =
        withServer {
            val token = signIn("alice@example.test", clock)
            postActions(token, add("c1", fullTask("t1")))

            postActions(token, edit("c2", fullTaskEdited("t1"))).results() shouldContainExactly listOf(applied("c2"))

            tasks.get(accountIdOf("alice@example.test"), "t1") shouldBe fullTaskEdited("t1")
        }

    @Test
    fun `AC-15 EditTask changes only the task it names`() =
        withServer {
            val token = signIn("alice@example.test", clock)
            postActions(token, add("c1", task("t1")), add("c2", task("t2")))

            postActions(token, edit("c3", task("t1", title = "Changed")))

            val alice = accountIdOf("alice@example.test")
            tasks.get(alice, "t1") shouldBe task("t1", title = "Changed")
            tasks.get(alice, "t2") shouldBe task("t2")
        }

    @Test
    fun `AC-15 DeleteTask removes the task and its occurrences`() =
        withServer {
            val token = signIn("alice@example.test", clock)
            postActions(token, add("c1", task("t1")), add("c2", task("t2")))
            val alice = accountIdOf("alice@example.test")
            insertOccurrence(alice, "t1")
            insertOccurrence(alice, "t2")

            postActions(token, delete("c3", "t1")).results() shouldContainExactly listOf(applied("c3"))

            tasks.get(alice, "t1").shouldBeNull()
            tasks.get(alice, "t2") shouldBe task("t2")
            SessionTestSupport.count("occurrences", "account_id = ? AND task_id = ?", alice, "t1") shouldBe 0
            SessionTestSupport.count("occurrences", "account_id = ? AND task_id = ?", alice, "t2") shouldBe 1
        }

    /** An occurrence row as the planner (T-7) would store it; T-6 has no other way to make one. */
    private fun insertOccurrence(
        accountId: Long,
        taskId: String,
    ) {
        TestDatabase.connect().use { connection ->
            connection
                .prepareStatement(
                    "INSERT INTO occurrences (account_id, id, task_id, repeat_date, planned_date, planned_time, " +
                        "status, move_count, hand_placed, waiting_since, not_moved, postponed_to, updated_at) " +
                        "VALUES (?, ?, ?, '2026-12-16', '2026-12-16', NULL, 'PLANNED', 0, FALSE, NULL, FALSE, " +
                        "NULL, '2026-12-15 08:00:00')",
                ).use { statement ->
                    statement.setLong(1, accountId)
                    statement.setString(2, "$taskId-2026-12-16")
                    statement.setString(3, taskId)
                    statement.executeUpdate()
                }
        }
    }

    @Test
    fun `AC-15 the other task actions are accepted by the endpoint with one result each`() =
        withServer {
            val token = signIn("alice@example.test", clock)
            val day = LocalDate(2026, 12, 16)
            val actions =
                listOf(
                    Action.MarkDone("d1", "t1", day),
                    Action.MarkSkipped("d2", "t1", day),
                    Action.PostponeReminder("d3", "t1", day, 30),
                    Action.MoveByHand("d4", "t1", day, LocalDate(2026, 12, 18), LocalTime(10, 0)),
                    Action.Unanchor("d5", "t1"),
                    Action.PushRestOfToday("d6", day),
                    Action.UndoMoves("d7", listOf(1L)),
                    Action.ReplanExpired("d8", "t1", day),
                    Action.UpdatePlanSettings("d9", planSettings()),
                )

            val response = postActions(token, *actions.toTypedArray())

            response.status shouldBe HttpStatusCode.OK
            response.results().map(ActionResult::clientActionId) shouldContainExactly actions.map { it.clientActionId }
        }

    private fun planSettings(): PlanSettingsDto {
        val waking = TimeRangeDto(LocalTime(7, 0), LocalTime(22, 0))
        return PlanSettingsDto(
            timeZone = "Europe/Copenhagen",
            gracePeriodMinutes = 30,
            wakingHours = DayOfWeek.entries.associateWith { waking },
            lookAheadDays = 14,
            autoMove = true,
            cancelNearNextRepeatDays = 1,
            askAfterMoves = 3,
            lateMarkingDays = 7,
            timesOfDay =
                TimesOfDayDto(
                    morning = TimeRangeDto(LocalTime(7, 0), LocalTime(12, 0)),
                    afternoon = TimeRangeDto(LocalTime(12, 0), LocalTime(17, 0)),
                    evening = TimeRangeDto(LocalTime(17, 0), LocalTime(22, 0)),
                ),
            dayLimits = DayOfWeek.entries.associateWith { DayLimitDto(energy = 8, tasks = 6) },
            busy = emptyList(),
        )
    }

    // ---- AC-16: actions that no longer apply ----

    @Test
    fun `AC-16 an edit after the task was deleted in the same batch is rejected and later actions still apply`() =
        withServer {
            val token = signIn("alice@example.test", clock)
            postActions(token, add("c1", task("t1")))

            val response =
                postActions(
                    token,
                    delete("c2", "t1"),
                    edit("c3", task("t1", title = "Too late")),
                    add("c4", task("t2")),
                )

            response.results() shouldContainExactly
                listOf(applied("c2"), rejected("c3", TASK_NOT_FOUND), applied("c4"))
            val alice = accountIdOf("alice@example.test")
            tasks.get(alice, "t1").shouldBeNull()
            tasks.get(alice, "t2") shouldBe task("t2")
        }

    @Test
    fun `AC-16 editing or deleting a task that does not exist is rejected TASK_NOT_FOUND and changes nothing`() =
        withServer {
            val token = signIn("alice@example.test", clock)
            postActions(token, add("c1", task("t1")))

            val response = postActions(token, edit("c2", task("missing")), delete("c3", "missing"))

            response.results() shouldContainExactly
                listOf(rejected("c2", TASK_NOT_FOUND), rejected("c3", TASK_NOT_FOUND))
            val alice = accountIdOf("alice@example.test")
            tasks.get(alice, "missing").shouldBeNull()
            tasks.get(alice, "t1") shouldBe task("t1")
            taskCount(alice) shouldBe 1
        }

    @Test
    fun `AC-16 deleting a task twice with different action ids rejects the second`() =
        withServer {
            val token = signIn("alice@example.test", clock)
            postActions(token, add("c1", task("t1")))

            val response = postActions(token, delete("c2", "t1"), delete("c3", "t1"))

            response.results() shouldContainExactly listOf(applied("c2"), rejected("c3", TASK_NOT_FOUND))
        }

    // ---- AC-13: only the user's own tasks ----

    @Test
    fun `AC-13 another account's task id is rejected exactly like one that does not exist`() =
        withServer {
            val alice = signIn("alice@example.test", clock)
            val bob = signIn("bob@example.test", clock)
            postActions(alice, add("a1", fullTask("alice-task")))

            val forAlices =
                postActions(bob, edit("b1", task("alice-task", title = "Mallory")), delete("b2", "alice-task"))
            val forMissing = postActions(bob, edit("b3", task("no-such-task")), delete("b4", "no-such-task"))

            forAlices.status shouldBe forMissing.status
            forAlices.results() shouldContainExactly
                listOf(rejected("b1", TASK_NOT_FOUND), rejected("b2", TASK_NOT_FOUND))
            forMissing.results() shouldContainExactly
                listOf(rejected("b3", TASK_NOT_FOUND), rejected("b4", TASK_NOT_FOUND))
            tasks.get(accountIdOf("alice@example.test"), "alice-task") shouldBe fullTask("alice-task")
        }

    @Test
    fun `AC-13 two accounts can use the same task id without touching each other`() =
        withServer {
            val alice = signIn("alice@example.test", clock)
            val bob = signIn("bob@example.test", clock)
            postActions(alice, add("a1", fullTask("shared-id")))

            postActions(bob, add("b1", task("shared-id", title = "Bob's"))).results() shouldContainExactly
                listOf(applied("b1"))
            postActions(bob, edit("b2", task("shared-id", title = "Bob's again")))
            postActions(bob, delete("b3", "shared-id")).results() shouldContainExactly listOf(applied("b3"))

            tasks.get(accountIdOf("alice@example.test"), "shared-id") shouldBe fullTask("shared-id")
            tasks.get(accountIdOf("bob@example.test"), "shared-id").shouldBeNull()
        }

    @Test
    fun `AC-13 sending actions without a session gets 401 and applies nothing`() =
        withServer {
            signIn("alice@example.test", clock)

            val responses =
                listOf(
                    postActions(null, add("c1", task("t1"))),
                    postActions("A".repeat(43), add("c1", task("t1"))),
                )

            responses.map { it.status }.toSet() shouldBe setOf(HttpStatusCode.Unauthorized)
            responses.first().bodyAsText() shouldContain "unauthorized"
            SessionTestSupport.count("tasks") shouldBe 0
            SessionTestSupport.count("applied_actions") shouldBe 0
        }

    // ---- Privacy (design §8.5, §8.6) ----

    @Test
    fun `AC-14 sending actions logs no task title or note, also when rejected or refused`() {
        val title = "Title-Marker-K3"
        val note = "Note-Marker-V8"
        LogCapture().use { logs ->
            withServer {
                val token = signIn("alice@example.test", clock)
                val marked = task("t1", title = title, note = note)
                postActions(token, add("c1", marked), edit("c2", marked.copy(title = "$title-2")))
                postActions(token, add("c3", marked), edit("c4", marked.copy(id = "missing")))
                postActions(token, add("c5", marked.copy(id = "t2", energy = 4)))
                    .bodyAsText() shouldNotContain title
                postActions(token, add("c6", marked.copy(id = "t".repeat(MAX_ID_LENGTH + 1))))
                    .bodyAsText() shouldNotContain title
                postActionsBody(token, batchOf(listOf(add("c7", marked))).dropLast(2)).bodyAsText() shouldNotContain
                    title
                postActions(token, delete("c8", "t1"))
            }
            LoggerFactory.getLogger(ActionsRouteTest::class.java).error("capture-probe-A6")

            val text = logs.text()
            text shouldContain "capture-probe-A6"
            listOf(title, note).forEach { marker -> withClue(marker) { text shouldNotContain marker } }
        }
    }

    @Test
    fun `AC-14 a 400 answer is the same fixed body whatever the request held`() =
        withServer {
            val token = signIn("alice@example.test", clock)

            val answers =
                listOf(
                    postActions(token, add("c1", task("t1", title = "Secret-Title-Z1", energy = 4))),
                    postActionsBody(token, """{"actions": [{"type": "nope", "title": "Secret-Title-Z1"}]}"""),
                    postActionsBody(token, "Secret-Title-Z1"),
                ).map { it.status to it.bodyAsText() }

            answers.map { it.first }.toSet() shouldBe setOf(HttpStatusCode.BadRequest)
            answers.map { it.second }.toSet() shouldHaveSize 1
            answers.first().second shouldNotContain "Secret-Title-Z1"
        }
}
