package app.stow.android.reminders

import app.stow.android.reminders.Kit.appointment
import app.stow.android.reminders.Kit.medicine
import app.stow.android.reminders.Kit.planOf
import app.stow.android.reminders.Kit.planned
import app.stow.android.reminders.Kit.task
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * T-13 stable request codes (spec 004 AC-8, AC-9): Android names alarms and notifications by an `Int`, while a
 * planned notification's id is a `String` (plan 004 `PlannedNotification.id`). The code is worked out from
 * the id alone, so the same notification gets the same code in every process and after a reboot, and
 * rescheduling replaces exactly the alarm it scheduled before.
 *
 * API (names chosen by these tests): in `app.stow.android.reminders`,
 * `object RequestCodes { fun of(id: String): Int }`, plain Kotlin.
 */
class RequestCodesTest {
    @Test
    fun `AC-8 the same notification id always gives the same request code`() {
        val id = planned(planOf(appointment("dentist", 12))).first().id

        assertEquals(RequestCodes.of(id), RequestCodes.of(id.toCharArray().concatToString()))
    }

    @Test
    fun `AC-9 every notification in a full 48-hour window gets its own request code`() {
        val tasks =
            (8..21).flatMap { hour ->
                listOf(appointment("a$hour", hour), task("open$hour"))
            } + medicine(hour = 8)
        val window = planned(planOf(*tasks.toTypedArray()))
        assertTrue(window.size >= 30, "the scenario should fill most of the window, had ${window.size}")

        val codes = window.map { RequestCodes.of(it.id) }

        assertEquals(window.size, codes.toSet().size, "request codes should not collide in one window")
    }
}
