package app.stow.domain

import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/**
 * T-2 task model. Expected values come from the *Tasks* spec
 * (`specs/000-product/spec-tasks-and-replanning.md`), tables "Task fields" and
 * "Task types", and from spec 001 AC-2 and AC-3.
 *
 * Scenario used throughout: the user adds a task on Thursday 10 December 2026.
 */
class TaskTest {
    private val id = TaskId("task-1")
    private val thursday = LocalDate(2026, 12, 10)

    private fun fixedAt(
        time: LocalTime,
        times: TimesOfDay,
    ) = Task.create(
        id = id,
        title = "Medicine",
        date = thursday,
        type = TaskType.DAILY_CARE,
        time = time,
        timesOfDay = times,
    )

    private fun dailyCareAt(
        title: String,
        time: LocalTime,
    ) = Task.create(id = id, title = title, date = thursday, type = TaskType.DAILY_CARE, time = time)

    // ---------------------------------------------------------------- AC-2
    // A task can be created from only a title and a date.

    @Test
    fun `AC-2 a task created from only a title and a date keeps that title and date`() {
        val task = Task.create(id = id, title = "Water the plants", date = thursday)

        assertEquals(id, task.id)
        assertEquals("Water the plants", task.title)
        assertEquals(thursday, task.date)
    }

    @Test
    fun `AC-2 a task created from only a title and a date is of type Other`() {
        val task = Task.create(id = id, title = "Water the plants", date = thursday)

        assertEquals(TaskType.OTHER, task.type)
    }

    @Test
    fun `AC-2 a task created from only a title and a date gets the Other type defaults and the field defaults`() {
        val task = Task.create(id = id, title = "Water the plants", date = thursday)

        // Task types table, row Other: can move, energy 1, open for the day, no repeat,
        // alert helper off, if not done: nothing (it moves).
        assertFalse(task.anchored, "Other can move")
        assertEquals(Energy(1), task.energy)
        assertEquals(TimeMode.OPEN_FOR_DAY, task.timeMode)
        assertIs<RepeatRule.None>(task.repeat)
        assertNull(task.alertHelperAfter, "alert helper if late is off")
        assertEquals(IfNotDone.NOTHING, task.ifNotDone)

        // Task fields table defaults that do not depend on the type.
        assertNull(task.time, "time is only set with fixed time")
        assertEquals(PreferredTime.ANY, task.preferredTime, "no first planned time, so any")
        assertEquals(30.minutes, task.duration)
        assertEquals(Priority.NORMAL, task.priority)
        assertEquals(Duration.ZERO, task.restAfter, "rest after: none")
        assertEquals(CancelNearNextRepeat.FollowUser, task.cancelNearNextRepeat, "follows the user's setting (#13)")
        assertNull(task.doneBy)
        assertFalse(task.autoMoveOff, "auto-move follows the user's default")
        assertFalse(task.private)
        assertNull(task.note)
    }

    @Test
    fun `AC-2 a Household task is movable with energy 2 open for the day and no repeat`() {
        val task = Task.create(id = id, title = "Laundry", date = thursday, type = TaskType.HOUSEHOLD)

        assertFalse(task.anchored)
        assertEquals(Energy(2), task.energy)
        assertEquals(TimeMode.OPEN_FOR_DAY, task.timeMode)
        assertNull(task.time)
        assertIs<RepeatRule.None>(task.repeat)
        assertNull(task.alertHelperAfter)
        assertEquals(IfNotDone.NOTHING, task.ifNotDone)
        assertEquals(PreferredTime.ANY, task.preferredTime)
    }

    // Daily care and Appointment default to fixed time. These tests give a time;
    // a fixed-time task with no time is covered below (owner answer to #11).

    @Test
    fun `AC-2 a Daily care task is Anchored with energy 1 fixed time and daily repeat`() {
        val task =
            Task.create(
                id = id,
                title = "Brush teeth",
                date = thursday,
                type = TaskType.DAILY_CARE,
                time = LocalTime(8, 30),
            )

        assertTrue(task.anchored)
        assertEquals(Energy(1), task.energy)
        assertEquals(TimeMode.FIXED_TIME, task.timeMode)
        assertEquals(LocalTime(8, 30), task.time)
        assertIs<RepeatRule.Daily>(task.repeat)
        assertNull(task.alertHelperAfter, "alert helper if late is off by default")
        assertEquals(IfNotDone.NOTHING, task.ifNotDone)
    }

    @Test
    fun `AC-2 an Appointment task is Anchored with energy 2 fixed time no repeat and suggests a follow-up`() {
        val task =
            Task.create(
                id = id,
                title = "Psychologist",
                date = thursday,
                type = TaskType.APPOINTMENT,
                time = LocalTime(14, 0),
            )

        assertTrue(task.anchored)
        assertEquals(Energy(2), task.energy)
        assertEquals(TimeMode.FIXED_TIME, task.timeMode)
        assertIs<RepeatRule.None>(task.repeat)
        assertNull(task.alertHelperAfter)
        assertEquals(IfNotDone.SUGGEST_FOLLOW_UP, task.ifNotDone)
    }

    @Test
    fun `AC-2 a Birthday task is Anchored with energy 1 open for the day and yearly repeat`() {
        val task = Task.create(id = id, title = "Mum's birthday", date = thursday, type = TaskType.BIRTHDAY)

        assertTrue(task.anchored)
        assertEquals(Energy(1), task.energy)
        assertEquals(TimeMode.OPEN_FOR_DAY, task.timeMode)
        assertNull(task.time)
        assertIs<RepeatRule.Yearly>(task.repeat)
        assertNull(task.alertHelperAfter)
        assertEquals(IfNotDone.NOTHING, task.ifNotDone)
    }

    @Test
    fun `AC-2 the type-independent defaults are the same for every type`() {
        for (type in TaskType.entries) {
            val task = Task.create(id = id, title = "Something", date = thursday, type = type, time = LocalTime(9, 0))

            assertEquals(30.minutes, task.duration, "duration for $type")
            assertEquals(Priority.NORMAL, task.priority, "priority for $type")
            assertEquals(Duration.ZERO, task.restAfter, "rest after for $type")
            assertEquals(
                CancelNearNextRepeat.FollowUser,
                task.cancelNearNextRepeat,
                "cancel near next repeat for $type",
            )
            assertNull(task.doneBy, "done by for $type")
            assertFalse(task.autoMoveOff, "auto-move for $type")
            assertFalse(task.private, "private for $type")
            assertNull(task.note, "note for $type")
        }
    }

    @Test
    fun `AC-2 preferred time of day is taken from the first planned time - 09_00 is morning`() {
        val task = dailyCareAt("Medicine", LocalTime(9, 0))

        assertEquals(PreferredTime.MORNING, task.preferredTime)
    }

    @Test
    fun `AC-2 preferred time of day is taken from the first planned time - 12_00 is afternoon`() {
        val task = dailyCareAt("Lunch pill", LocalTime(12, 0))

        assertEquals(PreferredTime.AFTERNOON, task.preferredTime)
    }

    @Test
    fun `AC-2 preferred time of day is taken from the first planned time - 17_00 is evening`() {
        val task = dailyCareAt("Dinner", LocalTime(17, 0))

        assertEquals(PreferredTime.EVENING, task.preferredTime)
    }

    // ---------------------------------------------------------------- AC-2 owner answer to #12
    // A time outside morning, afternoon and evening takes the nearest time of day.

    @Test
    fun `AC-2 a fixed time of 07_30 before the morning prefers the morning`() {
        val task = dailyCareAt("Early medicine", LocalTime(7, 30))

        assertEquals(PreferredTime.MORNING, task.preferredTime)
    }

    @Test
    fun `AC-2 a fixed time of 22_30 after the evening prefers the evening`() {
        val task = dailyCareAt("Late medicine", LocalTime(22, 30))

        assertEquals(PreferredTime.EVENING, task.preferredTime)
    }

    @Test
    fun `AC-2 a fixed time of 22_00 where the evening ends prefers the evening`() {
        // The evening runs 17-22 with the end excluded, so 22 00 is just outside it.
        val task = dailyCareAt("Night medicine", LocalTime(22, 0))

        assertEquals(PreferredTime.EVENING, task.preferredTime)
    }

    @Test
    fun `AC-2 a fixed time of 05_00 early in the day prefers the morning`() {
        // 3 hours before the morning starts, 7 hours after the evening ended the day before.
        val task = dailyCareAt("Dawn medicine", LocalTime(5, 0))

        assertEquals(PreferredTime.MORNING, task.preferredTime)
    }

    @Test
    fun `AC-2 a fixed time before the user-adjusted morning prefers the morning`() {
        // The user's morning is 09-12. 08 30 is before it.
        val times = TimesOfDay.DEFAULT.copy(morning = TimeRange(LocalTime(9, 0), LocalTime(12, 0)))
        val task = fixedAt(LocalTime(8, 30), times)

        assertEquals(PreferredTime.MORNING, task.preferredTime)
    }

    @Test
    fun `AC-2 a fixed time in a gap between two user-adjusted times of day prefers the nearer one`() {
        // The user's morning is 08-11 and afternoon 12-17. 11 15 is nearer the morning,
        // 11 45 is nearer the afternoon.
        val times = TimesOfDay.DEFAULT.copy(morning = TimeRange(LocalTime(8, 0), LocalTime(11, 0)))

        assertEquals(PreferredTime.MORNING, fixedAt(LocalTime(11, 15), times).preferredTime)
        assertEquals(PreferredTime.AFTERNOON, fixedAt(LocalTime(11, 45), times).preferredTime)
    }

    // ---------------------------------------------------------------- AC-2 owner answer to #11
    // A fixed-time task with no time is treated as open for the day until a time is added.

    @Test
    fun `AC-2 a Daily care task can be created from only a title and a date without a time`() {
        val task = Task.create(id = id, title = "Medicine", date = thursday, type = TaskType.DAILY_CARE)

        assertNull(task.time)
        assertTrue(task.anchored, "it is still Anchored as its type says")
    }

    @Test
    fun `AC-2 a fixed-time task with no time prefers no time of day like a task open for the day`() {
        val task = Task.create(id = id, title = "Psychologist", date = thursday, type = TaskType.APPOINTMENT)

        assertEquals(PreferredTime.ANY, task.preferredTime)
    }

    @Test
    fun `AC-2 preferred time of day is any for a task open for the day`() {
        val task = Task.create(id = id, title = "Shopping", date = thursday, type = TaskType.HOUSEHOLD)

        assertEquals(PreferredTime.ANY, task.preferredTime)
    }

    @Test
    fun `AC-2 a task cannot be created without a title`() {
        assertFailsWith<IllegalArgumentException> {
            Task.create(id = id, title = "", date = thursday)
        }
        assertFailsWith<IllegalArgumentException> {
            Task.create(id = id, title = "   ", date = thursday)
        }
    }

    @Test
    fun `AC-2 energy is 1 light 2 medium or 3 heavy and nothing else`() {
        assertEquals(1, Energy(1).value)
        assertEquals(2, Energy(2).value)
        assertEquals(3, Energy(3).value)
        assertFailsWith<IllegalArgumentException> { Energy(0) }
        assertFailsWith<IllegalArgumentException> { Energy(4) }
    }

    @Test
    fun `AC-2 the five task types and the field value sets match the spec`() {
        assertEquals(
            setOf("DAILY_CARE", "APPOINTMENT", "HOUSEHOLD", "BIRTHDAY", "OTHER"),
            TaskType.entries.map { it.name }.toSet(),
        )
        assertEquals(listOf("LOW", "NORMAL", "HIGH"), Priority.entries.map { it.name })
        assertEquals(setOf("FIXED_TIME", "OPEN_FOR_DAY"), TimeMode.entries.map { it.name }.toSet())
        assertEquals(
            setOf("MORNING", "AFTERNOON", "EVENING", "ANY"),
            PreferredTime.entries.map { it.name }.toSet(),
        )
        assertEquals(
            setOf("NOTHING", "SUGGEST_FOLLOW_UP", "TELL_HELPER"),
            IfNotDone.entries.map { it.name }.toSet(),
        )
    }

    // ---------------------------------------------------------------- AC-3
    // A field set on a single task overrides its type default.

    @Test
    fun `AC-3 a Household task can be made Anchored`() {
        val task = Task.create(id = id, title = "Laundry", date = thursday, type = TaskType.HOUSEHOLD, anchored = true)

        assertTrue(task.anchored)
        // The other Household defaults are untouched.
        assertEquals(Energy(2), task.energy)
        assertEquals(TimeMode.OPEN_FOR_DAY, task.timeMode)
    }

    @Test
    fun `AC-3 a Daily care task can be made movable`() {
        val task =
            Task.create(
                id = id,
                title = "Stretching",
                date = thursday,
                type = TaskType.DAILY_CARE,
                time = LocalTime(8, 0),
                anchored = false,
            )

        assertFalse(task.anchored)
    }

    @Test
    fun `AC-3 energy set on a task overrides the type energy`() {
        val task =
            Task.create(id = id, title = "Big shop", date = thursday, type = TaskType.HOUSEHOLD, energy = Energy(3))

        assertEquals(Energy(3), task.energy)
    }

    @Test
    fun `AC-3 a Household task can be given a fixed time`() {
        val task =
            Task.create(
                id = id,
                title = "Vacuuming",
                date = thursday,
                type = TaskType.HOUSEHOLD,
                timeMode = TimeMode.FIXED_TIME,
                time = LocalTime(18, 30),
            )

        assertEquals(TimeMode.FIXED_TIME, task.timeMode)
        assertEquals(LocalTime(18, 30), task.time)
        assertEquals(PreferredTime.EVENING, task.preferredTime)
    }

    @Test
    fun `AC-3 a Daily care task can be made open for the day`() {
        val task =
            Task.create(
                id = id,
                title = "Eat fruit",
                date = thursday,
                type = TaskType.DAILY_CARE,
                timeMode = TimeMode.OPEN_FOR_DAY,
            )

        assertEquals(TimeMode.OPEN_FOR_DAY, task.timeMode)
        assertNull(task.time)
    }

    @Test
    fun `AC-3 a repeat set on a task overrides the type repeat`() {
        val household =
            Task.create(
                id = id,
                title = "Vacuuming",
                date = thursday,
                type = TaskType.HOUSEHOLD,
                repeat = RepeatRule.Daily,
            )
        val dailyCare =
            Task.create(
                id = id,
                title = "Medicine course",
                date = thursday,
                type = TaskType.DAILY_CARE,
                time = LocalTime(8, 0),
                repeat = RepeatRule.None,
            )

        assertIs<RepeatRule.Daily>(household.repeat)
        assertIs<RepeatRule.None>(dailyCare.repeat)
    }

    @Test
    fun `AC-3 a set preferred time of day overrides the one taken from the time`() {
        val task =
            Task.create(
                id = id,
                title = "Medicine",
                date = thursday,
                type = TaskType.DAILY_CARE,
                time = LocalTime(9, 0),
                preferredTime = PreferredTime.EVENING,
            )

        assertEquals(PreferredTime.EVENING, task.preferredTime)
    }

    @Test
    fun `AC-3 if not done set on an Appointment overrides suggest a follow-up`() {
        val task =
            Task.create(
                id = id,
                title = "Dentist",
                date = thursday,
                type = TaskType.APPOINTMENT,
                time = LocalTime(10, 0),
                ifNotDone = IfNotDone.TELL_HELPER,
            )

        assertEquals(IfNotDone.TELL_HELPER, task.ifNotDone)
    }

    @Test
    fun `AC-3 alert helper if late can be turned on for a Daily care task`() {
        val task =
            Task.create(
                id = id,
                title = "Medicine",
                date = thursday,
                type = TaskType.DAILY_CARE,
                time = LocalTime(8, 0),
                alertHelperAfter = 30.minutes,
            )

        assertEquals(30.minutes, task.alertHelperAfter)
    }

    @Test
    fun `AC-3 the fields without a type default can be set on a task`() {
        val doneBy = LocalDate(2026, 12, 18)
        val task =
            Task.create(
                id = id,
                title = "Tax papers",
                date = thursday,
                duration = 90.minutes,
                priority = Priority.HIGH,
                restAfter = 60.minutes,
                cancelNearNextRepeat = CancelNearNextRepeat.Days(3),
                doneBy = doneBy,
                autoMoveOff = true,
                private = true,
                note = "Blue folder",
            )

        assertEquals(90.minutes, task.duration)
        assertEquals(Priority.HIGH, task.priority)
        assertEquals(60.minutes, task.restAfter)
        assertEquals(CancelNearNextRepeat.Days(3), task.cancelNearNextRepeat)
        assertEquals(doneBy, task.doneBy)
        assertTrue(task.autoMoveOff)
        assertTrue(task.private)
        assertEquals("Blue folder", task.note)
        // Type defaults for Other are unchanged.
        assertFalse(task.anchored)
        assertEquals(Energy(1), task.energy)
    }

    // ---------------------------------------------------------------- cancel near next repeat (AC-19, issue #13)

    private fun weekly(setting: CancelNearNextRepeat? = null): Task =
        if (setting == null) {
            Task.create(id = id, title = "Vacuuming", date = thursday, type = TaskType.HOUSEHOLD)
        } else {
            Task.create(
                id = id,
                title = "Vacuuming",
                date = thursday,
                type = TaskType.HOUSEHOLD,
                cancelNearNextRepeat = setting,
            )
        }

    private fun userDays(n: Int?) = UserSettings.DEFAULT.copy(cancelNearNextRepeatDays = n)

    @Test
    fun `AC-19 a task that follows the user setting gets the user's default of 2 days`() {
        assertEquals(2, weekly().cancelNearNextRepeatDays(UserSettings.DEFAULT))
    }

    @Test
    fun `AC-19 a task that follows the user setting gets the user's own number of days`() {
        assertEquals(4, weekly(CancelNearNextRepeat.FollowUser).cancelNearNextRepeatDays(userDays(4)))
    }

    @Test
    fun `AC-19 a task that follows the user setting is off when the user has turned it off`() {
        assertNull(weekly(CancelNearNextRepeat.FollowUser).cancelNearNextRepeatDays(userDays(null)))
    }

    @Test
    fun `AC-19 a task's own number of days overrides the user setting`() {
        assertEquals(5, weekly(CancelNearNextRepeat.Days(5)).cancelNearNextRepeatDays(userDays(2)))
        assertEquals(5, weekly(CancelNearNextRepeat.Days(5)).cancelNearNextRepeatDays(userDays(null)))
    }

    @Test
    fun `AC-19 a task turned off overrides the user setting`() {
        assertNull(weekly(CancelNearNextRepeat.Off).cancelNearNextRepeatDays(userDays(2)))
    }
}
