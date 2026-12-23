package app.stow.server.sync

import app.stow.api.Action
import app.stow.api.RepeatRuleDto
import app.stow.api.ViewSettingsDto
import app.stow.server.testing.ActionTestSupport.actionJson
import app.stow.server.testing.ActionTestSupport.applied
import app.stow.server.testing.ActionTestSupport.batchJson
import app.stow.server.testing.ActionTestSupport.edit
import app.stow.server.testing.ActionTestSupport.postActions
import app.stow.server.testing.ActionTestSupport.postActionsBody
import app.stow.server.testing.ActionTestSupport.results
import app.stow.server.testing.ActionTestSupport.tasks
import app.stow.server.testing.ChangeFeedTestSupport.changesSince
import app.stow.server.testing.ChangeFeedTestSupport.snapshot
import app.stow.server.testing.PlanServerTest
import app.stow.server.testing.PlanTestSupport.D
import app.stow.server.testing.PlanTestSupport.day
import app.stow.server.testing.PlanTestSupport.occurrence
import app.stow.server.testing.PlanTestSupport.planTask
import app.stow.server.testing.SubtaskTestSupport.mark
import app.stow.server.testing.SubtaskTestSupport.shouldApply
import app.stow.server.testing.SubtaskTestSupport.subtask
import app.stow.server.testing.SubtaskTestSupport.withSubtasks
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test

/**
 * Spec 006 T-2: the change feed and subtasks.
 *
 * - AC-5: the feed carries the subtask list with the task
 *   (`TaskDto.subtasks`, in order) and the done marks with the occurrence
 *   (`OccurrenceDto.subtasksDone`). A tick, an untick and an edit that
 *   drops a ticked subtask each bring the occurrence after the cursor with
 *   its current marks. Tasks without subtasks come with an empty list.
 * - AC-12 (server side): the progress switch `ViewSettingsDto.subtaskProgress`
 *   is stored by `UpdateViewSettings` and returned in the feed; an account
 *   that never saved it, and an action that leaves it out, read it as on.
 *   (Old stored rows reading as on is in `SubtasksMigrationTest`.)
 *
 * Contract as on `ChangeFeedTest`, `ViewSettingsActionTest` and
 * `SubtaskTestSupport`. "D" is Tuesday 15 December 2026, 09:00 in Copenhagen.
 */
class SubtaskFeedTest : PlanServerTest() {
    private val laundry = withSubtasks(planTask("laundry"), "Sortere tøj", "Starte maskinen", "Hænge op")
    private val plain = planTask("plain")
    private val pill = withSubtasks(planTask("pill", anchored = true, repeat = RepeatRuleDto.Daily), "Vand", "Pille")

    // ---- AC-5 list and marks ----

    @Test
    fun `AC-5 the full plan carries each task's subtask list in order and an empty list for a task without`() =
        withServer {
            val alice = signedIn(plan, laundry, plain)

            val feed = snapshot(alice.token).feed

            feed.tasks shouldContainExactlyInAnyOrder listOf(laundry, plain)
            feed.tasks.single { it.id == "laundry" }.subtasks shouldContainExactly laundry.subtasks
            feed.tasks
                .single { it.id == "plain" }
                .subtasks
                .shouldBeEmpty()
        }

    @Test
    fun `AC-5 the full plan carries each occurrence's done marks and none for an unticked one`() =
        withServer {
            val alice = signedIn(plan, pill)
            postActions(alice.token, mark("m1", "pill", D, "s1"), mark("m2", "pill", D, "s2"))
                .results() shouldContainExactly listOf(applied("m1"), applied("m2"))

            val occurrences = snapshot(alice.token).feed.occurrences

            occurrences.single { it.repeatDate == D }.subtasksDone shouldContainExactlyInAnyOrder listOf("s1", "s2")
            occurrences
                .single { it.repeatDate == day(1) }
                .subtasksDone
                .shouldBeEmpty()
            occurrences.single { it.repeatDate == D } shouldBe occurrence(alice.id, "pill", D)
        }

    @Test
    fun `AC-5 a tick comes after the cursor as the occurrence with its marks`() =
        withServer {
            val alice = signedIn(plan, laundry)
            val before = snapshot(alice.token)

            shouldApply(alice.token, mark("m1", "laundry", D, "s2"))
            val next = changesSince(alice.token, before.cursor)

            next.feed.occurrences
                .single { it.taskId == "laundry" && it.repeatDate == D }
                .subtasksDone shouldContainExactly listOf("s2")
        }

    @Test
    fun `AC-5 an untick comes after the cursor as the occurrence without that mark`() =
        withServer {
            val alice = signedIn(plan, laundry)
            shouldApply(alice.token, mark("m1", "laundry", D, "s2"))
            val before = snapshot(alice.token)

            postActions(alice.token, mark("m2", "laundry", D, "s2", done = false)).results() shouldContainExactly
                listOf(applied("m2"))
            val next = changesSince(alice.token, before.cursor)

            next.feed.occurrences
                .single { it.taskId == "laundry" && it.repeatDate == D }
                .subtasksDone
                .shouldBeEmpty()
        }

    @Test
    fun `AC-5 nothing is new straight after a tick was pulled`() =
        withServer {
            val alice = signedIn(plan, laundry)
            shouldApply(alice.token, mark("m1", "laundry", D, "s2"))
            val pulled = snapshot(alice.token)

            val next = changesSince(alice.token, pulled.cursor)

            next.feed.occurrences.shouldBeEmpty()
            next.feed.tasks.shouldBeEmpty()
        }

    @Test
    fun `AC-5 an edit of the list comes after the cursor with the task and its new list`() =
        withServer {
            val alice = signedIn(plan, laundry)
            val before = snapshot(alice.token)
            val edited = laundry.copy(subtasks = listOf(subtask(3, "Hænge op"), subtask(4, "Lægge sammen")))

            shouldApply(alice.token, edit("e1", edited))
            val next = changesSince(alice.token, before.cursor)

            next.feed.tasks shouldContainExactly listOf(edited)
            next.feed.tasks shouldContainExactly listOf(tasks.get(alice.id, "laundry"))
        }

    @Test
    fun `AC-5 an edit that drops a ticked subtask brings the occurrence after the cursor without its mark`() =
        withServer {
            val alice = signedIn(plan, laundry)
            postActions(alice.token, mark("m1", "laundry", D, "s1"), mark("m2", "laundry", D, "s2"))
                .results() shouldContainExactly listOf(applied("m1"), applied("m2"))
            val before = snapshot(alice.token)
            val dropped = laundry.copy(subtasks = laundry.subtasks.filter { it.id != "s2" })

            shouldApply(alice.token, edit("e1", dropped))
            val next = changesSince(alice.token, before.cursor)

            next.feed.occurrences
                .single { it.taskId == "laundry" && it.repeatDate == D }
                .subtasksDone shouldContainExactly listOf("s1")
        }

    @Test
    fun `AC-5 another account's tick never shows up in the user's feed`() =
        withServer {
            val alice = signedIn(plan, laundry)
            val bob = signedIn(plan, laundry, email = "bob@example.test")
            val before = snapshot(alice.token)

            shouldApply(bob.token, mark("m1", "laundry", D, "s1"))

            changesSince(alice.token, before.cursor).feed.occurrences.shouldBeEmpty()
            snapshot(alice.token)
                .feed.occurrences
                .single()
                .subtasksDone
                .shouldBeEmpty()
        }

    // ---- AC-12 the progress switch ----

    @Test
    fun `AC-12 a new account's view settings have the subtask progress on`() =
        withServer {
            val alice = signedIn(plan)

            snapshot(alice.token)
                .feed.viewSettings
                .shouldNotBeNull()
                .subtaskProgress shouldBe true
        }

    @Test
    fun `AC-12 turning subtask progress off is stored and returned in the feed after the cursor`() =
        withServer {
            val alice = signedIn(plan)
            val before = snapshot(alice.token)
            val off = ViewSettingsDto(subtaskProgress = false)

            shouldApply(alice.token, Action.UpdateViewSettings("v1", off))

            changesSince(alice.token, before.cursor).feed.viewSettings shouldBe off
            snapshot(alice.token).feed.viewSettings shouldBe off
        }

    @Test
    fun `AC-12 turning subtask progress on again is stored`() =
        withServer {
            val alice = signedIn(plan)
            postActions(alice.token, Action.UpdateViewSettings("v1", ViewSettingsDto(subtaskProgress = false)))
                .results() shouldContainExactly listOf(applied("v1"))

            postActions(alice.token, Action.UpdateViewSettings("v2", ViewSettingsDto(calendarOn = false)))
                .results() shouldContainExactly listOf(applied("v2"))

            snapshot(alice.token).feed.viewSettings shouldBe ViewSettingsDto(calendarOn = false, subtaskProgress = true)
        }

    @Test
    fun `AC-12 an UpdateViewSettings from an app that sends no progress value keeps it on`() =
        withServer {
            val alice = signedIn(plan)
            postActions(alice.token, Action.UpdateViewSettings("v1", ViewSettingsDto(subtaskProgress = false)))
                .results() shouldContainExactly listOf(applied("v1"))
            val json = actionJson(Action.UpdateViewSettings("v2", ViewSettingsDto(todayHidden = true)))
            val settings = json.getValue("settings").jsonObject
            val old = JsonObject(json + ("settings" to JsonObject(settings - "subtaskProgress")))

            postActionsBody(alice.token, batchJson(listOf(old))).results() shouldContainExactly listOf(applied("v2"))

            snapshot(alice.token).feed.viewSettings shouldBe ViewSettingsDto(todayHidden = true, subtaskProgress = true)
        }
}
