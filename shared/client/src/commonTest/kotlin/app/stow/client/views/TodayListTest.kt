package app.stow.client.views

import app.stow.api.OccurrenceOverridesDto
import app.stow.client.views.TodayFixtures.TODAY
import app.stow.client.views.TodayFixtures.fixedTask
import app.stow.client.views.TodayFixtures.ids
import app.stow.client.views.TodayFixtures.occurrenceId
import app.stow.client.views.TodayFixtures.occurrenceOf
import app.stow.client.views.TodayFixtures.openTask
import app.stow.client.views.TodayFixtures.shown
import app.stow.client.views.TodayFixtures.shownToday
import app.stow.client.views.TodayFixtures.todayOf
import app.stow.domain.Now
import app.stow.domain.OccurrenceStatus
import app.stow.domain.Priority
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalTime
import kotlinx.datetime.plus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * T-12 Today logic, the list (spec 003 AC-25; Views "Today view" — List), as
 * changed by the owner on 2026-12-22 (T-27b): today's tasks grouped as With a
 * time ("Nu og senere": every Planned task with a time today, the one
 * happening now included, in time order), Any time today (priority, then
 * planned order) and Done (folded with a count). There is no separate Now
 * group any more. Those whose time is over are in "Tidligere" (T-44,
 * [TodayTidligereTest]). Every row shows the values changed for this one time
 * (AC-48).
 *
 * Intended API (plan 003 "views/TodayModel.kt"), package
 * `app.stow.client.views`, pure, no I/O, time passed in:
 * - `object TodayModel { fun of(plan: ShownPlan, now: Now, nowOccurrenceId: String?,
 *   day: LocalDate = now.date): Today }`
 *   — [now] is the local date and time in the plan's zone; [nowOccurrenceId]
 *   is the occurrence the Next view shows (or null). Since T-27b it no longer
 *   takes that occurrence out of its group: a timed one stays in [Today.withTime]
 *   at its time, an open-for-the-day one stays in [Today.anyTime] in its order.
 * - `data class Today(withTime: List<TodayRow>, anyTime: List<TodayRow>,
 *   done: List<TodayRow>, earlierNotMarked: List<TodayRow>, calendarOn: Boolean,
 *   calendar: TodayCalendar?, load: LoadLevel?, showPush: Boolean, day: LocalDate,
 *   details: TodayDetailsDto = TodayDetailsDto(), busy: List<BusyItem> = emptyList())`
 *   — `withTime` replaces the old `now` and `atSetTimes`.
 * - `data class TodayRow(occurrenceId: String, taskId: String, repeatDate: LocalDate,
 *   date: LocalDate, time: LocalTime?, title: String, energy: Int,
 *   durationMinutes: Int, note: String?, priority: Priority, anchored: Boolean)`
 *   — title, energy, duration and note are the occurrence's changed values
 *   where it has them (AC-48), else the task's.
 *
 * Scenario: see [TodayFixtures]; today is Tuesday 15 December 2026 at 15:00.
 */
class TodayListTest {
    private val dentist = fixedTask("dentist", LocalTime(16, 0), title = "Tandlæge")
    private val medicine = fixedTask("medicine", LocalTime(20, 0), title = "Medicin", anchored = true)
    private val phoneCall = fixedTask("call", LocalTime(17, 30), title = "Ring til mor")
    private val laundry = openTask("laundry", title = "Vasketøj")
    private val dishes = openTask("dishes", title = "Opvask", priority = Priority.HIGH)
    private val plants = openTask("plants", title = "Vand planter", priority = Priority.LOW)

    @Test
    fun `AC-25 keeps the timed task happening now in Nu og senere at its time`() {
        // Next shows the dentist at 16:00; the call at 17:30 and medicine at 20:00 follow.
        val plan = shownToday(medicine, phoneCall, dentist)

        val today = todayOf(plan, nowOccurrenceId = occurrenceId(dentist))

        assertEquals(
            listOf(occurrenceId(dentist), occurrenceId(phoneCall), occurrenceId(medicine)),
            ids(today.withTime),
        )
    }

    @Test
    fun `AC-25 keeps a timed task happening now in time order when it is not the first`() {
        // Next shows the call at 17:30, while the dentist at 16:00 is still Planned.
        val plan = shownToday(medicine, phoneCall, dentist)

        val today = todayOf(plan, nowOccurrenceId = occurrenceId(phoneCall))

        assertEquals(
            listOf(occurrenceId(dentist), occurrenceId(phoneCall), occurrenceId(medicine)),
            ids(today.withTime),
        )
    }

    @Test
    fun `AC-25 groups the same way whether or not Next shows a task`() {
        val plan = shownToday(dentist, laundry)

        val withNext = todayOf(plan, nowOccurrenceId = occurrenceId(dentist))
        val withoutNext = todayOf(plan, nowOccurrenceId = null)

        assertEquals(listOf(occurrenceId(dentist)), ids(withoutNext.withTime))
        assertEquals(listOf(occurrenceId(laundry)), ids(withoutNext.anyTime))
        assertEquals(ids(withoutNext.withTime), ids(withNext.withTime))
        assertEquals(ids(withoutNext.anyTime), ids(withNext.anyTime))
    }

    @Test
    fun `AC-25 keeps an open-for-the-day task Next shows in Any time today in its priority place`() {
        val plan = shownToday(laundry, dishes, dentist)

        val today = todayOf(plan, nowOccurrenceId = occurrenceId(laundry))

        assertEquals(listOf(occurrenceId(dishes), occurrenceId(laundry)), ids(today.anyTime))
        assertEquals(listOf(occurrenceId(dentist)), ids(today.withTime))
    }

    @Test
    fun `AC-25 shows every planned task of today exactly once across the open groups`() {
        val plan = shownToday(medicine, laundry, dentist, dishes, phoneCall, plants)

        val today = todayOf(plan, nowOccurrenceId = occurrenceId(dentist))

        val shown = ids(today.withTime) + ids(today.anyTime)
        assertEquals(6, shown.size)
        assertEquals(shown.size, shown.toSet().size)
        assertTrue(today.withTime.all { it.time != null })
        assertTrue(today.anyTime.all { it.time == null })
    }

    @Test
    fun `AC-25 leaves a task Next showed out of Nu og senere once it is done`() {
        val plan =
            shown(
                listOf(dentist, laundry),
                listOf(occurrenceOf(dentist, status = OccurrenceStatus.DONE), occurrenceOf(laundry)),
            )

        val today = todayOf(plan, nowOccurrenceId = occurrenceId(dentist))

        assertEquals(emptyList(), ids(today.withTime))
        assertEquals(listOf(occurrenceId(dentist)), ids(today.done))
    }

    @Test
    fun `AC-25 ignores a task Next shows that is not in the plan`() {
        val plan = shownToday(dentist, laundry)

        val today = todayOf(plan, nowOccurrenceId = "occ-gone")

        assertEquals(listOf(occurrenceId(dentist)), ids(today.withTime))
        assertEquals(listOf(occurrenceId(laundry)), ids(today.anyTime))
    }

    @Test
    fun `AC-25 lists the fixed-time tasks in Nu og senere in time order`() {
        // Made in the order 20:00, 16:00, 17:30.
        val plan = shownToday(medicine, dentist, phoneCall)

        val today = todayOf(plan)

        assertEquals(
            listOf(occurrenceId(dentist), occurrenceId(phoneCall), occurrenceId(medicine)),
            ids(today.withTime),
        )
        assertEquals(listOf(LocalTime(16, 0), LocalTime(17, 30), LocalTime(20, 0)), today.withTime.map { it.time })
    }

    @Test
    fun `AC-25 AC-25a takes a fixed-time task whose time and duration passed out of Nu og senere`() {
        val gym = fixedTask("gym", LocalTime(14, 30), title = "Træning")
        val plan = shownToday(dentist, gym)

        val today = todayOf(plan, now = Now(TODAY, LocalTime(15, 0)))

        assertEquals(listOf(occurrenceId(gym)), ids(today.earlierNotMarked))
        assertEquals(listOf(occurrenceId(dentist)), ids(today.withTime))
    }

    @Test
    fun `AC-25 lists the open-for-the-day tasks Any time today by priority High first`() {
        val plan = shownToday(plants, laundry, dishes)

        val today = todayOf(plan)

        assertEquals(
            listOf(occurrenceId(dishes), occurrenceId(laundry), occurrenceId(plants)),
            ids(today.anyTime),
        )
    }

    @Test
    fun `AC-25 keeps fixed-time tasks out of Any time today and open tasks out of Nu og senere`() {
        val plan = shownToday(dentist, laundry)

        val today = todayOf(plan)

        assertTrue(today.anyTime.none { it.occurrenceId == occurrenceId(dentist) })
        assertTrue(today.withTime.none { it.occurrenceId == occurrenceId(laundry) })
    }

    @Test
    fun `AC-25 puts the tasks done today in the Done group and counts them`() {
        val plan =
            shown(
                listOf(dentist, laundry, dishes),
                listOf(
                    occurrenceOf(dentist, status = OccurrenceStatus.DONE),
                    occurrenceOf(laundry, status = OccurrenceStatus.DONE),
                    occurrenceOf(dishes),
                ),
            )

        val today = todayOf(plan)

        assertEquals(setOf(occurrenceId(dentist), occurrenceId(laundry)), ids(today.done).toSet())
        assertEquals(2, today.done.size)
        assertEquals(emptyList(), ids(today.withTime))
        assertEquals(listOf(occurrenceId(dishes)), ids(today.anyTime))
    }

    @Test
    fun `AC-25 leaves tasks done on another day out of the Done group`() {
        val yesterday = TODAY.plus(-1, DateTimeUnit.DAY)
        val plan =
            shown(
                listOf(laundry, dishes),
                listOf(
                    occurrenceOf(laundry, date = yesterday, status = OccurrenceStatus.DONE),
                    occurrenceOf(dishes, status = OccurrenceStatus.DONE),
                ),
            )

        val today = todayOf(plan)

        assertEquals(listOf(occurrenceId(dishes)), ids(today.done))
    }

    @Test
    fun `AC-25 shows only today's tasks and not those on other days`() {
        val tomorrow = TODAY.plus(1, DateTimeUnit.DAY)
        val plan =
            shown(
                listOf(laundry, dentist),
                listOf(occurrenceOf(laundry, date = tomorrow), occurrenceOf(dentist, date = tomorrow)),
            )

        val today = todayOf(plan)

        assertEquals(emptyList(), ids(today.withTime))
        assertEquals(emptyList(), ids(today.anyTime))
        assertEquals(emptyList(), ids(today.done))
    }

    @Test
    fun `AC-25 shows skipped and waiting tasks in none of the open groups`() {
        val plan =
            shown(
                listOf(laundry, dentist),
                listOf(
                    occurrenceOf(laundry, status = OccurrenceStatus.SKIPPED),
                    occurrenceOf(dentist, status = OccurrenceStatus.WAITING),
                ),
            )

        val today = todayOf(plan, nowOccurrenceId = occurrenceId(dentist))

        assertEquals(emptyList(), ids(today.withTime))
        assertEquals(emptyList(), ids(today.anyTime))
    }

    @Test
    fun `AC-25 gives each row the task and repeat date that Done needs`() {
        val plan = shownToday(laundry)

        val row = todayOf(plan).anyTime.single()

        assertEquals(laundry.id, row.taskId)
        assertEquals(TODAY, row.repeatDate)
        assertEquals(TODAY, row.date)
        assertEquals("Vasketøj", row.title)
    }

    @Test
    fun `AC-25 shows the anchor on an Anchored row`() {
        val plan = shownToday(medicine, dentist)

        val today = todayOf(plan)

        assertEquals(listOf(false, true), today.withTime.map { it.anchored })
    }

    @Test
    fun `AC-48 shows the title energy duration and note changed for this one time in the list`() {
        val changed =
            OccurrenceOverridesDto(title = "Vask kun hvidt", energy = 3, durationMinutes = 90, note = "Ny pose")
        val plan = shown(listOf(laundry), listOf(occurrenceOf(laundry, overrides = changed)))

        val row = todayOf(plan).anyTime.single()

        assertEquals("Vask kun hvidt", row.title)
        assertEquals(3, row.energy)
        assertEquals(90, row.durationMinutes)
        assertEquals("Ny pose", row.note)
    }

    @Test
    fun `AC-48 shows the series values where nothing was changed for this time`() {
        val changed = OccurrenceOverridesDto(title = "Vask kun hvidt")
        val plan = shown(listOf(laundry), listOf(occurrenceOf(laundry, overrides = changed)))

        val row = todayOf(plan).anyTime.single()

        assertEquals("Vask kun hvidt", row.title)
        assertEquals(laundry.energy, row.energy)
        assertEquals(laundry.durationMinutes, row.durationMinutes)
        assertNull(row.note)
    }

    @Test
    fun `AC-48 shows the changed title of the task happening now`() {
        val changed = OccurrenceOverridesDto(title = "Tandlæge – tag bussen")
        val plan = shown(listOf(dentist), listOf(occurrenceOf(dentist, overrides = changed)))

        val today = todayOf(plan, nowOccurrenceId = occurrenceId(dentist))

        assertEquals("Tandlæge – tag bussen", today.withTime.single().title)
    }
}
