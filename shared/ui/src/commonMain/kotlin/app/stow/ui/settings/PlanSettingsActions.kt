package app.stow.ui.settings

import app.stow.api.BusyBlockDto
import app.stow.domain.MissedTasks
import app.stow.domain.PreferredTime
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalTime

/** What the plan settings report, each with the whole new value; [PlanSettingsFlow] does the work. */
interface PlanSettingsActions :
    PlannerSettingsActions,
    BusyTimeActions

/** What the days page reports. */
interface DaysActions {
    fun dayLimit(
        day: DayOfWeek,
        energy: Int,
        tasks: Int,
    )

    fun wakingHours(
        day: DayOfWeek,
        start: LocalTime,
        end: LocalTime,
    )
}

/** What the days and planning pages report. */
interface PlannerSettingsActions :
    DaysActions,
    PlanningActions

/** What the planning page reports. */
interface PlanningActions {
    fun missedTasks(choice: MissedTasks)

    fun gracePeriod(minutes: Int)

    fun lookAheadDays(days: Int)

    fun autoMove(on: Boolean)

    /** [days] null is off. */
    fun cancelNearNextRepeat(days: Int?)

    fun askAfterMoves(moves: Int)

    fun lateMarkingDays(days: Int)

    fun timeOfDay(
        part: PreferredTime,
        start: LocalTime,
        end: LocalTime,
    )
}

/** What the busy page and its editor report. */
interface BusyTimeActions {
    fun addBusy()

    fun editBusy(index: Int)

    /** The busy time in the editor changed; nothing is saved. */
    fun draft(block: BusyBlockDto)

    fun saveBusy()

    fun cancelBusy()

    fun removeBusy(index: Int)
}
