package app.stow.server.sync

import app.stow.api.Action
import app.stow.api.EntityKind
import app.stow.api.OccurrenceDto
import app.stow.api.RepeatRuleDto
import app.stow.api.TaskDto
import app.stow.api.Tombstone
import app.stow.domain.OccurrenceStatus.DONE
import app.stow.domain.OccurrenceStatus.WAITING
import app.stow.server.testing.ActionTestSupport.add
import app.stow.server.testing.ActionTestSupport.delete
import app.stow.server.testing.ActionTestSupport.edit
import app.stow.server.testing.ActionTestSupport.postActions
import app.stow.server.testing.ActionTestSupport.tasks
import app.stow.server.testing.ChangeFeedTestSupport.Pull
import app.stow.server.testing.ChangeFeedTestSupport.changesSince
import app.stow.server.testing.ChangeFeedTestSupport.isEmpty
import app.stow.server.testing.ChangeFeedTestSupport.snapshot
import app.stow.server.testing.PlanServerTest
import app.stow.server.testing.PlanTestSupport.D
import app.stow.server.testing.PlanTestSupport.at
import app.stow.server.testing.PlanTestSupport.day
import app.stow.server.testing.PlanTestSupport.occurrence
import app.stow.server.testing.PlanTestSupport.planTask
import app.stow.server.testing.PlanTestSupport.plans
import app.stow.server.testing.PlanTestSupport.settings
import app.stow.server.testing.PlanTestSupport.tick
import app.stow.server.testing.PlanTestSupport.time
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainAll
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.comparables.shouldBeGreaterThan
import io.kotest.matchers.comparables.shouldBeGreaterThanOrEqualTo
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import kotlin.test.Test
import kotlin.test.fail

/**
 * T-8 (AC-19; ADR-0007; architecture "How data flows"): the change feed.
 *
 * Scenarios are told in the user's time (Copenhagen, waking hours 08:00 to
 * 22:00, look-ahead 14 days); "D" is Tuesday 15 December 2026, and it is
 * 09:00 on D unless a test says otherwise.
 *
 * Contract assumed here (for the implementer):
 * - `GET /api/changes` and `GET /api/changes?since=<cursor>`, inside
 *   `authenticate(SESSION_AUTH)`: without a valid session `401
 *   {"result":"unauthorized"}`, as every `/api` route.
 * - The answer is `200` JSON: one `app.stow.api.ChangeFeed` in the shared
 *   `StowJson` format. Its `cursor` is opaque to the client: the client only
 *   sends back, as `since`, the value the server wrote.
 * - No `since`: the full plan. `tasks` holds the user's tasks and
 *   `occurrences` the stored occurrences in the look-ahead window, each
 *   exactly as `TaskStore.get` and `PlanStore.occurrences` read them;
 *   `settings` the stored plan settings; `tombstones` is empty. Pulling with
 *   its cursor straight away gives an empty feed.
 * - With `since`: only what changed for this user after the cursor. A task
 *   added or edited comes as its current `TaskDto`; an occurrence changed by
 *   an action or by the re-plan after it comes as its current `OccurrenceDto`;
 *   every move made after the cursor comes as its `MoveDto`, and no older
 *   move; `settings` is the current plan settings when they were changed
 *   after the cursor, else null. A deleted task comes as
 *   `Tombstone(TASK, taskId)` plus `Tombstone(OCCURRENCE, occurrenceId)` for
 *   each of its occurrences, and is in neither `tasks` nor `occurrences`.
 * - Each user's cursor only grows: an answer's cursor is never lower than
 *   the cursor sent, and is higher when anything changed. Pulling twice with
 *   the same cursor, with no change in between, gives the same feed.
 * - The change log has a sequence per account (`change_log.seq`), assigned
 *   in the same transaction as the change, under the account's row lock (or
 *   an equally safe MAX+1), so the numbers of one account have no gaps and a
 *   client never skips a change that commits late. Another account's changes
 *   never show up in a feed and never move this account's cursor.
 * - A `since` that is not a cursor the server gave this account (not a
 *   number, negative, too large, or later than the account's last change)
 *   gets `400 {"result":"invalid_cursor"}`, exactly that body, never a 500.
 * - No task text is logged.
 */
class ChangeFeedTest : PlanServerTest() {
    // ---- AC-19: no cursor gives the full plan ----

    @Test
    fun `AC-19 with no cursor the feed is the full plan for the look-ahead window`() =
        withServer {
            val alice = signedIn(plan, planTask("a"), planTask("b", date = day(3), time = time(10)))

            val feed = snapshot(alice.token).feed

            feed.tasks shouldContainExactlyInAnyOrder listOf(storedTask(alice.id, "a"), storedTask(alice.id, "b"))
            feed.occurrences shouldContainExactlyInAnyOrder plans.occurrences(alice.id)
            feed.occurrences.map { it.taskId }.toSet() shouldBe setOf("a", "b")
            feed.settings shouldBe plan
            feed.tombstones.shouldBeEmpty()
        }

    @Test
    fun `AC-19 nothing is new straight after the full plan`() =
        withServer {
            val alice = signedIn(plan, planTask("a"))
            val first = snapshot(alice.token)

            val next = changesSince(alice.token, first.cursor)

            withClue(next.feed) { next.feed.isEmpty() shouldBe true }
            next.feed.cursor shouldBeGreaterThanOrEqualTo first.feed.cursor
        }

    @Test
    fun `AC-19 the full plan is the same when pulled twice without a change`() =
        withServer {
            val alice = signedIn(plan, planTask("a"), planTask("b", date = day(2)))

            snapshot(alice.token) shouldBe snapshot(alice.token)
        }

    // ---- AC-19: with a cursor, only what changed after it ----

    @Test
    fun `AC-19 a task added after the cursor comes with its occurrence and a higher cursor`() =
        withServer {
            val alice = signedIn(plan, planTask("a"))
            val before = snapshot(alice.token)

            postActions(alice.token, add("c1", planTask("c", date = day(2))))
            val next = changesSince(alice.token, before.cursor)

            next.feed.tasks shouldContainExactly listOf(storedTask(alice.id, "c"))
            next.feed.occurrences shouldContain occurrence(alice.id, "c", day(2))
            next.feed.settings.shouldBeNull()
            next.feed.tombstones.shouldBeEmpty()
            next.feed.cursor shouldBeGreaterThan before.feed.cursor
        }

    @Test
    fun `AC-19 an edited task comes as it is now`() =
        withServer {
            val alice = signedIn(plan, planTask("a"), planTask("b"))
            val before = snapshot(alice.token)

            postActions(alice.token, edit("c1", planTask("a", title = "Ring til lægen", energy = 2)))
            val next = changesSince(alice.token, before.cursor)

            next.feed.tasks shouldContainExactly listOf(storedTask(alice.id, "a"))
            next.feed.tasks
                .single()
                .title shouldBe "Ring til lægen"
        }

    @Test
    fun `AC-19 an occurrence marked done comes with its new status`() =
        withServer {
            val alice = signedIn(plan, planTask("a"), planTask("b"))
            val before = snapshot(alice.token)

            postActions(alice.token, Action.MarkDone("c1", "a", D))
            val next = changesSince(alice.token, before.cursor)

            val done = occurrence(alice.id, "a", D)
            done.status shouldBe DONE
            next.feed.occurrences shouldContain done
            next.feed.tasks.shouldBeEmpty()
            next.feed.tombstones.shouldBeEmpty()
        }

    @Test
    fun `AC-19 occurrences and moves from the re-plan come after the cursor, and no older move`() =
        withServer {
            // Every day is full except D+1, which the Anchored task "a" fills.
            // When D ends (22:30) movable "b" finds no slot and starts waiting.
            val alice = signedIn(waitingPlan, planTask("a", date = day(1), anchored = true), planTask("b"))
            val before = snapshot(alice.token)
            val oldMoves = plans.moves(alice.id)

            clock.setTo(at(D, time(22, 30)))
            tick(alice.token, waitingPlan)
            val next = changesSince(alice.token, before.cursor)

            val waiting = occurrence(alice.id, "b", D)
            waiting.status shouldBe WAITING
            next.feed.occurrences shouldContain waiting
            val newMoves = plans.moves(alice.id) - oldMoves.toSet()
            withClue("precondition: the re-plan stored a move") { newMoves.shouldNotBeEmpty() }
            next.feed.moves shouldContainExactlyInAnyOrder newMoves
        }

    @Test
    fun `AC-19 changed plan settings come as they are now`() =
        withServer {
            val alice = signedIn(plan, planTask("a"))
            val before = snapshot(alice.token)
            val changed = settings(energyPerDay = 12, tasksPerDay = 4)

            postActions(alice.token, Action.UpdatePlanSettings("c1", changed))
            val next = changesSince(alice.token, before.cursor)

            next.feed.settings shouldBe changed
        }

    @Test
    fun `AC-19 a deleted task comes as tombstones for the task and each of its occurrences`() =
        withServer {
            val alice = signedIn(plan, planTask("a", repeat = RepeatRuleDto.Daily), planTask("b"))
            val before = snapshot(alice.token)
            val occurrencesOfA = before.feed.occurrences.filter { it.taskId == "a" }
            withClue("precondition: the full plan holds a's occurrences") { occurrencesOfA.shouldNotBeEmpty() }

            postActions(alice.token, delete("c1", "a"))
            val next = changesSince(alice.token, before.cursor)

            next.feed.tombstones shouldContain Tombstone(EntityKind.TASK, "a")
            next.feed.tombstones shouldContainAll occurrencesOfA.map { Tombstone(EntityKind.OCCURRENCE, it.id) }
            next.feed.tasks.map { it.id } shouldNotContainId "a"
            next.feed.occurrences.map { it.taskId } shouldNotContainId "a"
            next.feed.cursor shouldBeGreaterThan before.feed.cursor
        }

    // ---- AC-19: the cursor only grows, and the same cursor gives the same data ----

    @Test
    fun `AC-19 the cursor grows with every change`() =
        withServer {
            val alice = signedIn(plan, planTask("a"), planTask("b"))
            var last = snapshot(alice.token)
            val changes =
                listOf(
                    add("c1", planTask("c", date = day(2))),
                    Action.MarkDone("c2", "a", D),
                    delete("c3", "b"),
                    Action.UpdatePlanSettings("c4", settings(energyPerDay = 15)),
                )

            changes.forEach { action ->
                postActions(alice.token, action)
                val next = changesSince(alice.token, last.cursor)
                withClue(action.clientActionId) { next.feed.cursor shouldBeGreaterThan last.feed.cursor }
                last = next
            }
        }

    @Test
    fun `AC-19 pulling twice with the same cursor gives the same data`() =
        withServer {
            val alice = signedIn(plan, planTask("a"), planTask("b"))
            val before = snapshot(alice.token)
            postActions(
                alice.token,
                add("c1", planTask("c", date = day(2))),
                Action.MarkDone("c2", "a", D),
                delete("c3", "b"),
                Action.UpdatePlanSettings("c4", settings(energyPerDay = 15)),
            )

            val first = changesSince(alice.token, before.cursor)
            val second = changesSince(alice.token, before.cursor)

            second shouldBe first
        }

    @Test
    fun `AC-19 a client that applies the changes after its cursor has the same plan as a fresh full plan`() =
        withServer {
            val alice = signedIn(plan, planTask("a"), planTask("b"), planTask("d", date = day(4)))
            val start = snapshot(alice.token)
            val oneByOne = ClientCopy(start)
            val steps =
                listOf(
                    add("c1", planTask("c", date = day(2))),
                    edit("c2", planTask("b", title = "Købe ind")),
                    Action.MarkDone("c3", "b", D),
                    delete("c4", "a"),
                    Action.UpdatePlanSettings("c5", settings(energyPerDay = 12)),
                    Action.MoveByHand("c6", "d", day(4), day(5), null),
                )

            steps.forEach { action ->
                postActions(alice.token, action)
                oneByOne.apply(changesSince(alice.token, oneByOne.cursor))
            }
            val atOnce = ClientCopy(start).apply(changesSince(alice.token, start.cursor))
            val fresh = snapshot(alice.token).feed

            listOf("one pull per change" to oneByOne, "one pull at the end" to atOnce).forEach { (name, copy) ->
                withClue(name) {
                    copy.tasks.values shouldContainExactlyInAnyOrder fresh.tasks
                    copy.occurrences.values shouldContainExactlyInAnyOrder fresh.occurrences
                    copy.settings shouldBe fresh.settings
                }
            }
        }

    /** What a client keeps: the full plan, then each feed applied on top. */
    private class ClientCopy(
        start: Pull,
    ) {
        val tasks: MutableMap<String, TaskDto> =
            start.feed.tasks
                .associateBy { it.id }
                .toMutableMap()
        val occurrences: MutableMap<String, OccurrenceDto> =
            start.feed.occurrences
                .associateBy { it.id }
                .toMutableMap()
        var settings = start.feed.settings
        var cursor = start.cursor

        fun apply(pull: Pull): ClientCopy {
            pull.feed.tasks.forEach { tasks[it.id] = it }
            pull.feed.occurrences.forEach { occurrences[it.id] = it }
            pull.feed.settings?.let { settings = it }
            pull.feed.tombstones.forEach { tombstone ->
                when (tombstone.kind) {
                    EntityKind.TASK -> tasks.remove(tombstone.id)
                    EntityKind.OCCURRENCE -> occurrences.remove(tombstone.id)
                    EntityKind.MOVE, EntityKind.SETTINGS -> Unit
                }
            }
            cursor = pull.cursor
            return this
        }
    }

    private fun storedTask(
        accountId: Long,
        taskId: String,
    ): TaskDto = tasks.get(accountId, taskId) ?: fail("No stored task $taskId")

    private infix fun List<String>.shouldNotContainId(id: String) {
        withClue("ids $this") { contains(id) shouldBe false }
    }
}
