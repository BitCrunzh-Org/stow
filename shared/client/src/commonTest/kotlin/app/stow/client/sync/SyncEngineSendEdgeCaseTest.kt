package app.stow.client.sync

import app.stow.api.Action
import app.stow.api.ActionResult
import app.stow.api.RejectReason
import app.stow.api.ReminderSettingsDto
import app.stow.api.ViewSettingsDto
import app.stow.client.store.ActionKind
import app.stow.client.store.FeedKind
import app.stow.client.store.LocalStore
import app.stow.client.store.StoreFixtures.MONDAY
import app.stow.client.store.StoreFixtures.TUESDAY
import app.stow.client.store.StoreFixtures.feed
import app.stow.client.store.StoreFixtures.settings
import app.stow.client.store.StoreFixtures.task
import app.stow.client.store.openStore
import app.stow.client.store.storeTest
import app.stow.domain.CheckInAnswer
import app.stow.domain.CheckInAnswer.YES
import app.stow.domain.CheckInKind
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * T-8 sync sending: the edge cases of spec question OQ-14 (issue #91), with
 * the suggested defaults T-8 implements:
 * 1. one action that still gets 413 stays queued; the round stops and is
 *    tried again with the normal backoff (no endless split, no drop, no notice);
 * 2. any other 4xx on `/api/actions` is handled the same way;
 * 3. actions the answer has no result for stay queued and are sent again with
 *    the same id; results for ids that were not sent are ignored;
 * 4. a rejected action without a task still gives exactly one notice, which
 *    carries the action's kind (`Notice.actionKind`, `Notice.taskId == null`);
 * 5. a rejected EditTask is named by the stored (old) title.
 *
 * Required store API (the implementer changes `LocalStore` and `Stow.sq`):
 * - `enum class ActionKind` in `app.stow.client.store` with one entry per
 *   `Action` type: ADD_TASK, EDIT_TASK, DELETE_TASK, MARK_DONE, MARK_SKIPPED,
 *   POSTPONE_REMINDER, MOVE_BY_HAND, UNANCHOR, PUSH_REST_OF_TODAY,
 *   UNDO_MOVES, REPLAN_EXPIRED, UPDATE_PLAN_SETTINGS.
 * - `Notice(id: Long, reason: RejectReason, actionKind: ActionKind, taskId: String?, taskTitle: String?)`.
 * - `LocalStore.addNotice(reason: RejectReason, actionKind: ActionKind, taskId: String?, taskTitle: String?): Long`.
 */
class SyncEngineSendEdgeCaseTest {
    private val placeholder = ""

    private fun edit(
        id: String,
        title: String = "Vasketøj",
    ) = Action.EditTask(placeholder, task(id, title = title))

    private val dentistLater = Action.PostponeReminder(placeholder, "task-dentist", TUESDAY, minutes = 30)

    /** What the user sees of a notice, without its store id. */
    private data class Seen(
        val reason: RejectReason,
        val kind: ActionKind,
        val taskId: String?,
        val taskTitle: String?,
    )

    private suspend fun LocalStore.seen() = notices().map { Seen(it.reason, it.actionKind, it.taskId, it.taskTitle) }

    private fun TestScope.phone(store: LocalStore): Phone {
        val server = FakeActionsServer(testScheduler)
        return Phone(store, server, testScheduler)
    }

    private suspend fun Phone.make(actions: List<Action>): List<String> {
        val made = actions.map { queue.enqueue(it) }
        return made.map { it.clientActionId }
    }

    private suspend fun Phone.storeCopy(vararg titles: Pair<String, String>) {
        val tasks = titles.map { (id, title) -> task(id, title = title) }
        store.applyFeed(feed(cursor = 1, tasks = tasks), FeedKind.SNAPSHOT, SYNC_START)
    }

    // 1. A single action that still gets 413 (OQ-14 #91 default)

    @Test
    fun `AC-14 keeps a single action the server still finds too large and tries it again after the backoff`() =
        storeTest { harness ->
            val phone = phone(harness.openStore())
            val made = phone.make(listOf(edit("task-laundry")))
            phone.server.otherwise = tooLargeWhenHolding(made.single())

            backgroundScope.launch { phone.engine.sendDue() }
            advanceTimeBy(7.seconds)

            assertEquals(listOf(0L, 2_000, 6_000), phone.server.batches.map { it.atMillis }, "backoff, not a loop")
            assertTrue(phone.server.batches.all { it.ids == made }, "the same action with the same id each time")
            assertEquals(made, phone.queuedIds())
            assertEquals(emptyList(), phone.store.notices())
        }

    @Test
    fun `AC-14 stops the round at an action the server finds too large and sends nothing made after it`() =
        storeTest { harness ->
            val phone = phone(harness.openStore())
            val made = phone.make(listOf(edit("task-gym", "Træning"), edit("task-laundry"), dentistLater))
            val (_, tooLarge, after) = made
            phone.server.otherwise = tooLargeWhenHolding(tooLarge)

            backgroundScope.launch { phone.engine.sendDue() }
            runCurrent()

            assertTrue(
                phone.server.batches.none { after in it.ids && tooLarge !in it.ids },
                "an action made after the refused one must not reach the server before it",
            )
            assertEquals(listOf(tooLarge, after), phone.queuedIds())
            assertEquals(emptyList(), phone.store.notices())
        }

    @Test
    fun `AC-14 sends an action the server found too large again with the same id once the server takes it`() =
        storeTest { harness ->
            val phone = phone(harness.openStore())
            val made = phone.make(listOf(edit("task-laundry")))
            phone.server.thenReply(tooLargeWhenHolding(made.single()))

            val outcome = phone.engine.sendDue()

            assertEquals(SendOutcome.NOTHING_DUE, outcome)
            assertEquals(listOf(made, made), phone.server.batches.map { it.ids })
            assertEquals(listOf(0L, 2_000), phone.server.batches.map { it.atMillis })
            assertEquals(emptyList(), phone.queuedIds())
            assertEquals(emptyList(), phone.store.notices())
        }

    // 2. Another 4xx on /api/actions (OQ-14 #91 default)

    @Test
    fun `AC-14 sends the whole batch again with the same ids after the backoff when the server answers 400`() =
        storeTest { harness ->
            val phone = phone(harness.openStore())
            val made = phone.make(listOf(edit("task-laundry"), dentistLater))
            phone.server.thenReply(status(HttpStatusCode.BadRequest, "invalid_actions"))

            val outcome = phone.engine.sendDue()

            assertEquals(SendOutcome.NOTHING_DUE, outcome)
            assertEquals(listOf(made, made), phone.server.batches.map { it.ids }, "a 400 is not split like a 413")
            assertEquals(listOf(0L, 2_000), phone.server.batches.map { it.atMillis })
            assertEquals(emptyList(), phone.queuedIds())
            assertEquals(emptyList(), phone.store.notices())
        }

    @Test
    fun `AC-14 drops nothing and adds no notice while the server keeps answering 400`() =
        storeTest { harness ->
            val phone = phone(harness.openStore())
            val made = phone.make(listOf(edit("task-laundry"), dentistLater))
            phone.server.otherwise = status(HttpStatusCode.BadRequest, "invalid_actions")

            backgroundScope.launch { phone.engine.sendDue() }
            advanceTimeBy(7.seconds)

            assertEquals(listOf(0L, 2_000, 6_000), phone.server.batches.map { it.atMillis }, "backoff, not a loop")
            assertEquals(made, phone.queuedIds())
            assertEquals(emptyList(), phone.store.notices())
            phone.store.pendingActions().forEach { pending ->
                assertTrue(pending.attempts > 0, "the failed tries of ${pending.action.clientActionId} are stored")
            }
        }

    @Test
    fun `AC-14 handles any other 4xx like a 400 and sends the same ids again after the backoff`() =
        storeTest { harness ->
            val phone = phone(harness.openStore())
            val made = phone.make(listOf(edit("task-laundry"), dentistLater))
            phone.server.thenReply(
                status(HttpStatusCode.Conflict, "conflict"),
                status(HttpStatusCode.UnprocessableEntity, "invalid_actions"),
            )

            val outcome = phone.engine.sendDue()

            assertEquals(SendOutcome.NOTHING_DUE, outcome)
            assertEquals(listOf(made, made, made), phone.server.batches.map { it.ids })
            assertEquals(listOf(0L, 2_000, 6_000), phone.server.batches.map { it.atMillis })
            assertEquals(emptyList(), phone.queuedIds())
            assertEquals(emptyList(), phone.store.notices())
        }

    // 3. Fewer results than actions or unmatched ids (OQ-14 #91 default)

    /** Results for [applied] and [rejected] only: the action between them gets none. */
    private fun partly(
        applied: String,
        rejected: String,
    ) = listOf(ActionResult.Applied(applied), ActionResult.Rejected(rejected, RejectReason.TOO_LATE))

    @Test
    fun `AC-16 an action the answer has no result for stays queued without a notice`() =
        storeTest { harness ->
            val phone = phone(harness.openStore())
            val made = phone.make(listOf(edit("task-laundry"), edit("task-gym", "Træning"), dentistLater))
            val (applied, missing, rejected) = made
            phone.server.thenReply(answering { partly(applied, rejected) })
            phone.server.otherwise = connectionLost

            backgroundScope.launch { phone.engine.sendDue() }
            runCurrent()

            assertEquals(listOf(missing), phone.queuedIds())
            assertEquals(listOf("task-dentist"), phone.store.notices().map { it.taskId }, "only the rejected one")
        }

    @Test
    fun `AC-16 an action the answer has no result for is sent again later with the same id`() =
        storeTest { harness ->
            val phone = phone(harness.openStore())
            val made = phone.make(listOf(edit("task-laundry"), edit("task-gym", "Træning"), dentistLater))
            val (applied, missing, rejected) = made
            phone.server.thenReply(answering { partly(applied, rejected) })

            phone.engine.sendDue()
            advanceTimeBy(5.minutes)
            phone.engine.sendDue()

            assertEquals(made + missing, phone.server.sentIds, "only the action without a result is sent again")
            assertEquals(emptyList(), phone.queuedIds())
            assertEquals(1, phone.store.notices().size)
        }

    @Test
    fun `AC-16 a result for an action that was not sent is ignored`() =
        storeTest { harness ->
            val phone = phone(harness.openStore())
            val made = phone.make(listOf(edit("task-laundry"), dentistLater))
            phone.server.otherwise =
                answering { actions ->
                    actions.map { ActionResult.Applied(it.clientActionId) } +
                        ActionResult.Rejected("action-never-sent", RejectReason.ANCHORED)
                }

            val outcome = phone.engine.sendDue()

            assertEquals(SendOutcome.NOTHING_DUE, outcome)
            assertEquals(made, phone.server.sentIds)
            assertEquals(emptyList(), phone.queuedIds())
            assertEquals(emptyList(), phone.store.notices(), "no notice for an action the phone never made")
        }

    // 4. Rejected actions without a task (OQ-14 #91 default)

    @Test
    fun `AC-16 a rejected push of the rest of today becomes one notice of that kind without a task`() =
        storeTest { harness ->
            val phone = phone(harness.openStore())
            val made = phone.make(listOf(Action.PushRestOfToday(placeholder, MONDAY)))
            phone.server.otherwise = rejecting(mapOf(made.single() to RejectReason.NOT_APPLICABLE))

            phone.engine.sendDue()

            assertEquals(
                listOf(Seen(RejectReason.NOT_APPLICABLE, ActionKind.PUSH_REST_OF_TODAY, null, null)),
                phone.store.seen(),
            )
            assertEquals(emptyList(), phone.queuedIds())
        }

    @Test
    fun `AC-16 a rejected undo of moves becomes one notice of that kind without a task`() =
        storeTest { harness ->
            val phone = phone(harness.openStore())
            val made = phone.make(listOf(Action.UndoMoves(placeholder, listOf(1L, 2L))))
            phone.server.otherwise = rejecting(mapOf(made.single() to RejectReason.TASK_NOT_FOUND))

            phone.engine.sendDue()

            assertEquals(
                listOf(Seen(RejectReason.TASK_NOT_FOUND, ActionKind.UNDO_MOVES, null, null)),
                phone.store.seen(),
            )
            assertEquals(emptyList(), phone.queuedIds())
        }

    @Test
    fun `AC-16 a rejected change of plan settings becomes one notice of that kind without a task`() =
        storeTest { harness ->
            val phone = phone(harness.openStore())
            val made = phone.make(listOf(Action.UpdatePlanSettings(placeholder, settings())))
            phone.server.otherwise = rejecting(mapOf(made.single() to RejectReason.NOT_APPLICABLE))

            phone.engine.sendDue()

            assertEquals(
                listOf(Seen(RejectReason.NOT_APPLICABLE, ActionKind.UPDATE_PLAN_SETTINGS, null, null)),
                phone.store.seen(),
            )
            assertEquals(emptyList(), phone.queuedIds())
        }

    @Test
    fun `AC-16 every kind of rejected action becomes exactly one notice that carries its kind`() =
        storeTest { harness ->
            val phone = phone(harness.openStore())
            phone.storeCopy("task-laundry" to "Vasketøj")
            val laundry = "task-laundry"
            val everyKind =
                listOf(
                    Action.AddTask(placeholder, task("task-new", title = "Ring til tandlægen")) to ActionKind.ADD_TASK,
                    edit(laundry, "Vask tøj") to ActionKind.EDIT_TASK,
                    Action.DeleteTask(placeholder, laundry) to ActionKind.DELETE_TASK,
                    Action.MarkDone(placeholder, laundry, MONDAY) to ActionKind.MARK_DONE,
                    Action.UnmarkDone(placeholder, laundry, MONDAY) to ActionKind.UNMARK_DONE,
                    Action.MarkSkipped(placeholder, laundry, MONDAY) to ActionKind.MARK_SKIPPED,
                    Action.PostponeReminder(placeholder, laundry, MONDAY, minutes = 15) to ActionKind.POSTPONE_REMINDER,
                    Action.MoveByHand(placeholder, laundry, MONDAY, TUESDAY, null) to ActionKind.MOVE_BY_HAND,
                    Action.Unanchor(placeholder, laundry) to ActionKind.UNANCHOR,
                    Action.PushRestOfToday(placeholder, MONDAY) to ActionKind.PUSH_REST_OF_TODAY,
                    Action.UndoMoves(placeholder, listOf(7L)) to ActionKind.UNDO_MOVES,
                    Action.ReplanExpired(placeholder, laundry, MONDAY) to ActionKind.REPLAN_EXPIRED,
                    Action.UpdatePlanSettings(placeholder, settings()) to ActionKind.UPDATE_PLAN_SETTINGS,
                    Action.PostponeToAnotherDay(placeholder, laundry, MONDAY) to ActionKind.POSTPONE_TO_ANOTHER_DAY,
                    Action.EditOccurrence(placeholder, laundry, MONDAY, energy = 3) to ActionKind.EDIT_OCCURRENCE,
                    Action.MarkSubtask(placeholder, laundry, MONDAY, "s1", true) to ActionKind.MARK_SUBTASK,
                    Action.UpdateViewSettings(placeholder, ViewSettingsDto()) to ActionKind.UPDATE_VIEW_SETTINGS,
                    // Slice 004 T-4: a task-bound check-in names its task; reminder settings name none.
                    Action.UpdateReminderSettings(placeholder, ReminderSettingsDto()) to
                        ActionKind.UPDATE_REMINDER_SETTINGS,
                    Action.AnswerCheckIn(placeholder, CheckInKind.KEEPS_SLIDING, laundry, MONDAY, CheckInAnswer.KEEP) to
                        ActionKind.ANSWER_CHECK_IN,
                )
            assertEquals(ActionKind.entries.toSet(), everyKind.map { it.second }.toSet(), "one action of every kind")
            val made = phone.make(everyKind.map { it.first })
            advanceTimeBy(UNDO_HOLD + 1.seconds)
            phone.server.otherwise = rejecting(made.associateWith { RejectReason.NOT_APPLICABLE })

            phone.engine.sendDue()

            val taskless =
                setOf(
                    ActionKind.PUSH_REST_OF_TODAY,
                    ActionKind.UNDO_MOVES,
                    ActionKind.UPDATE_PLAN_SETTINGS,
                    ActionKind.UPDATE_VIEW_SETTINGS,
                    ActionKind.UPDATE_REMINDER_SETTINGS,
                )
            val expected =
                everyKind.map { (_, kind) ->
                    when {
                        kind == ActionKind.ADD_TASK -> {
                            Seen(RejectReason.NOT_APPLICABLE, kind, "task-new", "Ring til tandlægen")
                        }

                        kind in taskless -> {
                            Seen(RejectReason.NOT_APPLICABLE, kind, null, null)
                        }

                        else -> {
                            Seen(RejectReason.NOT_APPLICABLE, kind, laundry, "Vasketøj")
                        }
                    }
                }
            assertEquals(expected, phone.store.seen())
            assertEquals(emptyList(), phone.queuedIds())
        }

    // Slice 004 T-4: reminder settings and check-in answers (spec 004 AC-3, AC-20)

    @Test
    fun `AC-3 a rejected change of reminder settings becomes one notice of its own kind without a task`() =
        storeTest { harness ->
            val phone = phone(harness.openStore())
            val made = phone.make(listOf(Action.UpdateReminderSettings(placeholder, ReminderSettingsDto())))
            advanceTimeBy(UNDO_HOLD + 1.seconds)
            phone.server.otherwise = rejecting(mapOf(made.single() to RejectReason.NOT_APPLICABLE))

            phone.engine.sendDue()

            assertEquals(
                listOf(Seen(RejectReason.NOT_APPLICABLE, ActionKind.UPDATE_REMINDER_SETTINGS, null, null)),
                phone.store.seen(),
            )
            assertEquals(emptyList(), phone.queuedIds())
        }

    @Test
    fun `AC-20 a rejected answer about a task names the task by its stored title`() =
        storeTest { harness ->
            val phone = phone(harness.openStore())
            phone.storeCopy("task-dentist" to "Tandlæge")
            val yes = Action.AnswerCheckIn(placeholder, CheckInKind.APPOINTMENT, "task-dentist", MONDAY, YES)
            val made = phone.make(listOf(yes))
            advanceTimeBy(UNDO_HOLD + 1.seconds)
            phone.server.otherwise = rejecting(mapOf(made.single() to RejectReason.TASK_NOT_FOUND))

            phone.engine.sendDue()

            assertEquals(
                listOf(Seen(RejectReason.TASK_NOT_FOUND, ActionKind.ANSWER_CHECK_IN, "task-dentist", "Tandlæge")),
                phone.store.seen(),
            )
        }

    @Test
    fun `AC-20 a rejected end-of-day answer becomes one notice of its own kind without a task`() =
        storeTest { harness ->
            val phone = phone(harness.openStore())
            val dismissed = Action.AnswerCheckIn(placeholder, CheckInKind.DAY_FEELING, null, MONDAY, null)
            val made = phone.make(listOf(dismissed))
            advanceTimeBy(UNDO_HOLD + 1.seconds)
            phone.server.otherwise = rejecting(mapOf(made.single() to RejectReason.NOT_APPLICABLE))

            phone.engine.sendDue()

            assertEquals(
                listOf(Seen(RejectReason.NOT_APPLICABLE, ActionKind.ANSWER_CHECK_IN, null, null)),
                phone.store.seen(),
            )
        }

    // 5. A rejected EditTask (OQ-14 #91 default)

    @Test
    fun `AC-16 a rejected edit is named by the stored title and not the new one`() =
        storeTest { harness ->
            val phone = phone(harness.openStore())
            phone.storeCopy("task-laundry" to "Vasketøj")
            val made = phone.make(listOf(edit("task-laundry", "Vask tøj og håndklæder")))
            phone.server.otherwise = rejecting(mapOf(made.single() to RejectReason.ANCHORED))

            phone.engine.sendDue()

            assertEquals(
                listOf(Seen(RejectReason.ANCHORED, ActionKind.EDIT_TASK, "task-laundry", "Vasketøj")),
                phone.store.seen(),
            )
        }
}
