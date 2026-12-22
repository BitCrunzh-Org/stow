package app.stow.client.reminders

import app.stow.api.TaskDto
import app.stow.client.reminders.ReminderFixtures.TUESDAY
import app.stow.client.reminders.ReminderFixtures.birthdayTask
import app.stow.client.reminders.ReminderFixtures.fixedTask
import app.stow.client.reminders.ReminderFixtures.ofKind
import app.stow.client.reminders.ReminderFixtures.openTask
import app.stow.client.reminders.ReminderFixtures.planOf
import app.stow.client.reminders.ReminderFixtures.remind
import app.stow.domain.ReminderSettings
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * T-7 notification text, the client half (spec 004 AC-7; *Views* "Lock
 * screen"; design §6, §8.2): planning decides which kind of text each
 * notification shows, and holds no task text itself (plan 004: "the client
 * stays free of text"; the words are made in `shared/ui` by
 * `NotificationText`).
 *
 * Intended API (plan 004 "reminders/PlannedNotification.kt", "title text
 * key"), package `app.stow.client.reminders`:
 * - `enum class NotificationTextKey { TASK_TITLE, PRIVATE_TASK, TITLES_HIDDEN, BUNDLE_COUNT }`
 * - `PlannedNotification.textKey: NotificationTextKey`
 *
 * Readings chosen where the spec is open:
 * - "Titles hidden" wins over "private": with titles hidden every task
 *   reminder reads the same neutral text, private or not.
 * - The daily bundle shows its count with titles shown. Whether it keeps
 *   its count or reads the neutral text with titles hidden is left open
 *   ("every reminder" in AC-7 against a bundle that holds no title): no test
 *   here depends on it.
 *
 * Scenario: see [ReminderFixtures]; it is Tuesday 15 December at 07:30, one
 * gentle repeat.
 */
class ReminderPlanTextTest {
    private val hidden = ReminderSettings(showTitles = false)
    private val openReminders = ReminderSettings(openTaskReminders = true)

    private fun dentist(): TaskDto = fixedTask("dentist", TUESDAY, 9).copy(title = "Tandlaege Hansen")

    private fun List<PlannedNotification>.keysOf(kind: NotificationKind): List<NotificationTextKey> {
        val shown = ofKind(kind)
        return shown.map { it.textKey }
    }

    @Test
    fun `AC-7 a fixed-time reminder and its gentle repeat show the task title`() {
        val reminders = remind(planOf(dentist()))

        assertEquals(listOf(NotificationTextKey.TASK_TITLE), reminders.keysOf(NotificationKind.FIXED_TIME))
        assertEquals(listOf(NotificationTextKey.TASK_TITLE), reminders.keysOf(NotificationKind.GENTLE_REPEAT))
    }

    @Test
    fun `AC-7 an own reminder shows the task title`() {
        val laundry = openTask("laundry", TUESDAY, ownReminder = LocalTime(11, 0))

        val keys = remind(planOf(laundry)).keysOf(NotificationKind.OWN_REMINDER)

        assertEquals(listOf(NotificationTextKey.TASK_TITLE), keys)
    }

    @Test
    fun `AC-7 a birthday reminder shows the task title`() {
        val keys = remind(planOf(birthdayTask("mum", TUESDAY))).keysOf(NotificationKind.BIRTHDAY)

        assertEquals(listOf(NotificationTextKey.TASK_TITLE), keys)
    }

    @Test
    fun `AC-7 a reminder of a task without a time shows the task title`() {
        val reminders = remind(planOf(openTask("laundry", TUESDAY)), settings = openReminders)

        val keys = reminders.keysOf(NotificationKind.OPEN_TASK)

        assertEquals(listOf(NotificationTextKey.TASK_TITLE), keys)
    }

    @Test
    fun `AC-7 the daily bundle shows its count`() {
        val plan = planOf(openTask("laundry", TUESDAY), openTask("dishes", TUESDAY))

        val keys = remind(plan).keysOf(NotificationKind.DAILY_BUNDLE)

        assertEquals(listOf(NotificationTextKey.BUNDLE_COUNT), keys)
    }

    @Test
    fun `AC-7 a private fixed-time task reads as a private task in the reminder and its repeat`() {
        val reminders = remind(planOf(dentist().copy(private = true)))

        assertEquals(listOf(NotificationTextKey.PRIVATE_TASK), reminders.keysOf(NotificationKind.FIXED_TIME))
        assertEquals(listOf(NotificationTextKey.PRIVATE_TASK), reminders.keysOf(NotificationKind.GENTLE_REPEAT))
    }

    @Test
    fun `AC-7 a private task with an own reminder reads as a private task`() {
        val pills = openTask("pills", TUESDAY, ownReminder = LocalTime(11, 0)).copy(private = true)

        val keys = remind(planOf(pills)).keysOf(NotificationKind.OWN_REMINDER)

        assertEquals(listOf(NotificationTextKey.PRIVATE_TASK), keys)
    }

    @Test
    fun `AC-7 a private birthday reads as a private task`() {
        val plan = planOf(birthdayTask("mum", TUESDAY).copy(private = true))

        val keys = remind(plan).keysOf(NotificationKind.BIRTHDAY)

        assertEquals(listOf(NotificationTextKey.PRIVATE_TASK), keys)
    }

    @Test
    fun `AC-7 a private task without a time reads as a private task in its own reminder`() {
        val plan = planOf(openTask("call", TUESDAY).copy(private = true))

        val keys = remind(plan, settings = openReminders).keysOf(NotificationKind.OPEN_TASK)

        assertEquals(listOf(NotificationTextKey.PRIVATE_TASK), keys)
    }

    @Test
    fun `AC-7 with titles hidden every task reminder reads the neutral text`() {
        val plan =
            planOf(
                dentist(),
                openTask("laundry", TUESDAY, ownReminder = LocalTime(11, 0)),
                birthdayTask("mum", TUESDAY),
                openTask("dishes", TUESDAY),
            )

        val reminders = remind(plan, settings = hidden.copy(openTaskReminders = true))
        val taskReminders = reminders.filter { it.kind != NotificationKind.DAILY_BUNDLE }

        assertEquals(
            setOf(
                NotificationKind.FIXED_TIME,
                NotificationKind.GENTLE_REPEAT,
                NotificationKind.OWN_REMINDER,
                NotificationKind.BIRTHDAY,
                NotificationKind.OPEN_TASK,
            ),
            taskReminders.map { it.kind }.toSet(),
        )
        assertTrue(taskReminders.all { it.textKey == NotificationTextKey.TITLES_HIDDEN }, "$taskReminders")
    }

    @Test
    fun `AC-7 with titles hidden a private task reads the same neutral text as any other`() {
        val reminders = remind(planOf(dentist().copy(private = true)), settings = hidden)

        assertEquals(listOf(NotificationTextKey.TITLES_HIDDEN), reminders.keysOf(NotificationKind.FIXED_TIME))
    }

    @Test
    fun `AC-7 a planned notification holds neither the title nor the note of its task`() {
        val title = "Tandlaege Hansen"
        val note = "Husk sygesikringskort 4711"
        val plan =
            planOf(
                dentist().copy(note = note),
                openTask("laundry", TUESDAY, ownReminder = LocalTime(11, 0)).copy(title = title, note = note),
                openTask("dishes", TUESDAY).copy(title = title, note = note),
            )

        val reminders = remind(plan, settings = openReminders)

        assertTrue(reminders.isNotEmpty())
        reminders.forEach { reminder ->
            assertFalse(title in reminder.toString(), "a notification holds the title: $reminder")
            assertFalse(note in reminder.toString(), "a notification holds the note: $reminder")
        }
    }
}
