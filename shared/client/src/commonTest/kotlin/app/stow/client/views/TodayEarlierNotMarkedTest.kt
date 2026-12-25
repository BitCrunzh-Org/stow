package app.stow.client.views

import app.stow.api.OccurrenceOverridesDto
import app.stow.client.sync.ShownPlan
import app.stow.client.views.TodayFixtures.TODAY
import app.stow.client.views.TodayFixtures.afternoon
import app.stow.client.views.TodayFixtures.ids
import app.stow.client.views.TodayFixtures.occurrenceId
import app.stow.client.views.TodayFixtures.occurrenceOf
import app.stow.client.views.TodayFixtures.openTask
import app.stow.client.views.TodayFixtures.shown
import app.stow.client.views.TodayFixtures.todayOf
import app.stow.domain.OccurrenceStatus
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * T-12 Today logic, an earlier day's tasks that are not marked (spec 003 AC-40; Tasks "Task status and repetition"
 * rule 4), as changed by the owner on 2026-12-25 (T-44): Missed, Not moved, or still Planned ones show on the day
 * they stand on, when the user goes back to it, and never on today.
 *
 * API: `TodayModel.of(…, day = <an earlier day>).earlierNotMarked` holds them; each row carries the task id and repeat
 * date that `MarkDone` and `MarkSkipped` need. How far back the arrows go is in [TodayOtherDaysTest], and today's own
 * "Tidligere" in [TodayTidligereTest].
 *
 * Scenario: see [TodayFixtures]; today is Tuesday 15 December 2026, late marking 3 days back.
 */
class TodayEarlierNotMarkedTest {
    private val laundry = openTask("laundry", title = "Vasketøj")
    private val dishes = openTask("dishes", title = "Opvask")
    private val medicine = openTask("medicine", title = "Medicin", anchored = true)

    private val monday = TODAY.plus(-1, DateTimeUnit.DAY)
    private val saturday = TODAY.plus(-3, DateTimeUnit.DAY)

    private fun ShownPlan.on(day: LocalDate): Today = TodayModel.of(this, afternoon, null, day)

    @Test
    fun `AC-40 lists a task still Planned on a past day as not marked on that day`() {
        val plan = shown(listOf(laundry), listOf(occurrenceOf(laundry, date = monday)))

        val today = plan.on(monday)

        assertEquals(listOf(occurrenceId(laundry, monday)), ids(today.earlierNotMarked))
    }

    @Test
    fun `AC-40 lists a Missed Anchored task as not marked on that day`() {
        val plan =
            shown(listOf(medicine), listOf(occurrenceOf(medicine, date = monday, status = OccurrenceStatus.MISSED)))

        val today = plan.on(monday)

        assertEquals(listOf(occurrenceId(medicine, monday)), ids(today.earlierNotMarked))
    }

    @Test
    fun `AC-40 lists a Not moved task as not marked on that day`() {
        val plan = shown(listOf(laundry), listOf(occurrenceOf(laundry, date = monday, notMoved = true)))

        val today = plan.on(monday)

        assertEquals(listOf(occurrenceId(laundry, monday)), ids(today.earlierNotMarked))
    }

    @Test
    fun `AC-40 leaves out occurrences that were done skipped cancelled expired or are waiting`() {
        val tasks = (1..5).map { openTask("chore$it") }
        val statuses =
            listOf(
                OccurrenceStatus.DONE,
                OccurrenceStatus.SKIPPED,
                OccurrenceStatus.CANCELLED,
                OccurrenceStatus.EXPIRED,
                OccurrenceStatus.WAITING,
            )
        val occurrences =
            tasks.zip(statuses).map { (task, status) -> occurrenceOf(task, date = monday, status = status) }
        val plan = shown(tasks, occurrences)

        val today = plan.on(monday)

        assertEquals(emptyList(), ids(today.earlierNotMarked))
    }

    @Test
    fun `AC-40 AC-25a a task of an earlier day is on its own day and never on today`() {
        val plan =
            shown(
                listOf(laundry, dishes, medicine),
                listOf(
                    occurrenceOf(laundry, date = monday),
                    occurrenceOf(dishes, date = saturday, notMoved = true),
                    occurrenceOf(medicine, date = monday, status = OccurrenceStatus.MISSED),
                ),
            )

        assertEquals(
            setOf(occurrenceId(laundry, monday), occurrenceId(medicine, monday)),
            ids(plan.on(monday).earlierNotMarked).toSet(),
        )
        assertEquals(listOf(occurrenceId(dishes, saturday)), ids(plan.on(saturday).earlierNotMarked))
        val today = todayOf(plan, nowOccurrenceId = occurrenceId(laundry, monday))
        assertEquals(emptyList(), ids(today.earlierNotMarked + today.withTime + today.anyTime + today.done))
    }

    @Test
    fun `AC-40 an earlier day has none that are not marked when all are done`() {
        val done = occurrenceOf(laundry, date = monday, status = OccurrenceStatus.DONE)
        val day = shown(listOf(laundry), listOf(done)).on(monday)

        assertEquals(emptyList(), ids(day.earlierNotMarked))
        assertEquals(listOf(occurrenceId(laundry, monday)), ids(day.done))
    }

    @Test
    fun `AC-40 gives each earlier row the task repeat date and day that marking it needs`() {
        val moved = occurrenceOf(laundry, date = monday).copy(repeatDate = LocalDate(2026, 12, 12))
        val plan = shown(listOf(laundry), listOf(moved))

        val row = plan.on(monday).earlierNotMarked.single()

        assertEquals(laundry.id, row.taskId)
        assertEquals(LocalDate(2026, 12, 12), row.repeatDate)
        assertEquals(monday, row.date)
    }

    @Test
    fun `AC-48 shows the title changed for that time on an earlier day`() {
        val changed = OccurrenceOverridesDto(title = "Vask kun hvidt")
        val plan = shown(listOf(laundry), listOf(occurrenceOf(laundry, date = monday, overrides = changed)))

        val row = plan.on(monday).earlierNotMarked.single()

        assertEquals("Vask kun hvidt", row.title)
    }
}
