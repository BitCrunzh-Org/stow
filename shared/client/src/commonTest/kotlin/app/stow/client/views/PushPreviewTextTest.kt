package app.stow.client.views

import app.stow.api.ActorDto
import app.stow.api.MoveReasonDto
import app.stow.api.OccurrenceOverridesDto
import app.stow.api.PushPreviewResponse
import app.stow.api.TaskDto
import app.stow.client.views.TodayFixtures.TODAY
import app.stow.client.views.TodayFixtures.afternoon
import app.stow.client.views.TodayFixtures.fixedTask
import app.stow.client.views.TodayFixtures.occurrenceOf
import app.stow.client.views.TodayFixtures.openTask
import app.stow.client.views.TodayFixtures.shown
import app.stow.client.views.TodayFixtures.shownToday
import app.stow.client.views.WeekFixtures.move
import app.stow.client.views.WeekFixtures.slot
import app.stow.domain.OccurrenceStatus
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalTime
import kotlinx.datetime.plus
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * T-15 push flow, the text parts of the push screen (spec 003 AC-28; Tasks
 * "Push the rest of the day" steps 2 and 4). The screen says, for example,
 * "4 tasks move to later days. Medicine at 20:00 and the dentist stay."; the
 * Danish words live in Compose resources (T-16), so the logic gives the parts:
 *
 * - `PushPreviewText(movingCount: Int, staying: List<StayingTask>)`
 * - `StayingTask(title: String, time: LocalTime?)`: the occurrence's title
 *   (its one-time title when it has one, else the task's) and its time, null
 *   for a task open for the day. Staying tasks keep the preview's order.
 * - `PushPreviews.fromServer(response: PushPreviewResponse, plan: ShownPlan)`:
 *   the server's `GET /api/push-preview`; one moving task per move; titles of
 *   the staying occurrences come from the shown plan's tasks.
 * - `PushPreviews.local(plan: ShownPlan, now: Now)`:
 *   `Planner.previewPushRestOfDay` on the shown plan at [now].
 *
 * Scenario: see [TodayFixtures]; Tuesday 15 December 2026 at 15:00.
 */
class PushPreviewTextTest {
    private val laundry = openTask("laundry", title = "Vasketøj")
    private val dishes = openTask("dishes", title = "Opvask")
    private val hoover = openTask("hoover", title = "Støvsug")
    private val call = fixedTask("call", LocalTime(17, 0), title = "Ring til mor", autoMoveOff = true)
    private val medicine = fixedTask("medicine", LocalTime(20, 0), title = "Medicin", anchored = true)
    private val dentist = openTask("dentist", title = "Tandlæge", anchored = true)
    private val tomorrow = TODAY.plus(1, DateTimeUnit.DAY)

    // Local preview (offline or after 3 seconds)

    @Test
    fun `AC-28 local preview says 4 tasks move and Medicine at 20 and the dentist stay`() {
        val plan = shownToday(laundry, dishes, hoover, call, medicine, dentist)

        val text = PushPreviews.local(plan, afternoon)

        assertEquals(4, text.movingCount)
        assertEquals(listOf(StayingTask("Medicin", LocalTime(20, 0)), StayingTask("Tandlæge", null)), text.staying)
    }

    @Test
    fun `AC-28 local preview counts a task with auto-move off as moving`() {
        val plan = shownToday(call, medicine)

        assertEquals(1, PushPreviews.local(plan, afternoon).movingCount)
    }

    @Test
    fun `AC-28 local preview keeps an Anchored task staying even when its time has passed`() {
        val pills = fixedTask("pills", LocalTime(13, 0), title = "Piller", anchored = true)
        val plan = shownToday(laundry, pills)

        val text = PushPreviews.local(plan, afternoon)

        assertEquals(1, text.movingCount)
        assertEquals(listOf(StayingTask("Piller", LocalTime(13, 0))), text.staying)
    }

    @Test
    fun `AC-28 local preview leaves out tasks done or skipped or waiting or on other days`() {
        val plan =
            shown(
                listOf(laundry, dishes, hoover, call, medicine),
                listOf(
                    occurrenceOf(laundry),
                    occurrenceOf(dishes, status = OccurrenceStatus.DONE),
                    occurrenceOf(hoover, status = OccurrenceStatus.WAITING),
                    occurrenceOf(call, status = OccurrenceStatus.SKIPPED),
                    occurrenceOf(medicine, date = tomorrow),
                ),
            )

        val text = PushPreviews.local(plan, afternoon)

        assertEquals(1, text.movingCount)
        assertEquals(emptyList(), text.staying)
    }

    @Test
    fun `AC-28 local preview names a staying task by its title for this one time`() {
        val plan =
            shown(
                listOf(laundry, medicine),
                listOf(
                    occurrenceOf(laundry),
                    occurrenceOf(medicine, overrides = OccurrenceOverridesDto(title = "Medicin dobbelt dosis")),
                ),
            )

        assertEquals(
            listOf(StayingTask("Medicin dobbelt dosis", LocalTime(20, 0))),
            PushPreviews.local(plan, afternoon).staying,
        )
    }

    @Test
    fun `AC-28 local preview says nothing moves when only Anchored tasks are left`() {
        val plan = shownToday(medicine)

        val expected = PushPreviewText(0, listOf(StayingTask("Medicin", LocalTime(20, 0))))
        assertEquals(expected, PushPreviews.local(plan, afternoon))
    }

    // Server preview

    @Test
    fun `AC-28 server preview counts one moving task per move and names the staying tasks`() {
        val plan = shownToday(laundry, dishes, medicine, dentist)
        val response =
            PushPreviewResponse(
                moves = listOf(pushMove(1, laundry), pushMove(2, dishes)),
                occurrences =
                    listOf(occurrenceOf(laundry, date = tomorrow), occurrenceOf(dishes, date = tomorrow)),
                staying = listOf(occurrenceOf(medicine), occurrenceOf(dentist)),
            )

        val text = PushPreviews.fromServer(response, plan)

        assertEquals(
            PushPreviewText(2, listOf(StayingTask("Medicin", LocalTime(20, 0)), StayingTask("Tandlæge", null))),
            text,
        )
    }

    @Test
    fun `AC-28 server preview uses the one-time title the server sends for a staying task`() {
        val plan = shownToday(laundry, medicine)
        val response =
            PushPreviewResponse(
                moves = listOf(pushMove(1, laundry)),
                occurrences = listOf(occurrenceOf(laundry, date = tomorrow)),
                staying = listOf(occurrenceOf(medicine, overrides = OccurrenceOverridesDto(title = "Medicin aften"))),
            )

        val staying = PushPreviews.fromServer(response, plan).staying
        assertEquals(listOf(StayingTask("Medicin aften", LocalTime(20, 0))), staying)
    }

    @Test
    fun `AC-28 server preview with no moves says nothing moves`() {
        val plan = shownToday(medicine)
        val response = PushPreviewResponse(emptyList(), emptyList(), listOf(occurrenceOf(medicine)))

        assertEquals(0, PushPreviews.fromServer(response, plan).movingCount)
    }

    private fun pushMove(
        id: Long,
        task: TaskDto,
    ) = move(id, task, from = TODAY, to = slot(tomorrow), reason = MoveReasonDto.Push, actor = ActorDto.USER)
}
