package app.stow.server.sync

import app.stow.api.Action
import app.stow.api.OccurrenceOverridesDto
import app.stow.api.RepeatRuleDto
import app.stow.domain.RemindBefore
import app.stow.server.testing.ActionTestSupport.applied
import app.stow.server.testing.ActionTestSupport.edit
import app.stow.server.testing.ActionTestSupport.postActions
import app.stow.server.testing.ActionTestSupport.results
import app.stow.server.testing.ActionTestSupport.tasks
import app.stow.server.testing.ChangeFeedTestSupport.changesSince
import app.stow.server.testing.ChangeFeedTestSupport.snapshot
import app.stow.server.testing.PlanServerTest
import app.stow.server.testing.PlanTestSupport.D
import app.stow.server.testing.PlanTestSupport.occurrence
import app.stow.server.testing.PlanTestSupport.planTask
import app.stow.server.testing.PlanTestSupport.time
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import kotlinx.datetime.DayOfWeek
import kotlin.test.Test

/**
 * Slice 004 T-1 (spec 004 AC-1 "sent in the change feed"; AC-2): the
 * reminder fields travel in the change feed as part of the task
 * (`TaskDto.remindBefore`, `TaskDto.ownReminder`) and of the occurrence
 * (`OccurrenceDto.overrides.ownReminder`), exactly as stored.
 *
 * Contract as on `ChangeFeedTest`; the actions as on `TaskReminderActionsTest`.
 * "D" is Tuesday 15 December 2026, 09:00 in Copenhagen.
 */
class TaskRemindersFeedTest : PlanServerTest() {
    private val quarterToEight = time(7, 45)

    private val bank = planTask("bank", time = time(10)).copy(remindBefore = RemindBefore.MIN_60)
    private val laundry = planTask("laundry").copy(ownReminder = quarterToEight)
    private val weekly = planTask("w", repeat = RepeatRuleDto.Weekdays(listOf(DayOfWeek.TUESDAY)))

    @Test
    fun `AC-1 the full plan carries each task's Remind choice and own reminder`() =
        withServer {
            val alice = signedIn(plan, bank, laundry)

            val feed = snapshot(alice.token).feed

            feed.tasks shouldContainExactlyInAnyOrder listOf(bank, laundry)
            feed.tasks.single { it.id == "bank" }.remindBefore shouldBe RemindBefore.MIN_60
            feed.tasks.single { it.id == "laundry" }.ownReminder shouldBe quarterToEight
        }

    @Test
    fun `AC-1 a task without reminder fields is sent as at the time with no own reminder`() =
        withServer {
            val plain = planTask("plain", time = time(11))
            val alice = signedIn(plan, plain)

            val sent = snapshot(alice.token).feed.tasks.single()

            sent.remindBefore shouldBe RemindBefore.AT_TIME
            sent.ownReminder.shouldBeNull()
        }

    @Test
    fun `AC-1 an edit of the reminder fields comes after the cursor as the edited task`() =
        withServer {
            val alice = signedIn(plan, bank, laundry)
            val before = snapshot(alice.token)
            val editedBank = bank.copy(remindBefore = RemindBefore.MIN_15)
            val editedLaundry = laundry.copy(ownReminder = time(19))

            postActions(alice.token, edit("e1", editedBank), edit("e2", editedLaundry))
                .results() shouldContainExactly listOf(applied("e1"), applied("e2"))
            val next = changesSince(alice.token, before.cursor)

            next.feed.tasks shouldContainExactlyInAnyOrder listOf(editedBank, editedLaundry)
            next.feed.tasks shouldContainExactlyInAnyOrder
                listOf(tasks.get(alice.id, "bank"), tasks.get(alice.id, "laundry"))
        }

    @Test
    fun `AC-2 an own reminder changed for one time comes after the cursor with that occurrence`() =
        withServer {
            val alice = signedIn(plan, weekly)
            val before = snapshot(alice.token)

            val change = Action.EditOccurrence("c1", taskId = "w", repeatDate = D, ownReminder = quarterToEight)
            postActions(alice.token, change).results() shouldContainExactly listOf(applied("c1"))
            val next = changesSince(alice.token, before.cursor)

            next.feed.occurrences shouldContainExactly listOf(occurrence(alice.id, "w", D))
            next.feed.occurrences
                .single()
                .overrides shouldBe OccurrenceOverridesDto(ownReminder = quarterToEight)
            snapshot(alice.token)
                .feed.occurrences
                .single { it.repeatDate == D }
                .overrides shouldBe OccurrenceOverridesDto(ownReminder = quarterToEight)
        }
}
