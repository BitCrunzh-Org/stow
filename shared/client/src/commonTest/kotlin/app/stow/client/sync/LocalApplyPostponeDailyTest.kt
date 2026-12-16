package app.stow.client.sync

import app.stow.api.Action
import app.stow.api.CancelNearNextRepeatDto
import app.stow.api.OccurrenceDto
import app.stow.api.RepeatRuleDto
import app.stow.api.TaskDto
import app.stow.client.store.ServerCopy
import app.stow.client.store.StoreFixtures.MONDAY
import app.stow.client.store.StoreFixtures.TUESDAY
import app.stow.client.store.StoreFixtures.WEDNESDAY
import app.stow.client.store.StoreFixtures.occurrence
import app.stow.client.store.StoreFixtures.settings
import app.stow.client.store.StoreFixtures.task
import app.stow.domain.Now
import app.stow.domain.OccurrenceStatus
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * T-31a local apply of `PostponeToAnotherDay` for a task that repeats every
 * day (spec 003 AC-47 and AC-24 "Another day"; OQ-15 (b) #96), and the
 * guards T-31a names.
 *
 * The phone shows what the server will store (AC-13):
 * - "A task that repeats every day" has `RepeatRuleDto.Daily`,
 *   `RepeatRuleDto.EveryNDays(1)` or `RepeatRuleDto.Weekdays` with all seven
 *   weekdays. Such a postpone is shown as a skip of that one occurrence:
 *   status Skipped on its own day, nothing moves, the same shown plan
 *   `MarkSkipped` gives. Any other rule is postponed by the push rules.
 * - An Anchored task, or an occurrence that is not Planned (also Waiting and
 *   Missed), is left as it is, and the actions after it still apply (AC-16).
 * - An occurrence already on a later day is searched from the day after its
 *   own day.
 *
 * Scenario: Monday 14 December 2026, 15:00, in Copenhagen; school Monday to
 * Wednesday 08:00 to 14:00 (3 points) with an hour's rest; waking 08:00 to
 * 22:00; 8 energy points and 6 tasks a day. Brushing teeth (2 points, open
 * for the day) has a time on Monday and on Tuesday.
 */
class LocalApplyPostponeDailyTest {
    private val thursday = LocalDate(2026, 12, 17)
    private val friday = LocalDate(2026, 12, 18)
    private val mondayAfternoon = Now(MONDAY, LocalTime(15, 0))

    private fun repeating(rule: RepeatRuleDto): TaskDto =
        task("task-teeth", title = "Børste tænder").copy(
            repeat = rule,
            cancelNearNextRepeat = CancelNearNextRepeatDto.Off,
        )

    private fun copyOf(
        task: TaskDto,
        mondayStatus: OccurrenceStatus = OccurrenceStatus.PLANNED,
    ): ServerCopy =
        ServerCopy(
            tasks = listOf(task, task("task-dishes", title = "Opvask")),
            occurrences =
                listOf(
                    occurrence("occ-teeth-mon", task.id, MONDAY, mondayStatus),
                    occurrence("occ-teeth-tue", task.id, TUESDAY),
                    occurrence("occ-dishes-mon", "task-dishes"),
                ),
            moves = emptyList(),
            settings = settings(),
        )

    private val daily = copyOf(repeating(RepeatRuleDto.Daily))

    private fun shown(
        copy: ServerCopy,
        vararg unsent: Action,
    ): ShownPlan = LocalApply.shownPlan(copy, unsent.toList(), mondayAfternoon)

    private fun ShownPlan.occurrenceOf(
        taskId: String,
        repeatDate: LocalDate = MONDAY,
    ): OccurrenceDto = occurrences.single { it.taskId == taskId && it.repeatDate == repeatDate }

    private fun anotherDay(
        id: String,
        taskId: String = "task-teeth",
        repeatDate: LocalDate = MONDAY,
    ): Action = Action.PostponeToAnotherDay(id, taskId, repeatDate)

    // ---- a task that repeats every day is shown skipped ----

    @Test
    fun `AC-24 shows Another day on a daily task as skipped on its own day`() {
        val teeth = shown(daily, anotherDay("a1")).occurrenceOf("task-teeth")

        assertEquals(MONDAY, teeth.date)
        assertEquals(OccurrenceStatus.SKIPPED, teeth.status)
        assertEquals(0, teeth.moveCount)
    }

    @Test
    fun `AC-24 shows Another day on a daily task the same as Skip this time`() {
        val postponed = shown(daily, anotherDay("a1"))
        val skipped = shown(daily, Action.MarkSkipped("a1", "task-teeth", MONDAY))

        assertEquals(skipped, postponed)
    }

    @Test
    fun `AC-24 Another day on a daily task leaves tomorrows repeat and the rest of today`() {
        val plan = shown(daily, anotherDay("a1"))

        assertEquals(daily.occurrences[1], plan.occurrenceOf("task-teeth", TUESDAY))
        assertEquals(daily.occurrences[2], plan.occurrenceOf("task-dishes"))
        assertEquals(daily.moves, plan.moves)
    }

    @Test
    fun `AC-24 Another day on a later time of a daily task skips that time only`() {
        val plan = shown(daily, anotherDay("a1", repeatDate = TUESDAY))

        val tuesday = plan.occurrenceOf("task-teeth", TUESDAY)
        assertEquals(TUESDAY, tuesday.date)
        assertEquals(OccurrenceStatus.SKIPPED, tuesday.status)
        assertEquals(daily.occurrences[0], plan.occurrenceOf("task-teeth"))
    }

    @Test
    fun `AC-24 shows Another day on a task repeating every 1 day as skipped`() {
        val copy = copyOf(repeating(RepeatRuleDto.EveryNDays(1)))

        val teeth = shown(copy, anotherDay("a1")).occurrenceOf("task-teeth")

        assertEquals(MONDAY, teeth.date)
        assertEquals(OccurrenceStatus.SKIPPED, teeth.status)
    }

    @Test
    fun `AC-24 shows Another day on a task repeating on all seven weekdays as skipped`() {
        val copy = copyOf(repeating(RepeatRuleDto.Weekdays(DayOfWeek.entries.toList())))

        val teeth = shown(copy, anotherDay("a1")).occurrenceOf("task-teeth")

        assertEquals(MONDAY, teeth.date)
        assertEquals(OccurrenceStatus.SKIPPED, teeth.status)
    }

    // ---- tasks that do not repeat every day are still postponed ----

    @Test
    fun `AC-24 still postpones a task repeating on six weekdays to another day`() {
        // Every day but Tuesday, so Tuesday has no repeat of its own; Tuesday has room.
        val sixDays = repeating(RepeatRuleDto.Weekdays(DayOfWeek.entries - DayOfWeek.TUESDAY))
        val copy =
            copyOf(sixDays).let { it.copy(occurrences = it.occurrences.filter { o -> o.repeatDate != TUESDAY }) }

        val teeth = shown(copy, anotherDay("a1")).occurrenceOf("task-teeth")

        assertEquals(TUESDAY, teeth.date)
        assertEquals(OccurrenceStatus.PLANNED, teeth.status)
        assertEquals(1, teeth.moveCount)
    }

    // ---- the guards come before the skip ----

    @Test
    fun `AC-24 never skips an Anchored daily task through Another day`() {
        val copy = copyOf(repeating(RepeatRuleDto.Daily).copy(anchored = true))

        val plan = shown(copy, anotherDay("a1"))

        assertEquals(copy.occurrences, plan.occurrences)
    }

    @Test
    fun `AC-47 leaves out Another day on a daily task already done and still applies the next action`() {
        val copy = copyOf(repeating(RepeatRuleDto.Daily), mondayStatus = OccurrenceStatus.DONE)

        val plan = shown(copy, anotherDay("a1"), anotherDay("a2", taskId = "task-dishes"))

        assertEquals(OccurrenceStatus.DONE, plan.occurrenceOf("task-teeth").status)
        assertEquals(TUESDAY, plan.occurrenceOf("task-dishes").date, "the next postpone still applies")
    }

    @Test
    fun `AC-47 leaves out Another day on a daily task on the waiting list`() {
        val waiting =
            occurrence("occ-teeth-mon", "task-teeth", MONDAY, OccurrenceStatus.WAITING)
                .copy(waitingSince = LocalDateTime(2026, 12, 13, 22, 0))
        val copy = daily.copy(occurrences = listOf(waiting) + daily.occurrences.drop(1))

        val plan = shown(copy, anotherDay("a1"))

        assertEquals(waiting, plan.occurrenceOf("task-teeth"))
    }

    @Test
    fun `AC-47 leaves out Another day on a missed daily task`() {
        val copy = copyOf(repeating(RepeatRuleDto.Daily), mondayStatus = OccurrenceStatus.MISSED)

        val plan = shown(copy, anotherDay("a1"))

        assertEquals(copy.occurrences, plan.occurrences)
    }

    @Test
    fun `AC-47 leaves out Another day on a one-off task on the waiting list`() {
        val waiting =
            occurrence("occ-dishes-mon", "task-dishes", MONDAY, OccurrenceStatus.WAITING)
                .copy(waitingSince = LocalDateTime(2026, 12, 13, 22, 0))
        val copy = daily.copy(occurrences = daily.occurrences.take(2) + waiting)

        val plan = shown(copy, anotherDay("a1", taskId = "task-dishes"))

        assertEquals(waiting, plan.occurrenceOf("task-dishes"))
    }

    @Test
    fun `AC-47 leaves out Another day on a missed one-off task`() {
        val missed = occurrence("occ-dishes-mon", "task-dishes", MONDAY, OccurrenceStatus.MISSED)
        val copy = daily.copy(occurrences = daily.occurrences.take(2) + missed)

        val plan = shown(copy, anotherDay("a1", taskId = "task-dishes"))

        assertEquals(missed, plan.occurrenceOf("task-dishes"))
    }

    @Test
    fun `AC-47 a second Another day on a daily task is left out and the next action still applies`() {
        val plan = shown(daily, anotherDay("a1"), anotherDay("a2"), anotherDay("a3", taskId = "task-dishes"))

        assertEquals(OccurrenceStatus.SKIPPED, plan.occurrenceOf("task-teeth").status)
        assertEquals(TUESDAY, plan.occurrenceOf("task-dishes").date)
    }

    // ---- an occurrence already on a later day ----

    @Test
    fun `AC-47 shows a task already on Wednesday postponed from Thursday on`() {
        // Tuesday has room too, but the task already sits on Wednesday.
        val laundry = task("task-laundry", date = WEDNESDAY)
        val copy =
            ServerCopy(
                tasks = listOf(laundry),
                occurrences = listOf(occurrence("occ-laundry-wed", "task-laundry", WEDNESDAY)),
                moves = emptyList(),
                settings = settings(),
            )

        val moved = shown(copy, anotherDay("a1", taskId = "task-laundry", repeatDate = WEDNESDAY))

        assertEquals(thursday, moved.occurrenceOf("task-laundry", WEDNESDAY).date)
    }

    @Test
    fun `AC-47 shows a task moved to Thursday and postponed again on Friday`() {
        val laundry = task("task-laundry")
        val onThursday = occurrence("occ-laundry-mon", "task-laundry").copy(date = thursday, moveCount = 1)
        val copy = ServerCopy(listOf(laundry), listOf(onThursday), emptyList(), settings())

        val moved = shown(copy, anotherDay("a1", taskId = "task-laundry"))

        assertEquals(friday, moved.occurrenceOf("task-laundry").date)
    }
}
