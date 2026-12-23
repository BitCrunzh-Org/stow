package app.stow.api

import kotlinx.serialization.Serializable

/** A view the app can open on (Views "Navigation"). */
enum class AppViewDto { NEXT, TODAY, WEEK }

/**
 * The user's view settings (spec 003 AC-49, AC-35; plan 003 "View settings
 * (AC-49, OQ-7 b)"): the start view, which views are hidden, whether the
 * calendar is on, and each view's detail switches. Every default is the
 * *Views* "Detail settings" table's value, so `ViewSettingsDto()` is what a
 * new account starts with, and JSON that leaves a field out reads as its
 * default. They hold only switches and an enum, never text, so they can hold
 * no task content.
 *
 * Decisions:
 * - Hidden views are two booleans, [todayHidden] and [weekHidden]: Next
 *   cannot be hidden (Views "Navigation"), so there is no way to say so.
 * - Each view's `icons` ("Vis ikoner", AC-35 "Icons") is the last field of
 *   its details, so settings saved before it existed read it as off.
 * - [subtaskProgress] ("Vis fremskridt for delopgaver", spec 006 AC-12) is
 *   app-wide and the last field, so settings saved before it existed, and a
 *   client that sends no value, read it as on.
 * - A [startView] that is hidden is accepted as it is; the views fall back to
 *   the first visible one (T-11), so a stored value never has to be refused.
 */
@Serializable
data class ViewSettingsDto(
    val startView: AppViewDto = AppViewDto.NEXT,
    val todayHidden: Boolean = false,
    val weekHidden: Boolean = false,
    val calendarOn: Boolean = true,
    val next: NextDetailsDto = NextDetailsDto(),
    val today: TodayDetailsDto = TodayDetailsDto(),
    val week: WeekDetailsDto = WeekDetailsDto(),
    val subtaskProgress: Boolean = true,
)

/** The Next view's detail switches; only the details the *Views* table uses there. */
@Serializable
data class NextDetailsDto(
    val time: Boolean = true,
    val anchorIcon: Boolean = true,
    val energy: Boolean = false,
    val priorityMark: Boolean = false,
    val thenLine: Boolean = false,
    val doneCount: Boolean = false,
    val movedMark: Boolean = false,
    val taskNote: Boolean = false,
    val icons: Boolean = false,
)

/** The Today view's detail switches; only the details the *Views* table uses there. */
@Serializable
data class TodayDetailsDto(
    val time: Boolean = true,
    val anchorIcon: Boolean = true,
    val energy: Boolean = false,
    val priorityMark: Boolean = false,
    val doneCount: Boolean = true,
    val dayLoad: Boolean = false,
    val busyTime: Boolean = true,
    val movedMark: Boolean = false,
    val taskNote: Boolean = false,
    val icons: Boolean = false,
)

/** The Week view's detail switches; only the details the *Views* table uses there. */
@Serializable
data class WeekDetailsDto(
    val time: Boolean = false,
    val anchorIcon: Boolean = true,
    val energy: Boolean = false,
    val priorityMark: Boolean = false,
    val doneCount: Boolean = false,
    val dayLoad: Boolean = true,
    val tasksPerDay: Boolean = true,
    val busyTime: Boolean = false,
    val movedMark: Boolean = false,
    val icons: Boolean = false,
)
