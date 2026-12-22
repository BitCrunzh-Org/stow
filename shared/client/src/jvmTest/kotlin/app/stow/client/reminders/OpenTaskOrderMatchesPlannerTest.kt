package app.stow.client.reminders

import app.stow.api.OccurrenceDto
import app.stow.api.OccurrenceOverridesDto
import app.stow.api.TaskDto
import app.stow.api.toDomain
import app.stow.client.reminders.OpenTaskFixtures.ON
import app.stow.client.reminders.OpenTaskFixtures.open
import app.stow.client.reminders.OpenTaskFixtures.openTaskReminders
import app.stow.client.reminders.OpenTaskFixtures.wakingOn
import app.stow.client.reminders.ReminderFixtures.THURSDAY
import app.stow.client.reminders.ReminderFixtures.at
import app.stow.client.reminders.ReminderFixtures.occurrenceOf
import app.stow.client.reminders.ReminderFixtures.plan
import app.stow.domain.Occurrence
import app.stow.domain.Priority
import app.stow.domain.Task
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

/** One plan row: an occurrence and its task. */
private typealias Row = Pair<OccurrenceDto, TaskDto>

/**
 * T-6b: the order in which tasks without a time take their reminder slots
 * (spec 004 AC-4a: higher task priority first, then "the planner's order")
 * is pinned to the planner's own `placementOrder` (shared/planner
 * `Order.kt`, slice 001 AC-15), so the phone's copy of those rules cannot
 * drift from the planner's.
 *
 * `placementOrder` is internal to shared/planner, so this JVM-only test
 * reaches it by reflection (an internal top-level function compiles to a
 * public static method of `OrderKt`). The planner's last keys, the planned
 * date and time, are equal for tasks open on the same day, and the planner
 * then keeps the input order; the occurrences are handed to it in
 * occurrence-id order, which is the tie-break the phone uses (AC-8).
 *
 * Scenario: open tasks on Thursday 17 December with mixed priority, Done by
 * dates (some ignored by their occurrence), times moved and energy (some
 * changed for only this time); waking hours 06:00 to 23:30 on Thursday, the
 * bundle at 06:00 and it is 05:00, so every task gets a slot and the order
 * of the slots is the order of the tasks.
 */
class OpenTaskOrderMatchesPlannerTest {
    private val doneByChoices = listOf(null, THURSDAY, LocalDate(2026, 12, 19), LocalDate(2026, 12, 24))

    @Test
    fun `AC-4a gives the slots in the planner's placement order for a hand-picked mix of tasks`() {
        val rows =
            listOf(
                row("a", Priority.LOW),
                row("b", Priority.HIGH),
                row("c", Priority.NORMAL, doneBy = LocalDate(2026, 12, 24)),
                row("d", Priority.NORMAL, doneBy = LocalDate(2026, 12, 19)),
                row("e", Priority.NORMAL, doneBy = LocalDate(2026, 12, 19)).ignoringDoneBy(),
                row("f", Priority.NORMAL).moved(3),
                row("g", Priority.NORMAL).moved(1),
                row("h", Priority.NORMAL, energy = 1),
                row("i", Priority.NORMAL, energy = 3),
                row("j", Priority.NORMAL, energy = 3, energyThisTime = 1),
                row("k", Priority.NORMAL),
                row("l", Priority.HIGH, doneBy = THURSDAY).moved(2),
                row("m", Priority.HIGH, doneBy = THURSDAY, energy = 1).moved(2),
            )

        assertEquals(plannerOrder(rows), phoneOrder(rows))
    }

    @Test
    fun `AC-4a gives the slots in the planner's placement order for many mixes of tasks`() {
        (1..25).forEach { seed ->
            val rows = randomRows(Random(seed))

            assertEquals(plannerOrder(rows), phoneOrder(rows), "seed $seed")
        }
    }

    private fun row(
        name: String,
        priority: Priority,
        doneBy: LocalDate? = null,
        energy: Int = 2,
        energyThisTime: Int? = null,
    ): Row {
        val task = open(name, priority = priority).copy(doneBy = doneBy, energy = energy)
        val overrides = energyThisTime?.let { OccurrenceOverridesDto(energy = it) }
        return occurrenceOf(task, overrides = overrides) to task
    }

    /** [this] row with an occurrence moved [times] times. */
    private fun Row.moved(times: Int): Row = first.copy(moveCount = times) to second

    /** [this] row with an occurrence that ignores its task's Done by date when [ignores] is true. */
    private fun Row.ignoringDoneBy(ignores: Boolean = true): Row = first.copy(ignoresDoneBy = ignores) to second

    private fun randomRows(random: Random): List<Row> =
        (0 until TASKS_PER_MIX)
            .map { index ->
                row(
                    name = "t" + index.toString().padStart(2, '0'),
                    priority = Priority.entries.random(random),
                    doneBy = doneByChoices.random(random),
                    energy = random.nextInt(1, 4),
                    energyThisTime = if (random.nextInt(3) == 0) random.nextInt(1, 4) else null,
                ).ignoringDoneBy(random.nextInt(4) == 0).moved(random.nextInt(3))
            }.shuffled(random)

    /** The occurrence ids in the order the phone hands out the reminder slots. */
    private fun phoneOrder(rows: List<Row>): List<String> {
        val settings = wakingOn(DayOfWeek.THURSDAY, LocalTime(6, 0), LocalTime(23, 30))
        val shown = plan(rows.map { it.second }, rows.map { it.first }, settings)
        val reminders =
            planReminders(
                plan = shown,
                settings = ON.copy(bundleTime = LocalTime(6, 0), gentleRepeats = 0),
                zone = ReminderFixtures.zone,
                now = at(THURSDAY, 5),
            ).openTaskReminders()
        assertEquals(rows.size, reminders.size, "every task gets a slot")
        return reminders.sortedBy { it.at }.map { it.occurrenceId.orEmpty() }
    }

    /** The occurrence ids in the planner's placement order, ties in occurrence-id order. */
    private fun plannerOrder(rows: List<Row>): List<String> {
        val byId = rows.sortedBy { (occurrence, _) -> occurrence.id }
        val domain = byId.map { (occurrence, _) -> occurrence.toDomain() to occurrence.id }
        val order = placementOrder(rows.map { (_, task) -> task.toDomain() })
        return domain.sortedWith(compareBy(order) { it.first }).map { it.second }
    }

    @Suppress("UNCHECKED_CAST")
    private fun placementOrder(tasks: List<Task>): Comparator<Occurrence> {
        val method = Class.forName("app.stow.planner.OrderKt").getDeclaredMethod("placementOrder", List::class.java)
        method.isAccessible = true
        return method.invoke(null, tasks) as Comparator<Occurrence>
    }

    private companion object {
        const val TASKS_PER_MIX = 24
    }
}
