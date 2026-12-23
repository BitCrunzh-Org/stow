package app.stow.server.actions

import app.stow.api.ActorDto
import app.stow.api.RejectReason.NOT_APPLICABLE
import app.stow.server.store.SubtaskChange
import app.stow.server.store.SubtaskChange.ADDED
import app.stow.server.store.SubtaskChange.REMOVED
import app.stow.server.store.SubtaskChange.RENAMED
import app.stow.server.store.SubtaskChange.TICKED
import app.stow.server.store.SubtaskChange.UNTICKED
import app.stow.server.store.SubtaskHistoryEntry
import app.stow.server.testing.ActionTestSupport.add
import app.stow.server.testing.ActionTestSupport.applied
import app.stow.server.testing.ActionTestSupport.edit
import app.stow.server.testing.ActionTestSupport.postActions
import app.stow.server.testing.ActionTestSupport.rejected
import app.stow.server.testing.ActionTestSupport.results
import app.stow.server.testing.ActionTestSupport.tasks
import app.stow.server.testing.PlanServerTest
import app.stow.server.testing.PlanTestSupport.D
import app.stow.server.testing.PlanTestSupport.at
import app.stow.server.testing.PlanTestSupport.kotlinInstant
import app.stow.server.testing.PlanTestSupport.planTask
import app.stow.server.testing.PlanTestSupport.time
import app.stow.server.testing.SubtaskTestSupport.mark
import app.stow.server.testing.SubtaskTestSupport.shouldApply
import app.stow.server.testing.SubtaskTestSupport.subtask
import app.stow.server.testing.SubtaskTestSupport.withSubtasks
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import kotlinx.datetime.LocalDate
import kotlin.test.Test

/**
 * Spec 006 T-2, AC-6: every subtask change (added, renamed, removed, ticked,
 * unticked) is a history entry with who made it. Read through
 * `TaskStore.subtaskHistory` (contract on `SubtaskTestSupport`).
 *
 * Helpers have no sessions on the server yet, so every entry here is made by
 * the user (`ActorDto.USER`); entries made by a helper are tested with slice
 * 005's helper sessions.
 *
 * Readings chosen:
 * - `AddTask` with subtasks records one `ADDED` per subtask, in list order.
 * - A reorder alone, or an edit that leaves the list as it was, is not a
 *   subtask change and records nothing.
 * - An action that changes no mark (ticking a ticked subtask) or that is
 *   refused records nothing.
 *
 * "D" is Tuesday 15 December 2026, 09:00 in Copenhagen.
 */
class SubtaskHistoryTest : PlanServerTest() {
    private val laundry = withSubtasks(planTask("laundry"), "Sortere tøj", "Starte maskinen")

    /** What an entry says, without the time it was made. */
    private data class Said(
        val subtaskId: String,
        val change: SubtaskChange,
        val actor: ActorDto,
        val repeatDate: LocalDate?,
    )

    private fun SubtaskHistoryEntry.said(): Said = Said(subtaskId, change, actor, repeatDate)

    private fun historyOf(
        accountId: Long,
        taskId: String,
    ): List<Said> = tasks.subtaskHistory(accountId, taskId).map { it.said() }

    @Test
    fun `AC-6 adding a task with subtasks records each subtask as added by the user`() =
        withServer {
            val alice = signedIn(plan)

            shouldApply(alice.token, add("a1", laundry))

            historyOf(alice.id, "laundry") shouldContainExactly
                listOf(Said("s1", ADDED, ActorDto.USER, null), Said("s2", ADDED, ActorDto.USER, null))
        }

    @Test
    fun `AC-6 an edit records the added, renamed and removed subtasks by the user`() =
        withServer {
            val alice = signedIn(plan, laundry)
            val edited = laundry.copy(subtasks = listOf(subtask(1, "Sortere hvidt"), subtask(3, "Hænge op")))

            shouldApply(alice.token, edit("e1", edited))

            historyOf(alice.id, "laundry").drop(2) shouldContainExactlyInAnyOrder
                listOf(
                    Said("s1", RENAMED, ActorDto.USER, null),
                    Said("s2", REMOVED, ActorDto.USER, null),
                    Said("s3", ADDED, ActorDto.USER, null),
                )
        }

    @Test
    fun `AC-6 ticking and unticking are recorded with the occurrence and the user`() =
        withServer {
            val alice = signedIn(plan, laundry)

            shouldApply(alice.token, mark("m1", "laundry", D, "s2"))
            postActions(alice.token, mark("m2", "laundry", D, "s2", done = false)).results() shouldContainExactly
                listOf(applied("m2"))

            historyOf(alice.id, "laundry").drop(2) shouldContainExactly
                listOf(Said("s2", TICKED, ActorDto.USER, D), Said("s2", UNTICKED, ActorDto.USER, D))
        }

    @Test
    fun `AC-6 a history entry records when the change was made`() =
        withServer {
            val alice = signedIn(plan, laundry)
            clock.setTo(at(D, time(10, 15)))

            shouldApply(alice.token, mark("m1", "laundry", D, "s1"))

            tasks.subtaskHistory(alice.id, "laundry").last().madeAt shouldBe kotlinInstant(at(D, time(10, 15)))
        }

    @Test
    fun `AC-6 an edit that leaves the list as it was or only reorders it records no subtask change`() =
        withServer {
            val alice = signedIn(plan, laundry)
            val before = historyOf(alice.id, "laundry")

            postActions(
                alice.token,
                edit("e1", laundry.copy(title = "Vaske tøj")),
                edit("e2", laundry.copy(subtasks = laundry.subtasks.reversed())),
            ).results() shouldContainExactly listOf(applied("e1"), applied("e2"))

            historyOf(alice.id, "laundry") shouldBe before
        }

    @Test
    fun `AC-6 a refused tick or a tick that changes nothing records nothing`() =
        withServer {
            val alice = signedIn(plan, laundry)
            shouldApply(alice.token, mark("m1", "laundry", D, "s1"))
            val before = historyOf(alice.id, "laundry")

            postActions(
                alice.token,
                mark("m2", "laundry", D, "s1"),
                mark("m3", "laundry", D, "s2", done = false),
                mark("m4", "laundry", D, "s9"),
            ).results() shouldContainExactly listOf(applied("m2"), applied("m3"), rejected("m4", NOT_APPLICABLE))

            historyOf(alice.id, "laundry") shouldBe before
        }

    @Test
    fun `AC-6 a task without subtasks has no subtask history`() =
        withServer {
            val alice = signedIn(plan, planTask("plain"))

            historyOf(alice.id, "plain").shouldBeEmpty()
        }

    @Test
    fun `AC-6 the subtask history is kept per account`() =
        withServer {
            val alice = signedIn(plan, laundry)
            val bob = signedIn(plan, planTask("laundry"), email = "bob@example.test")

            historyOf(alice.id, "laundry") shouldContainExactly
                listOf(Said("s1", ADDED, ActorDto.USER, null), Said("s2", ADDED, ActorDto.USER, null))
            historyOf(bob.id, "laundry").shouldBeEmpty()
        }
}
