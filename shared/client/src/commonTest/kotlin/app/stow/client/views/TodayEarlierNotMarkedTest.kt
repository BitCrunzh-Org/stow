package app.stow.client.views

import app.stow.api.OccurrenceOverridesDto
import app.stow.client.store.StoreFixtures
import app.stow.client.views.TodayFixtures.TODAY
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
 * T-12 Today logic, "Earlier, not marked" (spec 003 AC-40; Tasks "Task status
 * and repetition" rule 4): undone occurrences from up to the late-marking
 * limit back — Missed, Not moved, or still Planned on a past day — show in a
 * folded group at the bottom of Today, hidden when empty, and can be marked
 * done or skipped.
 *
 * Intended API (names chosen here): `Today.earlierNotMarked: List<TodayRow>`
 * — empty when the group is hidden; its size is the count in "Earlier, not
 * marked (n)"; each row carries the task id and repeat date that `MarkDone`
 * and `MarkSkipped` need. The limit is the plan settings' `lateMarkingDays`.
 * The order of the rows is not fixed by these tests.
 *
 * Scenario: see [TodayFixtures]; today is Tuesday 15 December 2026, late
 * marking 3 days back, so Saturday 12 to Monday 14 December count and Friday
 * 11 December does not.
 */
class TodayEarlierNotMarkedTest {
    private val laundry = openTask("laundry", title = "Vasketøj")
    private val dishes = openTask("dishes", title = "Opvask")
    private val medicine = openTask("medicine", title = "Medicin", anchored = true)

    private val monday = TODAY.plus(-1, DateTimeUnit.DAY)
    private val saturday = TODAY.plus(-3, DateTimeUnit.DAY)
    private val friday = TODAY.plus(-4, DateTimeUnit.DAY)

    @Test
    fun `AC-40 lists a task still Planned on a past day as earlier not marked`() {
        val plan = shown(listOf(laundry), listOf(occurrenceOf(laundry, date = monday)))

        val today = todayOf(plan)

        assertEquals(listOf(occurrenceId(laundry, monday)), ids(today.earlierNotMarked))
    }

    @Test
    fun `AC-40 lists a Missed Anchored task as earlier not marked`() {
        val plan =
            shown(listOf(medicine), listOf(occurrenceOf(medicine, date = monday, status = OccurrenceStatus.MISSED)))

        val today = todayOf(plan)

        assertEquals(listOf(occurrenceId(medicine, monday)), ids(today.earlierNotMarked))
    }

    @Test
    fun `AC-40 lists a Not moved task as earlier not marked`() {
        val plan = shown(listOf(laundry), listOf(occurrenceOf(laundry, date = monday, notMoved = true)))

        val today = todayOf(plan)

        assertEquals(listOf(occurrenceId(laundry, monday)), ids(today.earlierNotMarked))
    }

    @Test
    fun `AC-40 includes the day exactly at the late-marking limit`() {
        val plan = shown(listOf(laundry), listOf(occurrenceOf(laundry, date = saturday)))

        val today = todayOf(plan)

        assertEquals(listOf(occurrenceId(laundry, saturday)), ids(today.earlierNotMarked))
    }

    @Test
    fun `AC-40 leaves out occurrences older than the late-marking limit`() {
        val plan =
            shown(
                listOf(laundry, medicine),
                listOf(
                    occurrenceOf(laundry, date = friday),
                    occurrenceOf(medicine, date = friday, status = OccurrenceStatus.MISSED),
                ),
            )

        val today = todayOf(plan)

        assertEquals(emptyList(), ids(today.earlierNotMarked))
    }

    @Test
    fun `AC-40 follows the late-marking days in the plan settings`() {
        val sevenDays = StoreFixtures.settings().copy(lateMarkingDays = 7)
        val plan = shown(listOf(laundry), listOf(occurrenceOf(laundry, date = friday)), settings = sevenDays)

        val today = todayOf(plan)

        assertEquals(listOf(occurrenceId(laundry, friday)), ids(today.earlierNotMarked))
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

        val today = todayOf(plan)

        assertEquals(emptyList(), ids(today.earlierNotMarked))
    }

    @Test
    fun `AC-40 leaves today's tasks out of earlier not marked`() {
        val plan = shown(listOf(laundry), listOf(occurrenceOf(laundry)))

        val today = todayOf(plan)

        assertEquals(emptyList(), ids(today.earlierNotMarked))
        assertEquals(listOf(occurrenceId(laundry)), ids(today.anyTime))
    }

    @Test
    fun `AC-40 leaves tasks on later days out of earlier not marked`() {
        val wednesday = TODAY.plus(1, DateTimeUnit.DAY)
        val plan = shown(listOf(laundry), listOf(occurrenceOf(laundry, date = wednesday)))

        val today = todayOf(plan)

        assertEquals(emptyList(), ids(today.earlierNotMarked))
    }

    @Test
    fun `AC-40 hides the group when nothing earlier is left unmarked`() {
        val plan =
            shown(listOf(laundry), listOf(occurrenceOf(laundry, date = monday, status = OccurrenceStatus.DONE)))

        val today = todayOf(plan)

        assertEquals(0, today.earlierNotMarked.size)
    }

    @Test
    fun `AC-40 counts every unmarked occurrence in the group`() {
        val plan =
            shown(
                listOf(laundry, dishes, medicine),
                listOf(
                    occurrenceOf(laundry, date = monday),
                    occurrenceOf(laundry, date = saturday),
                    occurrenceOf(dishes, date = saturday, notMoved = true),
                    occurrenceOf(medicine, date = monday, status = OccurrenceStatus.MISSED),
                ),
            )

        val today = todayOf(plan)

        assertEquals(4, today.earlierNotMarked.size)
        assertEquals(
            setOf(
                occurrenceId(laundry, monday),
                occurrenceId(laundry, saturday),
                occurrenceId(dishes, saturday),
                occurrenceId(medicine, monday),
            ),
            ids(today.earlierNotMarked).toSet(),
        )
    }

    @Test
    fun `AC-40 keeps earlier occurrences out of today's groups`() {
        val plan = shown(listOf(laundry), listOf(occurrenceOf(laundry, date = monday)))

        val today = todayOf(plan, nowOccurrenceId = occurrenceId(laundry, monday))

        assertEquals(emptyList(), ids(today.withTime))
        assertEquals(emptyList(), ids(today.anyTime))
        assertEquals(emptyList(), ids(today.done))
    }

    @Test
    fun `AC-40 gives each earlier row the task repeat date and day that marking it needs`() {
        val moved = occurrenceOf(laundry, date = monday).copy(repeatDate = LocalDate(2026, 12, 12))
        val plan = shown(listOf(laundry), listOf(moved))

        val row = todayOf(plan).earlierNotMarked.single()

        assertEquals(laundry.id, row.taskId)
        assertEquals(LocalDate(2026, 12, 12), row.repeatDate)
        assertEquals(monday, row.date)
    }

    @Test
    fun `AC-48 shows the title changed for that time in earlier not marked`() {
        val changed = OccurrenceOverridesDto(title = "Vask kun hvidt")
        val plan = shown(listOf(laundry), listOf(occurrenceOf(laundry, date = monday, overrides = changed)))

        val row = todayOf(plan).earlierNotMarked.single()

        assertEquals("Vask kun hvidt", row.title)
    }
}
