package app.stow.client.views

import app.stow.api.Action
import app.stow.api.RepeatRuleDto
import app.stow.api.TaskDto
import app.stow.client.views.TodayFixtures.TODAY
import app.stow.client.views.TodayFixtures.fixedTask
import app.stow.client.views.TodayFixtures.occurrenceId
import app.stow.client.views.TodayFixtures.occurrenceOf
import app.stow.client.views.TodayFixtures.openTask
import app.stow.domain.Now
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalTime
import kotlinx.datetime.minus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

/**
 * T-11 Postpone choices (spec 003 AC-24 as changed by spec PR 98; OQ-2 a,
 * OQ-3 a, OQ-15 b; Views "Next task view" — Buttons, "Reminders" — Postpone).
 *
 * Intended API (plan 003 "views/Postpone.kt", names chosen here), package
 * `app.stow.client.views`, pure, no I/O, time passed in. Actions carry
 * `clientActionId = ""`; the queue fills it in (as `Moves`):
 * - `object Postpone {
 *     fun choices(task: TaskDto, occurrence: OccurrenceDto): PostponeChoices
 *     fun later(task: TaskDto, occurrence: OccurrenceDto, minutes: Int, now: Now): PostponeEffect
 *     fun atTime(task: TaskDto, occurrence: OccurrenceDto, time: LocalTime, now: Now): PostponeEffect
 *     fun anotherDay(task: TaskDto, occurrence: OccurrenceDto): Action
 *     fun skip(task: TaskDto, occurrence: OccurrenceDto): Action.MarkSkipped }`
 *   `atTime` and `anotherDay` throw `IllegalArgumentException` for an
 *   Anchored task (they are not offered).
 * - `data class PostponeChoices(laterMinutes: List<Int>, pickATime: Boolean, anotherDay: AnotherDayChoice?)`
 *   — Skip this time is always offered, so it has no field.
 * - `enum class AnotherDayChoice { ANOTHER_DAY, SKIP_TODAY }` — the label.
 * - `sealed interface PostponeEffect { data class Send(action: Action); data class Snooze(snooze: LocalSnooze) }`
 *   — Snooze is kept on this phone only (OQ-3 a); storing it is not part of
 *   this logic.
 *
 * Readings chosen where the spec is open:
 * - "Open for the day" means the occurrence has no time.
 * - For a task open for the day, "pick a time" is offered (not Anchored) and,
 *   like 15/30/60, only keeps it out of Next until then (AC-24 last sentence).
 * - A daily task's "Skip today" sends the same `MarkSkipped` as Skip this time.
 */
class PostponeTest {
    private val dentist = fixedTask("dentist", LocalTime(16, 0), title = "Tandlæge")
    private val medicine = fixedTask("medicine", LocalTime(20, 0), title = "Medicin", anchored = true)
    private val laundry = openTask("laundry", title = "Vasketøj")
    private val vitamins = openTask("vitamins", title = "Vitaminer", anchored = true)
    private val now = Now(TODAY, LocalTime(15, 0))

    private fun choices(task: TaskDto): PostponeChoices = Postpone.choices(task, occurrenceOf(task))

    private fun daily(
        task: TaskDto,
        repeat: RepeatRuleDto = RepeatRuleDto.Daily,
    ): TaskDto = task.copy(repeat = repeat)

    // Which choices each kind of task gets

    @Test
    fun `AC-24 offers a fixed-time task 15 30 and 60 minutes a picked time and Another day`() {
        assertEquals(PostponeChoices(listOf(15, 30, 60), true, AnotherDayChoice.ANOTHER_DAY), choices(dentist))
    }

    @Test
    fun `AC-24 offers an open task 15 30 and 60 minutes a picked time and Another day`() {
        assertEquals(PostponeChoices(listOf(15, 30, 60), true, AnotherDayChoice.ANOTHER_DAY), choices(laundry))
    }

    @Test
    fun `AC-24 offers an Anchored fixed-time task only 15 30 and 60 minutes and Skip`() {
        assertEquals(PostponeChoices(listOf(15, 30, 60), false, null), choices(medicine))
    }

    @Test
    fun `AC-24 offers an Anchored open task only 15 30 and 60 minutes and Skip`() {
        assertEquals(PostponeChoices(listOf(15, 30, 60), false, null), choices(vitamins))
    }

    @Test
    fun `AC-24 reads Skip today for a task that repeats every day`() {
        assertEquals(AnotherDayChoice.SKIP_TODAY, choices(daily(laundry)).anotherDay)
    }

    @Test
    fun `AC-24 reads Skip today for a task every 1 day or on all seven weekdays`() {
        assertEquals(AnotherDayChoice.SKIP_TODAY, choices(daily(dentist, RepeatRuleDto.EveryNDays(1))).anotherDay)
        val allDays = RepeatRuleDto.Weekdays(DayOfWeek.entries.toList())
        assertEquals(AnotherDayChoice.SKIP_TODAY, choices(daily(dentist, allDays)).anotherDay)
    }

    @Test
    fun `AC-24 keeps Another day for a task that repeats on some days only`() {
        val weekdays = RepeatRuleDto.Weekdays(listOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY))
        assertEquals(AnotherDayChoice.ANOTHER_DAY, choices(daily(laundry, weekdays)).anotherDay)
        assertEquals(AnotherDayChoice.ANOTHER_DAY, choices(daily(laundry, RepeatRuleDto.EveryNDays(2))).anotherDay)
    }

    @Test
    fun `AC-24 offers neither Another day nor Skip today for an Anchored daily task`() {
        assertNull(choices(daily(medicine)).anotherDay)
    }

    // What each choice sends

    @Test
    fun `AC-24 Later today on a fixed-time task sends PostponeReminder and keeps its slot`() {
        val effect = Postpone.later(dentist, occurrenceOf(dentist), 30, now)

        assertEquals(PostponeEffect.Send(Action.PostponeReminder("", dentist.id, TODAY, 30)), effect)
    }

    @Test
    fun `AC-24 Later today on an Anchored fixed-time task sends PostponeReminder`() {
        val effect = Postpone.later(medicine, occurrenceOf(medicine), 60, now)

        assertEquals(PostponeEffect.Send(Action.PostponeReminder("", medicine.id, TODAY, 60)), effect)
    }

    @Test
    fun `AC-24 a picked time on a fixed-time task sends MoveByHand to today at that time`() {
        val effect = Postpone.atTime(dentist, occurrenceOf(dentist), LocalTime(18, 30), now)

        assertEquals(PostponeEffect.Send(Action.MoveByHand("", dentist.id, TODAY, TODAY, LocalTime(18, 30))), effect)
    }

    @Test
    fun `AC-24 Later today on an open task snoozes it on this phone only`() {
        val effect = Postpone.later(laundry, occurrenceOf(laundry), 15, now)

        assertEquals(PostponeEffect.Snooze(LocalSnooze(occurrenceId(laundry), TODAY, LocalTime(15, 15))), effect)
    }

    @Test
    fun `AC-24 Later today on an Anchored open task snoozes it on this phone only`() {
        val effect = Postpone.later(vitamins, occurrenceOf(vitamins), 60, now)

        assertEquals(PostponeEffect.Snooze(LocalSnooze(occurrenceId(vitamins), TODAY, LocalTime(16, 0))), effect)
    }

    @Test
    fun `AC-24 a picked time on an open task snoozes it until that time`() {
        val effect = Postpone.atTime(laundry, occurrenceOf(laundry), LocalTime(19, 0), now)

        assertEquals(PostponeEffect.Snooze(LocalSnooze(occurrenceId(laundry), TODAY, LocalTime(19, 0))), effect)
    }

    @Test
    fun `AC-24 refuses a picked time for an Anchored task`() {
        assertFailsWith<IllegalArgumentException> {
            Postpone.atTime(medicine, occurrenceOf(medicine), LocalTime(21, 0), now)
        }
    }

    @Test
    fun `AC-24 refuses Later today by other than 15 30 or 60 minutes`() {
        assertFailsWith<IllegalArgumentException> { Postpone.later(laundry, occurrenceOf(laundry), 45, now) }
    }

    @Test
    fun `AC-24 Another day sends PostponeToAnotherDay`() {
        val action = Postpone.anotherDay(laundry, occurrenceOf(laundry))

        assertEquals(Action.PostponeToAnotherDay("", laundry.id, TODAY), action)
    }

    @Test
    fun `AC-24 Skip today on a task that repeats every day sends MarkSkipped`() {
        val task = daily(laundry)

        assertEquals(Action.MarkSkipped("", task.id, TODAY), Postpone.anotherDay(task, occurrenceOf(task)))
    }

    @Test
    fun `AC-24 never sends Another day for an Anchored task`() {
        assertFailsWith<IllegalArgumentException> { Postpone.anotherDay(medicine, occurrenceOf(medicine)) }
    }

    @Test
    fun `AC-24 Skip this time sends MarkSkipped for every kind of task`() {
        for (task in listOf(dentist, medicine, laundry, vitamins, daily(laundry))) {
            assertEquals(Action.MarkSkipped("", task.id, TODAY), Postpone.skip(task, occurrenceOf(task)))
        }
    }

    @Test
    fun `AC-24 uses the repeat date of a moved occurrence in the action`() {
        val yesterdaysTime = occurrenceOf(laundry).copy(repeatDate = TODAY.minus(1, DateTimeUnit.DAY))

        val action = Postpone.anotherDay(laundry, yesterdaysTime)

        assertEquals(Action.PostponeToAnotherDay("", laundry.id, TODAY.minus(1, DateTimeUnit.DAY)), action)
    }
}
