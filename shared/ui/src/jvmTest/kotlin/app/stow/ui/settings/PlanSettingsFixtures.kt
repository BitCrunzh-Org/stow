package app.stow.ui.settings

import app.stow.api.BusyBlockDto
import app.stow.api.DayLimitDto
import app.stow.api.PlanSettingsDto
import app.stow.api.TimeRangeDto
import app.stow.api.planSettingsDto
import app.stow.domain.DayLimit
import app.stow.domain.DayLimits
import app.stow.domain.UserSettings
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalTime

/**
 * Plan settings for the T-28 tests: the domain defaults (grace period 60 minutes, look-ahead 14 days,
 * auto-move on, cancel near next repeat 2 days, ask after 3 moves, late marking 7 days, mornings 08:00 to 12:00)
 * in Europe/Copenhagen; 8 energy points and 6 tasks a day but 5 and 4 on Mondays; waking hours 08:00 to 22:00
 * but 10:00 to 23:00 on Saturdays; and two busy blocks: school on weekdays 08:00 to 15:00 titled "Skole", and
 * a private choir on Thursday evenings without a title.
 */
object PlanSettingsFixtures {
    const val ZONE = "Europe/Copenhagen"

    val SCHOOL =
        BusyBlockDto(
            days = DayOfWeek.entries.take(5),
            start = LocalTime(8, 0),
            end = LocalTime(15, 0),
            energy = 4,
            restAfterMinutes = 60,
            pauses = emptyList(),
            title = "Skole",
        )

    val CHOIR =
        BusyBlockDto(
            days = listOf(DayOfWeek.THURSDAY),
            start = LocalTime(18, 0),
            end = LocalTime(20, 0),
            energy = 1,
            restAfterMinutes = 0,
            pauses = emptyList(),
            title = null,
            private = true,
        )

    val SETTINGS: PlanSettingsDto = settings()

    private fun settings(): PlanSettingsDto {
        val defaults = planSettingsDto(ZONE, UserSettings.DEFAULT, DayLimits.everyDay(DayLimit(8, 6)), emptyList())
        val saturday = TimeRangeDto(LocalTime(10, 0), LocalTime(23, 0))
        return defaults.copy(
            dayLimits = defaults.dayLimits + (DayOfWeek.MONDAY to DayLimitDto(5, 4)),
            wakingHours = defaults.wakingHours + (DayOfWeek.SATURDAY to saturday),
            busy = listOf(SCHOOL, CHOIR),
        )
    }
}
