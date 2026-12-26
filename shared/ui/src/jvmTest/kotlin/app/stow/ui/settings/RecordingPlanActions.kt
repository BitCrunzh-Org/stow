package app.stow.ui.settings

import app.stow.api.BusyBlockDto
import app.stow.domain.MissedTasks
import app.stow.domain.PreferredTime
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalTime

/**
 * [PlanSettingsActions] that write down every tap in [taps] as a short line, such as `day limit MONDAY 6 4`,
 * `waking SATURDAY 10:30 23:00`, `grace 45`, `missed tasks SAME_DAY`, `cancel near null`, `edit busy 0` or
 * `save busy`, and every busy draft the editor reports in [drafts], for the plan settings screen tests (T-28).
 */
class RecordingPlanActions : PlanSettingsActions {
    val taps = mutableListOf<String>()
    val drafts = mutableListOf<BusyBlockDto>()

    private fun tap(name: String) {
        taps += name
    }

    override fun dayLimit(
        day: DayOfWeek,
        energy: Int,
        tasks: Int,
    ) = tap("day limit $day $energy $tasks")

    override fun wakingHours(
        day: DayOfWeek,
        start: LocalTime,
        end: LocalTime,
    ) = tap("waking $day $start $end")

    override fun missedTasks(choice: MissedTasks) = tap("missed tasks $choice")

    override fun gracePeriod(minutes: Int) = tap("grace $minutes")

    override fun lookAheadDays(days: Int) = tap("look ahead $days")

    override fun autoMove(on: Boolean) = tap("auto move $on")

    override fun cancelNearNextRepeat(days: Int?) = tap("cancel near $days")

    override fun askAfterMoves(moves: Int) = tap("ask after $moves")

    override fun lateMarkingDays(days: Int) = tap("late marking $days")

    override fun timeOfDay(
        part: PreferredTime,
        start: LocalTime,
        end: LocalTime,
    ) = tap("time of day $part $start $end")

    override fun addBusy() = tap("add busy")

    override fun editBusy(index: Int) = tap("edit busy $index")

    override fun draft(block: BusyBlockDto) {
        drafts += block
    }

    override fun saveBusy() = tap("save busy")

    override fun cancelBusy() = tap("cancel busy")

    override fun removeBusy(index: Int) = tap("remove busy $index")
}
