package app.stow.client.views

import app.stow.api.Action
import app.stow.api.MoveReasonDto
import app.stow.api.MoveTargetDto
import app.stow.api.OccurrenceDto
import app.stow.api.OccurrenceOverridesDto
import app.stow.api.TaskDto
import app.stow.client.sync.ShownPlan
import app.stow.client.views.TodayFixtures.TODAY
import app.stow.client.views.TodayFixtures.afternoon
import app.stow.client.views.TodayFixtures.occurrenceOf
import app.stow.client.views.TodayFixtures.openTask
import app.stow.client.views.WeekFixtures.FRIDAY
import app.stow.client.views.WeekFixtures.daysAgo
import app.stow.client.views.WeekFixtures.move
import app.stow.client.views.WeekFixtures.plan
import app.stow.client.views.WeekFixtures.slot
import app.stow.domain.OccurrenceStatus
import app.stow.domain.Priority
import app.stow.domain.TaskType
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * T-13 Waiting and expired lists (spec 003 AC-32, AC-33; plan 003
 * "views/Lists.kt"; Tasks "Waiting list", "Expired tasks"; OQ-5 answer c).
 *
 * Intended API (names chosen here):
 * - `Lists.waiting(plan): List<WaitingEntry>`: every Waiting occurrence, the
 *   longest waiting first. `WaitingEntry(occurrenceId, taskId, repeatDate,
 *   title, waitingSince: LocalDateTime?)`; [title] is the one changed for
 *   this time if any (AC-48).
 * - `Lists.place(entry, date): Action.MoveByHand` (the task's time, null when
 *   open for the day) and `Lists.letGo(entry): Action.MarkSkipped`.
 * - `Lists.expired(plan, now, filter = ExpiredFilter()): List<ExpiredEntry>`:
 *   Expired and Cancelled occurrences whose date is on or after today minus
 *   30 days, newest date first. `ExpiredEntry(occurrenceId, taskId,
 *   repeatDate, title, type, priority, reason: ExpiredReason, date)`.
 *   Reason: Expired -> `ExpiredReason.DoneByPassed`; Cancelled -> from the
 *   task's latest move to Cancelled: `ExpiredReason.NearNextRepeat(nextDate)`
 *   or `ExpiredReason.NextRepeatArrived`. Each reason has a
 *   `kind: ExpiredReasonKind` (DONE_BY_PASSED, NEAR_NEXT_REPEAT,
 *   NEXT_REPEAT_ARRIVED).
 * - `ExpiredFilter(types: Set<TaskType> = emptySet(), priorities:
 *   Set<Priority> = emptySet(), reasons: Set<ExpiredReasonKind> = emptySet(),
 *   from: LocalDate? = null, to: LocalDate? = null)`: an empty set lets all
 *   through; dates are inclusive; all parts must match.
 * - `Lists.replan(entry): Action.ReplanExpired`. There is no "Let it go" for
 *   expired entries (OQ-5 c).
 *
 * Scenario: see [WeekFixtures]; today is Tuesday 15 December 2026 at 15:00.
 */
class ListsTest {
    private val photos = openTask("photos", title = "Sorter billeder", priority = Priority.LOW)
    private val windows = openTask("windows", title = "Vask vinduer")

    private fun waiting(
        task: TaskDto,
        since: LocalDateTime,
    ): OccurrenceDto = occurrenceOf(task, daysAgo(3), status = OccurrenceStatus.WAITING).copy(waitingSince = since)

    // Waiting list (AC-32)

    @Test
    fun `AC-32 lists each waiting task with since when it has waited longest first`() {
        val plan =
            plan(
                listOf(photos, windows),
                listOf(
                    waiting(windows, LocalDateTime(2026, 12, 14, 9, 0)),
                    waiting(photos, LocalDateTime(2026, 12, 10, 18, 0)),
                ),
            )

        val entries = Lists.waiting(plan)

        assertEquals(listOf("Sorter billeder", "Vask vinduer"), entries.map { it.title })
        assertEquals(
            listOf(LocalDateTime(2026, 12, 10, 18, 0), LocalDateTime(2026, 12, 14, 9, 0)),
            entries.map { it.waitingSince },
        )
    }

    @Test
    fun `AC-32 shows the title changed for this one time on the waiting list`() {
        val changed =
            waiting(photos, LocalDateTime(2026, 12, 10, 18, 0))
                .copy(overrides = OccurrenceOverridesDto(title = "Sorter 20 billeder"))

        val entries = Lists.waiting(plan(listOf(photos), listOf(changed)))

        assertEquals(listOf("Sorter 20 billeder"), entries.map { it.title })
    }

    @Test
    fun `AC-32 counts the waiting tasks for the Waiting line`() {
        val plan =
            plan(
                listOf(photos, windows),
                listOf(
                    waiting(photos, LocalDateTime(2026, 12, 10, 18, 0)),
                    waiting(windows, LocalDateTime(2026, 12, 14, 9, 0)),
                    occurrenceOf(windows, TODAY),
                ),
            )

        assertEquals(2, WeekModel.of(plan, afternoon).waitingCount)
    }

    @Test
    fun `AC-32 hides the Waiting line when no task waits`() {
        val plan = plan(listOf(photos), listOf(occurrenceOf(photos, TODAY)))

        assertEquals(emptyList(), Lists.waiting(plan))
        assertEquals(0, WeekModel.of(plan, afternoon).waitingCount)
    }

    @Test
    fun `AC-32 places a waiting task on a day by hand`() {
        val occurrence = waiting(photos, LocalDateTime(2026, 12, 10, 18, 0))
        val entry = Lists.waiting(plan(listOf(photos), listOf(occurrence))).single()

        assertEquals(Action.MoveByHand("", photos.id, daysAgo(3), FRIDAY, null), Lists.place(entry, FRIDAY))
    }

    @Test
    fun `AC-32 lets a waiting task go by skipping it`() {
        val occurrence = waiting(photos, LocalDateTime(2026, 12, 10, 18, 0))
        val entry = Lists.waiting(plan(listOf(photos), listOf(occurrence))).single()

        assertEquals(Action.MarkSkipped("", photos.id, daysAgo(3)), Lists.letGo(entry))
    }

    // Expired list (AC-33)

    private val tax = openTask("tax", title = "Selvangivelse", priority = Priority.HIGH)
    private val hoover = openTask("hoover", title = "Støvsug")
    private val plants =
        openTask("plants", title = "Vand planter", priority = Priority.LOW).copy(type = TaskType.DAILY_CARE)

    /** Tax expired 2 days ago (Done by passed). */
    private val taxExpired = occurrenceOf(tax, daysAgo(2), status = OccurrenceStatus.EXPIRED)

    /** Hoovering cancelled 5 days ago as the next repeat on Monday 14 December was near. */
    private val hooverCancelled = occurrenceOf(hoover, daysAgo(5), status = OccurrenceStatus.CANCELLED)

    /** Plants cancelled 9 days ago while waiting, as the next repeat arrived. */
    private val plantsCancelled = occurrenceOf(plants, daysAgo(9), status = OccurrenceStatus.CANCELLED)

    private val expiredPlan: ShownPlan =
        plan(
            listOf(tax, hoover, plants),
            listOf(taxExpired, hooverCancelled, plantsCancelled),
            moves =
                listOf(
                    move(1, hoover, from = daysAgo(7), to = slot(daysAgo(5))),
                    move(2, hoover, daysAgo(5), MoveTargetDto.Cancelled, MoveReasonDto.NearNextRepeat(daysAgo(1))),
                    move(3, plants, daysAgo(9), MoveTargetDto.Cancelled, MoveReasonDto.NextRepeatArrived),
                    move(4, tax, daysAgo(2), MoveTargetDto.Expired, MoveReasonDto.DoneByPassed),
                ),
        )

    private fun expired(filter: ExpiredFilter = ExpiredFilter()) = Lists.expired(expiredPlan, afternoon, filter)

    private fun titles(entries: List<ExpiredEntry>): List<String> = entries.map { it.title }

    @Test
    fun `AC-33 lists an Expired task as Done by passed with its date`() {
        val entry = expired().single { it.taskId == tax.id }

        assertEquals(ExpiredReason.DoneByPassed, entry.reason)
        assertEquals(daysAgo(2), entry.date)
        assertEquals(ExpiredReasonKind.DONE_BY_PASSED, entry.reason.kind)
    }

    @Test
    fun `AC-33 lists a task cancelled as the next repeat was near with the day of the next one`() {
        val entry = expired().single { it.taskId == hoover.id }

        assertEquals(ExpiredReason.NearNextRepeat(daysAgo(1)), entry.reason)
        assertEquals(daysAgo(5), entry.date)
    }

    @Test
    fun `AC-33 lists a task cancelled because the next repeat arrived`() {
        val entry = expired().single { it.taskId == plants.id }

        assertEquals(ExpiredReason.NextRepeatArrived, entry.reason)
        assertEquals(ExpiredReasonKind.NEXT_REPEAT_ARRIVED, entry.reason.kind)
    }

    @Test
    fun `AC-33 lists the newest entries first`() {
        assertEquals(listOf("Selvangivelse", "Støvsug", "Vand planter"), titles(expired()))
    }

    @Test
    fun `AC-33 leaves Missed Anchored tasks and other statuses off the list`() {
        val others =
            listOf(
                OccurrenceStatus.MISSED,
                OccurrenceStatus.PLANNED,
                OccurrenceStatus.DONE,
                OccurrenceStatus.SKIPPED,
                OccurrenceStatus.WAITING,
            ).mapIndexed { index, status -> occurrenceOf(hoover, daysAgo(index + 1), status = status) }

        assertEquals(emptyList(), Lists.expired(plan(listOf(hoover), others), afternoon))
    }

    @Test
    fun `AC-33 keeps entries from the last 30 days`() {
        val old = occurrenceOf(tax, daysAgo(30), status = OccurrenceStatus.EXPIRED)

        assertEquals(listOf(daysAgo(30)), Lists.expired(plan(listOf(tax), listOf(old)), afternoon).map { it.date })
    }

    @Test
    fun `AC-33 drops entries older than 30 days from the list and the line`() {
        val old = occurrenceOf(tax, daysAgo(31), status = OccurrenceStatus.EXPIRED)
        val plan = plan(listOf(tax), listOf(old))

        assertEquals(emptyList(), Lists.expired(plan, afternoon))
        assertEquals(0, WeekModel.of(plan, afternoon).expiredCount)
    }

    @Test
    fun `AC-33 counts the expired entries for the Expired line`() {
        assertEquals(3, WeekModel.of(expiredPlan, afternoon).expiredCount)
    }

    @Test
    fun `AC-33 hides the Expired line when the list is empty`() {
        val plan = plan(listOf(tax), listOf(occurrenceOf(tax, TODAY)))

        assertEquals(0, WeekModel.of(plan, afternoon).expiredCount)
    }

    @Test
    fun `AC-33 filters the expired list by type`() {
        assertEquals(listOf("Vand planter"), titles(expired(ExpiredFilter(types = setOf(TaskType.DAILY_CARE)))))
    }

    @Test
    fun `AC-33 filters the expired list by priority`() {
        val filter = ExpiredFilter(priorities = setOf(Priority.HIGH, Priority.NORMAL))

        assertEquals(listOf("Selvangivelse", "Støvsug"), titles(expired(filter)))
    }

    @Test
    fun `AC-33 filters the expired list by reason`() {
        val filter = ExpiredFilter(reasons = setOf(ExpiredReasonKind.NEAR_NEXT_REPEAT))

        assertEquals(listOf("Støvsug"), titles(expired(filter)))
    }

    @Test
    fun `AC-33 filters the expired list by a date range including both ends`() {
        val filter = ExpiredFilter(from = daysAgo(9), to = daysAgo(5))

        assertEquals(listOf("Støvsug", "Vand planter"), titles(expired(filter)))
    }

    @Test
    fun `AC-33 shows only entries that match every filter`() {
        val filter = ExpiredFilter(types = setOf(TaskType.HOUSEHOLD), priorities = setOf(Priority.LOW))

        assertEquals(emptyList(), expired(filter))
    }

    @Test
    fun `AC-33 re-plans an expired task by hand`() {
        val entry = expired().single { it.taskId == tax.id }

        assertEquals(Action.ReplanExpired("", tax.id, daysAgo(2)), Lists.replan(entry))
    }

    @Test
    fun `AC-33 gives the type and priority of each entry`() {
        val entry = expired().single { it.taskId == plants.id }

        assertEquals(TaskType.DAILY_CARE, entry.type)
        assertEquals(Priority.LOW, entry.priority)
        assertEquals(LocalDate(2026, 12, 6), entry.repeatDate)
    }
}
