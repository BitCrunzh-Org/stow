package app.stow.ui.helper

import app.stow.client.helper.HelperArea
import kotlinx.datetime.LocalDate

/** Test tags of the helper web app's own screens; never shown to the user. */
object HelperTags {
    const val NICKNAME = "helper-nickname"
    const val SIGN_OUT = "helper-sign-out"
    const val PROBLEM = "helper-problem"
    const val RETRY = "helper-retry"

    const val PAGE = "helper-page"
    const val TITLE = "helper-title"
    const val USER = "helper-user"
    const val HEADING = "helper-heading"
    const val COMING = "helper-coming"
    const val STATE = "helper-state"

    const val DAY = "helper-chosen-day"
    const val BUSY = "helper-busy"
    const val LEGEND = "helper-legend"
    const val DETAILS = "helper-details"
    const val DETAILS_CLOSE = "helper-details-close"
    const val HISTORY = "helper-history"

    fun area(area: HelperArea) = "helper-area-$area"

    fun day(date: LocalDate) = "helper-day-$date"

    fun task(
        taskId: String,
        repeatDate: LocalDate,
    ) = "helper-task-$taskId-$repeatDate"

    fun move(id: Long) = "helper-move-$id"
}
