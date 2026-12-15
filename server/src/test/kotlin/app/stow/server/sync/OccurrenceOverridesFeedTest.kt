package app.stow.server.sync

import app.stow.api.Action
import app.stow.api.OccurrenceOverridesDto
import app.stow.api.RepeatRuleDto
import app.stow.server.testing.ActionTestSupport.applied
import app.stow.server.testing.ActionTestSupport.edit
import app.stow.server.testing.ActionTestSupport.postActions
import app.stow.server.testing.ActionTestSupport.results
import app.stow.server.testing.ChangeFeedTestSupport.changesSince
import app.stow.server.testing.ChangeFeedTestSupport.snapshot
import app.stow.server.testing.PlanServerTest
import app.stow.server.testing.PlanTestSupport.D
import app.stow.server.testing.PlanTestSupport.day
import app.stow.server.testing.PlanTestSupport.occurrence
import app.stow.server.testing.PlanTestSupport.planTask
import app.stow.server.testing.PlanTestSupport.plans
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.comparables.shouldBeGreaterThan
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import kotlinx.datetime.DayOfWeek
import kotlin.test.Test

/**
 * T-35 (spec 003 AC-48 "The occurrence shows the changed values in every
 * view and in the change feed"; slice 002 AC-19): the values changed for one
 * time of a task travel in the change feed as part of that occurrence
 * (`OccurrenceDto.overrides`), exactly as `PlanStore.occurrences` reads them.
 *
 * Contract as on `ChangeFeedTest`; the action as on `EditOccurrenceActionTest`.
 * "w" is a weekly task on Tuesdays; "D" is Tuesday 15 December 2026, 09:00.
 */
class OccurrenceOverridesFeedTest : PlanServerTest() {
    private val weekly = planTask("w", repeat = RepeatRuleDto.Weekdays(listOf(DayOfWeek.TUESDAY)))

    private val changed =
        OccurrenceOverridesDto(
            title = "Vande blomster og krydderurter",
            energy = 3,
            durationMinutes = 60,
            note = "Blå kande",
        )

    private fun editToday(
        id: String,
        changes: OccurrenceOverridesDto = changed,
    ): Action =
        Action.EditOccurrence(
            id,
            taskId = "w",
            repeatDate = D,
            title = changes.title,
            energy = changes.energy,
            durationMinutes = changes.durationMinutes,
            note = changes.note,
        )

    @Test
    fun `AC-48 the full plan carries the values changed for one time`() =
        withServer {
            val alice = signedIn(plan, weekly)
            postActions(alice.token, editToday("c1")).results() shouldContainExactly listOf(applied("c1"))

            val feed = snapshot(alice.token).feed

            feed.occurrences shouldContainExactlyInAnyOrder plans.occurrences(alice.id)
            feed.occurrences.single { it.repeatDate == D }.overrides shouldBe changed
            feed.occurrences.filter { it.repeatDate != D }.forEach { it.overrides.shouldBeNull() }
        }

    @Test
    fun `AC-48 an edit of one time comes after the cursor as that occurrence with its changed values`() =
        withServer {
            val alice = signedIn(plan, weekly)
            val before = snapshot(alice.token)

            postActions(alice.token, editToday("c1"))
            val next = changesSince(alice.token, before.cursor)

            next.feed.occurrences shouldContainExactly listOf(occurrence(alice.id, "w", D))
            next.feed.occurrences
                .single()
                .overrides shouldBe changed
            next.feed.tasks.shouldBeEmpty()
            next.feed.cursor shouldBeGreaterThan before.feed.cursor
        }

    @Test
    fun `AC-48 making one time the same as the series again comes after the cursor without changed values`() =
        withServer {
            val alice = signedIn(plan, weekly)
            postActions(alice.token, editToday("c1"))
            val before = snapshot(alice.token)

            postActions(alice.token, editToday("c2", OccurrenceOverridesDto()))
            val next = changesSince(alice.token, before.cursor)

            next.feed.occurrences
                .single { it.repeatDate == D }
                .overrides
                .shouldBeNull()
        }

    @Test
    fun `AC-48 after a later edit of the series the feed still carries the changed values of this time`() =
        withServer {
            val alice = signedIn(plan, weekly)
            postActions(alice.token, editToday("c1"))
            val before = snapshot(alice.token)

            postActions(alice.token, edit("c2", weekly.copy(title = "Vande alle planter", energy = 2)))
            val next = changesSince(alice.token, before.cursor)
            val full = snapshot(alice.token).feed

            next.feed.occurrences
                .filter { it.repeatDate == D }
                .forEach { it.overrides shouldBe changed }
            full.occurrences.single { it.repeatDate == D }.overrides shouldBe changed
            full.occurrences
                .single { it.repeatDate == day(7) }
                .overrides
                .shouldBeNull()
        }
}
