package app.stow.planner

import app.stow.domain.BusyBlock
import app.stow.domain.DayLimits
import app.stow.domain.Now
import app.stow.domain.Occurrence
import app.stow.domain.Task
import app.stow.domain.UserSettings
import app.stow.domain.WakingHours
import kotlinx.datetime.LocalDate

/** Everything the planner looks at. [now] is always passed in; the planner never reads the clock. */
data class PlanInput(
    val now: Now,
    val tasks: List<Task>,
    val occurrences: List<Occurrence>,
    val limits: DayLimits,
    val waking: WakingHours,
    val busy: List<BusyBlock>,
    val settings: UserSettings,
)

/** The planner's public API: pure, deterministic functions of a [PlanInput]. */
object Planner {
    /** The energy, task count and load level of [date] (AC-7, AC-8). */
    fun dayLoad(
        input: PlanInput,
        date: LocalDate,
    ): DayLoad = app.stow.planner.dayLoad(input, date)
}
