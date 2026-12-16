package app.stow.ui.setup

import kotlinx.datetime.DayOfWeek
import kotlin.time.Duration

/** Test tags of the setup screens; never shown to the user. */
object SetupTags {
    const val ENERGY_VALUE = "setup-energy-value"
    const val ENERGY_LESS = "setup-energy-less"
    const val ENERGY_MORE = "setup-energy-more"
    const val TASKS_VALUE = "setup-tasks-value"
    const val TASKS_LESS = "setup-tasks-less"
    const val TASKS_MORE = "setup-tasks-more"
    const val NEXT = "setup-next"
    const val QUESTION = "setup-question"
    const val START_VALUE = "setup-start-value"
    const val START_EARLIER = "setup-start-earlier"
    const val START_LATER = "setup-start-later"
    const val END_VALUE = "setup-end-value"
    const val END_EARLIER = "setup-end-earlier"
    const val END_LATER = "setup-end-later"
    const val SKIP = "setup-skip"
    const val SAVE = "setup-save"
    const val PROBLEM = "setup-problem"
    const val BUSY_ENERGY_QUESTION = "setup-busy-energy-question"
    const val REST_QUESTION = "setup-rest-question"

    /** The chip for [day] on the school-or-work step. */
    fun day(day: DayOfWeek): String = "setup-day-${day.name.lowercase()}"

    /** The choice of [points] energy points on the energy-and-rest step. */
    fun busyEnergy(points: Int): String = "setup-busy-energy-$points"

    /** The choice of [restAfter] on the energy-and-rest step. */
    fun rest(restAfter: Duration): String = "setup-rest-${restAfter.inWholeMinutes}"
}
