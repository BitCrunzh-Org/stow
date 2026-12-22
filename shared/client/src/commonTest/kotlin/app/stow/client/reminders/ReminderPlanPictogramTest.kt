package app.stow.client.reminders

import app.stow.client.reminders.ReminderFixtures.TUESDAY
import app.stow.client.reminders.ReminderFixtures.fixedTask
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
 * T-38 (spec 003 AC-52 "it never appears in notifications"; ADR-0016): the
 * pictogram is task content. A task's pictogram changes nothing in the
 * notifications the phone plans for it, and no planned notification holds
 * the pictogram name.
 *
 * API used: `planReminders` through [ReminderFixtures.remind] (slice 004);
 * `TaskDto.pictogram` (T-38).
 *
 * Scenario: see [ReminderFixtures]; it is Tuesday 15 December at 07:30.
 */
class ReminderPlanPictogramTest {
    private val openReminders = ReminderSettings(openTaskReminders = true)

    private val dentist = fixedTask("dentist", TUESDAY, 9)
    private val laundry = openTask("laundry", TUESDAY, ownReminder = LocalTime(11, 0))
    private val shopping = openTask("shopping", TUESDAY)

    private fun withPictograms() =
        listOf(
            dentist.copy(pictogram = "dentist_marker_qm58"),
            laundry.copy(pictogram = "washing_marker_hv27"),
            shopping.copy(pictogram = "shopping_marker_zr64"),
        )

    @Test
    fun `AC-52 the pictogram of a task changes none of its notifications`() {
        val without = remind(planOf(dentist, laundry, shopping), settings = openReminders)

        val with = remind(planOf(*withPictograms().toTypedArray()), settings = openReminders)

        assertTrue(without.isNotEmpty(), "precondition: there are notifications")
        assertEquals(without, with)
    }

    @Test
    fun `AC-52 no planned notification holds the pictogram name`() {
        val planned = remind(planOf(*withPictograms().toTypedArray()), settings = openReminders)

        assertTrue(planned.isNotEmpty(), "precondition: there are notifications")
        planned.forEach { notification ->
            listOf("marker", "qm58", "hv27", "zr64").forEach { marker ->
                assertFalse(notification.toString().contains(marker), "notification ${notification.id} holds $marker")
            }
        }
    }
}
