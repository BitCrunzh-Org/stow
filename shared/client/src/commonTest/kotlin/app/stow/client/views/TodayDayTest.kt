package app.stow.client.views

import app.stow.client.views.TodayFixtures.TODAY
import app.stow.client.views.TodayFixtures.afternoon
import app.stow.client.views.TodayFixtures.fixedTask
import app.stow.client.views.TodayFixtures.shownToday
import app.stow.client.views.TodayFixtures.todayOf
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * T-22 Today calendar (spec 003 AC-26): tapping an empty slot opens the add
 * sheet with that day and time filled in, so the Today of a day says which
 * day it shows. The Week view opens other days in the same layout (AC-30).
 *
 * API (name chosen here): `Today.day: LocalDate`, the `day` passed to
 * `TodayModel.of` (today by default).
 *
 * Scenario: see [TodayFixtures]; today is Tuesday 15 December 2026 at 15:00.
 */
class TodayDayTest {
    private val dentist = fixedTask("dentist", LocalTime(16, 0), title = "Tandlæge")

    @Test
    fun `AC-26 the Today view says it shows today so a slot tapped in its calendar adds on today`() {
        val today = todayOf(shownToday(dentist))

        assertEquals(TODAY, today.day)
    }

    @Test
    fun `AC-26 a day opened in the Today layout says which day it is so a tapped slot adds on that day`() {
        val thursday = LocalDate(2026, 12, 17)

        val today = TodayModel.of(shownToday(dentist), afternoon, nowOccurrenceId = null, day = thursday)

        assertEquals(thursday, today.day)
    }
}
