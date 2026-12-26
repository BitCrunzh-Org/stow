package app.stow.client.views

import app.stow.api.Action
import app.stow.api.NextDetailsDto
import app.stow.api.OccurrenceOverridesDto
import app.stow.api.ViewSettingsDto
import app.stow.client.store.StoreFixtures
import app.stow.client.sync.ShownPlan
import app.stow.client.views.TodayFixtures.TODAY
import app.stow.client.views.TodayFixtures.fixedTask
import app.stow.client.views.TodayFixtures.occurrenceId
import app.stow.client.views.TodayFixtures.occurrenceOf
import app.stow.client.views.TodayFixtures.openTask
import app.stow.client.views.TodayFixtures.shown
import app.stow.client.views.TodayFixtures.shownToday
import app.stow.client.views.TodayFixtures.todayOf
import app.stow.domain.MissedTasks
import app.stow.domain.Now
import app.stow.domain.OccurrenceStatus
import app.stow.domain.Priority
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalTime
import kotlinx.datetime.minus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * T-11 Next task view logic (spec 003 AC-22, AC-23; Views "Next task view").
 *
 * Intended API (plan 003 "views/NextTask.kt", names chosen here), package
 * `app.stow.client.views`, pure, no I/O, time passed in:
 * - `object NextTask { fun of(plan: ShownPlan, now: Now, snoozes: List<LocalSnooze> = emptyList()): Next;
 *   fun done(row: TodayRow): Action.MarkDone }`
 * - `data class Next(task: TodayRow?, then: TodayRow?, doneCount: Int?, details: NextDetailsDto)`
 *   — [task] null means "Nothing more today"; [then] is the task that would
 *   come next once [task] is done, null when the "Then:" detail is off or
 *   there is none; [doneCount] is today's Done occurrences, null while the
 *   Done count detail is off; [details] are the Next view's switches
 *   (the *Views* defaults when the plan has no view settings).
 * - `data class LocalSnooze(occurrenceId: String, date: LocalDate, until: LocalTime)`
 *   — "Later today" on a task open for the day (AC-24, OQ-3 a); the phone
 *   keeps these (table `local_snooze`), this logic only reads them.
 *
 * Readings chosen where the spec is open:
 * - A fixed-time task's due time is its postponed time when it has one, else
 *   its time; rule 1 holds from 30 minutes before the due time up to the end
 *   of the grace period after the due time and the task's duration, whatever is
 *   chosen for missed tasks (AC-41a; 30 minutes without plan settings).
 * - Several rule-1 tasks: the earliest due time first.
 * - A fixed-time task past its grace period and still Planned is not shown.
 * - "Then:" is the task Next would show with the shown task left out.
 *
 * Scenario: see [TodayFixtures]; today is Tuesday 15 December 2026, grace
 * period 30 minutes; tasks take 30 minutes unless a test says otherwise.
 */
class NextTaskTest {
    private val dentist = fixedTask("dentist", LocalTime(15, 20), title = "Tandlæge")
    private val medicine = fixedTask("medicine", LocalTime(20, 0), title = "Medicin", anchored = true)
    private val call = fixedTask("call", LocalTime(17, 30), title = "Ring til mor")
    private val laundry = openTask("laundry", title = "Vasketøj")
    private val dishes = openTask("dishes", title = "Opvask", priority = Priority.HIGH)

    private fun at(
        hour: Int,
        minute: Int = 0,
    ): Now = Now(TODAY, LocalTime(hour, minute))

    private fun next(
        plan: ShownPlan,
        now: Now,
        snoozes: List<LocalSnooze> = emptyList(),
    ): Next = NextTask.of(plan, now, snoozes)

    private val thenAndCountOn = ViewSettingsDto(next = NextDetailsDto(thenLine = true, doneCount = true))

    // AC-22 which task is next

    @Test
    fun `AC-22 shows a fixed-time task due within 30 minutes before an open task`() {
        val plan = shownToday(dentist, dishes)

        assertEquals(occurrenceId(dentist), next(plan, at(14, 50)).task?.occurrenceId)
    }

    @Test
    fun `AC-22 shows a fixed-time task due exactly now`() {
        val plan = shownToday(dentist, dishes)

        assertEquals(occurrenceId(dentist), next(plan, at(15, 20)).task?.occurrenceId)
    }

    @Test
    fun `AC-22 shows the open task while a fixed-time task is more than 30 minutes away`() {
        val plan = shownToday(dentist, dishes)

        assertEquals(occurrenceId(dishes), next(plan, at(14, 49)).task?.occurrenceId)
    }

    @Test
    fun `AC-22 keeps showing a fixed-time task past its time while in its grace period`() {
        val plan = shownToday(dentist, dishes)

        assertEquals(occurrenceId(dentist), next(plan, at(16, 20)).task?.occurrenceId)
    }

    @Test
    fun `AC-22 stops showing a fixed-time task once its grace period has passed`() {
        val plan = shownToday(dentist, dishes)

        assertEquals(occurrenceId(dishes), next(plan, at(16, 21)).task?.occurrenceId)
    }

    @Test
    fun `AC-22 counts the duration and the grace period from the postponed time`() {
        val postponed = occurrenceOf(dentist).copy(postponedTo = LocalTime(16, 0))
        val plan = shown(listOf(dentist, dishes), listOf(postponed, occurrenceOf(dishes)))

        assertEquals(occurrenceId(dentist), next(plan, at(16, 50)).task?.occurrenceId)
    }

    @Test
    fun `AC-22 waits for a postponed time more than 30 minutes away`() {
        val postponed = occurrenceOf(dentist).copy(postponedTo = LocalTime(16, 20))
        val plan = shown(listOf(dentist, dishes), listOf(postponed, occurrenceOf(dishes)))

        assertEquals(occurrenceId(dishes), next(plan, at(15, 30)).task?.occurrenceId)
    }

    @Test
    fun `AC-22 uses the grace period from the plan settings`() {
        val settings = StoreFixtures.settings().copy(gracePeriodMinutes = 15)
        val plan = shown(listOf(dentist, dishes), listOf(occurrenceOf(dentist), occurrenceOf(dishes)), settings)

        // 15:20, 30 minutes long and 15 minutes of grace: until 16:05.
        assertEquals(occurrenceId(dentist), next(plan, at(16, 5)).task?.occurrenceId)
        assertEquals(occurrenceId(dishes), next(plan, at(16, 6)).task?.occurrenceId)
    }

    @Test
    fun `AC-22 AC-41a a long task stays Next until its duration and the grace period have passed`() {
        val exam = fixedTask("exam", LocalTime(9, 0), durationMinutes = 180)
        val plan = shownToday(exam, dishes)

        assertEquals(occurrenceId(exam), next(plan, at(12, 30)).task?.occurrenceId)
        assertEquals(occurrenceId(dishes), next(plan, at(12, 31)).task?.occurrenceId)
    }

    @Test
    fun `AC-22 AC-41a the duration changed for this time counts for how long a task stays Next`() {
        val longer = occurrenceOf(dentist, overrides = OccurrenceOverridesDto(durationMinutes = 90))
        val plan = shown(listOf(dentist, dishes), listOf(longer, occurrenceOf(dishes)))

        assertEquals(occurrenceId(dentist), next(plan, at(17, 20)).task?.occurrenceId)
        assertEquals(occurrenceId(dishes), next(plan, at(17, 21)).task?.occurrenceId)
    }

    @Test
    fun `AC-22 AC-41a a task stays Next as long whatever is chosen for missed tasks`() {
        MissedTasks.entries.forEach { choice ->
            val settings = StoreFixtures.settings().copy(missedTasks = choice)
            val occurrences = listOf(occurrenceOf(dentist), occurrenceOf(dishes))
            val plan = shown(listOf(dentist, dishes), occurrences, settings)

            assertEquals(occurrenceId(dentist), next(plan, at(16, 20)).task?.occurrenceId, "$choice")
            assertEquals(occurrenceId(dishes), next(plan, at(16, 21)).task?.occurrenceId, "$choice")
        }
    }

    @Test
    fun `AC-22 AC-41a the grace period is 30 minutes before there are plan settings`() {
        val occurrences = listOf(occurrenceOf(dentist), occurrenceOf(dishes))
        val plan = shown(listOf(dentist, dishes), occurrences, settings = null)

        assertEquals(occurrenceId(dentist), next(plan, at(16, 20)).task?.occurrenceId)
        assertEquals(occurrenceId(dishes), next(plan, at(16, 21)).task?.occurrenceId)
    }

    @Test
    fun `AC-22 shows the earliest of two fixed-time tasks that are both due`() {
        val walk = fixedTask("walk", LocalTime(15, 0), title = "Gåtur")
        val plan = shownToday(dentist, walk)

        assertEquals(occurrenceId(walk), next(plan, at(15, 10)).task?.occurrenceId)
    }

    @Test
    fun `AC-22 shows the open task with the highest priority`() {
        val plan = shownToday(laundry, dishes)

        assertEquals(occurrenceId(dishes), next(plan, at(10)).task?.occurrenceId)
    }

    @Test
    fun `AC-22 picks the same open task Today lists first under Any time`() {
        val plants = openTask("plants", priority = Priority.LOW)
        val bills = openTask("bills")
        val plan = shownToday(plants, laundry, bills)

        assertEquals(todayOf(plan, at(10)).anyTime.first().occurrenceId, next(plan, at(10)).task?.occurrenceId)
    }

    @Test
    fun `AC-22 shows the next fixed-time task later today when nothing is open`() {
        val plan = shownToday(medicine, call)

        val shownTask = next(plan, at(10)).task

        assertEquals(occurrenceId(call), shownTask?.occurrenceId)
        assertEquals(LocalTime(17, 30), shownTask?.time)
    }

    @Test
    fun `AC-22 shows an Anchored task with its anchor flag`() {
        val plan = shownToday(medicine)

        assertEquals(true, next(plan, at(19, 45)).task?.anchored)
    }

    @Test
    fun `AC-22 ignores tasks on other days and tasks not Planned`() {
        val tomorrow = TODAY.minus(-1, DateTimeUnit.DAY)
        val plan =
            shown(
                listOf(dishes, laundry, call),
                listOf(
                    occurrenceOf(dishes, status = OccurrenceStatus.SKIPPED),
                    occurrenceOf(laundry, date = tomorrow),
                    occurrenceOf(call),
                ),
            )

        assertEquals(occurrenceId(call), next(plan, at(10)).task?.occurrenceId)
    }

    @Test
    fun `AC-22 shows the Then line with the task that comes after`() {
        val plan = shownToday(dentist, dishes, laundry, viewSettings = thenAndCountOn)

        val shownNext = next(plan, at(15, 0))

        assertEquals(occurrenceId(dentist), shownNext.task?.occurrenceId)
        assertEquals(occurrenceId(dishes), shownNext.then?.occurrenceId)
    }

    @Test
    fun `AC-22 shows no Then line while that detail is off by default`() {
        val plan = shownToday(dentist, dishes)

        val shownNext = next(plan, at(15, 0))

        assertNull(shownNext.then)
        assertEquals(NextDetailsDto(), shownNext.details)
    }

    @Test
    fun `AC-22 shows no Then line when the shown task is the last one`() {
        val plan = shownToday(dishes, viewSettings = thenAndCountOn)

        assertNull(next(plan, at(10)).then)
    }

    @Test
    fun `AC-22 passes the Next detail switches from the synced view settings`() {
        val details = NextDetailsDto(time = false, energy = true)
        val plan = shownToday(dishes, viewSettings = ViewSettingsDto(next = details))

        assertEquals(details, next(plan, at(10)).details)
    }

    // AC-23 Done and nothing left

    @Test
    fun `AC-23 Done sends MarkDone for the shown task`() {
        val plan = shownToday(dishes)
        val row = next(plan, at(10)).task!!

        assertEquals(Action.MarkDone("", dishes.id, TODAY), NextTask.done(row))
    }

    @Test
    fun `AC-23 slides in the next task once the shown one is done`() {
        val done = occurrenceOf(dishes, status = OccurrenceStatus.DONE)
        val plan = shown(listOf(dishes, laundry), listOf(done, occurrenceOf(laundry)))

        assertEquals(occurrenceId(laundry), next(plan, at(10)).task?.occurrenceId)
    }

    @Test
    fun `AC-23 shows nothing more today when every task is done`() {
        val done = OccurrenceStatus.DONE
        val occurrences = listOf(occurrenceOf(dishes, status = done), occurrenceOf(call, status = done))
        val plan = shown(listOf(dishes, call), occurrences)

        assertNull(next(plan, at(10)).task)
    }

    @Test
    fun `AC-23 shows nothing more today when the only fixed-time task left is past its grace period`() {
        val plan = shownToday(dentist)

        assertNull(next(plan, at(18)).task)
    }

    @Test
    fun `AC-23 counts the tasks done today when the Done count detail is on`() {
        val bills = openTask("bills")
        val plan =
            shown(
                listOf(dishes, laundry, bills, call),
                listOf(
                    occurrenceOf(dishes, status = OccurrenceStatus.DONE),
                    occurrenceOf(laundry, status = OccurrenceStatus.DONE),
                    occurrenceOf(bills, status = OccurrenceStatus.SKIPPED),
                    occurrenceOf(call, date = TODAY.minus(1, DateTimeUnit.DAY), status = OccurrenceStatus.DONE),
                ),
                viewSettings = thenAndCountOn,
            )

        val shownNext = next(plan, at(10))

        assertNull(shownNext.task)
        assertEquals(2, shownNext.doneCount)
    }

    @Test
    fun `AC-23 gives no done count while that detail is off by default`() {
        val plan = shown(listOf(dishes), listOf(occurrenceOf(dishes, status = OccurrenceStatus.DONE)))

        assertNull(next(plan, at(10)).doneCount)
    }

    // AC-24 local snooze of a task open for the day (OQ-3 a)

    @Test
    fun `AC-24 keeps a snoozed open task out of Next until the chosen time`() {
        val plan = shownToday(dishes, laundry)
        val snooze = LocalSnooze(occurrenceId(dishes), TODAY, LocalTime(11, 0))

        assertEquals(occurrenceId(laundry), next(plan, at(10, 59), listOf(snooze)).task?.occurrenceId)
    }

    @Test
    fun `AC-24 brings a snoozed open task back at the chosen time`() {
        val plan = shownToday(dishes, laundry)
        val snooze = LocalSnooze(occurrenceId(dishes), TODAY, LocalTime(11, 0))

        assertEquals(occurrenceId(dishes), next(plan, at(11, 0), listOf(snooze)).task?.occurrenceId)
    }

    @Test
    fun `AC-24 ignores a snooze left from an earlier day`() {
        val plan = shownToday(dishes, laundry)
        val snooze = LocalSnooze(occurrenceId(dishes), TODAY.minus(1, DateTimeUnit.DAY), LocalTime(23, 0))

        assertEquals(occurrenceId(dishes), next(plan, at(10), listOf(snooze)).task?.occurrenceId)
    }

    @Test
    fun `AC-24 leaves a snoozed open task out of the Then line too`() {
        val plan = shownToday(dentist, dishes, laundry, viewSettings = thenAndCountOn)
        val snooze = LocalSnooze(occurrenceId(dishes), TODAY, LocalTime(18, 0))

        assertEquals(occurrenceId(laundry), next(plan, at(15), listOf(snooze)).then?.occurrenceId)
    }
}
