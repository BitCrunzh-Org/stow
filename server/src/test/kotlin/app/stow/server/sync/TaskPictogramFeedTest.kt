package app.stow.server.sync

import app.stow.server.testing.ActionTestSupport.applied
import app.stow.server.testing.ActionTestSupport.edit
import app.stow.server.testing.ActionTestSupport.postActions
import app.stow.server.testing.ActionTestSupport.results
import app.stow.server.testing.ActionTestSupport.tasks
import app.stow.server.testing.ChangeFeedTestSupport.changesSince
import app.stow.server.testing.ChangeFeedTestSupport.snapshot
import app.stow.server.testing.PlanServerTest
import app.stow.server.testing.PlanTestSupport.planTask
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import kotlin.test.Test

/**
 * T-38 (spec 003 AC-52 "belongs to the task (all its occurrences), is kept on
 * the server"): the pictogram travels in the change feed as part of the task
 * (`TaskDto.pictogram`), exactly as stored, so it follows the user to every
 * phone.
 *
 * Contract as on `ChangeFeedTest`; the actions as on `TaskPictogramActionsTest`.
 * "D" is Tuesday 15 December 2026, 09:00 in Copenhagen.
 */
class TaskPictogramFeedTest : PlanServerTest() {
    private val teeth = planTask("teeth").copy(pictogram = "brush_teeth")
    private val laundry = planTask("laundry")

    @Test
    fun `AC-52 the full plan carries each task's pictogram`() =
        withServer {
            val alice = signedIn(plan, teeth, laundry)

            val feed = snapshot(alice.token).feed

            feed.tasks shouldContainExactlyInAnyOrder listOf(teeth, laundry)
            feed.tasks.single { it.id == "teeth" }.pictogram shouldBe "brush_teeth"
            feed.tasks
                .single { it.id == "laundry" }
                .pictogram
                .shouldBeNull()
        }

    @Test
    fun `AC-52 a pictogram set by an edit comes after the cursor with the edited task`() =
        withServer {
            val alice = signedIn(plan, teeth, laundry)
            val before = snapshot(alice.token)
            val withPicture = laundry.copy(pictogram = "washing_machine")

            postActions(alice.token, edit("e1", withPicture)).results() shouldContainExactly listOf(applied("e1"))
            val next = changesSince(alice.token, before.cursor)

            next.feed.tasks shouldContainExactly listOf(withPicture)
            next.feed.tasks shouldContainExactly listOf(tasks.get(alice.id, "laundry"))
        }

    @Test
    fun `AC-52 a cleared pictogram comes after the cursor as no pictogram`() =
        withServer {
            val alice = signedIn(plan, teeth)
            val before = snapshot(alice.token)
            val cleared = teeth.copy(pictogram = null)

            postActions(alice.token, edit("e1", cleared)).results() shouldContainExactly listOf(applied("e1"))
            val next = changesSince(alice.token, before.cursor)

            next.feed.tasks shouldContainExactly listOf(cleared)
            snapshot(alice.token)
                .feed.tasks
                .single()
                .pictogram
                .shouldBeNull()
        }
}
