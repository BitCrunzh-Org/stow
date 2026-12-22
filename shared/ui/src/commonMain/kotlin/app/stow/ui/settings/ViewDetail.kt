package app.stow.ui.settings

import app.stow.api.AppViewDto
import app.stow.api.NextDetailsDto
import app.stow.api.TodayDetailsDto
import app.stow.api.ViewSettingsDto
import app.stow.api.WeekDetailsDto

/** One row of the *Views* "Detail settings" table (AC-35), in table order. */
enum class ViewDetail {
    TIME,
    ANCHOR_ICON,
    ENERGY,
    PRIORITY_MARK,
    THEN_LINE,
    DONE_COUNT,
    DAY_LOAD,
    TASKS_PER_DAY,
    BUSY_TIME,
    MOVED_MARK,
    TASK_NOTE,

    /** "Vis ikoner" (AC-35 "Icons", owner 2026-12-22): in all three views, off by default. */
    ICONS,
}

/**
 * The details [view] uses, in table order; the table's "Not used" rows are left out (AC-35). Week has no Done
 * count switch (AC-35, OQ-18: the owner left it out); its synced field stays and nothing shows it.
 */
fun detailsOf(view: AppViewDto): List<ViewDetail> {
    val defaults = ViewSettingsDto()
    val left = if (view == AppViewDto.WEEK) setOf(ViewDetail.DONE_COUNT) else emptySet()
    return ViewDetail.entries.filter { defaults.valueOf(view, it) != null && it !in left }
}

/** The switch of [detail] in [view]; false for a detail [view] does not use. */
fun ViewSettingsDto.isOn(
    view: AppViewDto,
    detail: ViewDetail,
): Boolean = valueOf(view, detail) ?: false

/** These settings with only the switch of [detail] in [view] set to [on]; unchanged for a detail it does not use. */
fun ViewSettingsDto.withDetail(
    view: AppViewDto,
    detail: ViewDetail,
    on: Boolean,
): ViewSettingsDto =
    when (view) {
        AppViewDto.NEXT -> next.with(detail, on)?.let { copy(next = it) }
        AppViewDto.TODAY -> today.with(detail, on)?.let { copy(today = it) }
        AppViewDto.WEEK -> week.with(detail, on)?.let { copy(week = it) }
    } ?: this

private fun ViewSettingsDto.valueOf(
    view: AppViewDto,
    detail: ViewDetail,
): Boolean? =
    when (view) {
        AppViewDto.NEXT -> next.valueOf(detail)
        AppViewDto.TODAY -> today.valueOf(detail)
        AppViewDto.WEEK -> week.valueOf(detail)
    }

private fun NextDetailsDto.valueOf(detail: ViewDetail): Boolean? =
    when (detail) {
        ViewDetail.TIME -> time
        ViewDetail.ANCHOR_ICON -> anchorIcon
        ViewDetail.ENERGY -> energy
        ViewDetail.PRIORITY_MARK -> priorityMark
        ViewDetail.THEN_LINE -> thenLine
        ViewDetail.DONE_COUNT -> doneCount
        ViewDetail.MOVED_MARK -> movedMark
        ViewDetail.TASK_NOTE -> taskNote
        ViewDetail.ICONS -> icons
        ViewDetail.DAY_LOAD, ViewDetail.TASKS_PER_DAY, ViewDetail.BUSY_TIME -> null
    }

private fun NextDetailsDto.with(
    detail: ViewDetail,
    on: Boolean,
): NextDetailsDto? =
    when (detail) {
        ViewDetail.TIME -> copy(time = on)
        ViewDetail.ANCHOR_ICON -> copy(anchorIcon = on)
        ViewDetail.ENERGY -> copy(energy = on)
        ViewDetail.PRIORITY_MARK -> copy(priorityMark = on)
        ViewDetail.THEN_LINE -> copy(thenLine = on)
        ViewDetail.DONE_COUNT -> copy(doneCount = on)
        ViewDetail.MOVED_MARK -> copy(movedMark = on)
        ViewDetail.TASK_NOTE -> copy(taskNote = on)
        ViewDetail.ICONS -> copy(icons = on)
        ViewDetail.DAY_LOAD, ViewDetail.TASKS_PER_DAY, ViewDetail.BUSY_TIME -> null
    }

private fun TodayDetailsDto.valueOf(detail: ViewDetail): Boolean? =
    when (detail) {
        ViewDetail.TIME -> time
        ViewDetail.ANCHOR_ICON -> anchorIcon
        ViewDetail.ENERGY -> energy
        ViewDetail.PRIORITY_MARK -> priorityMark
        ViewDetail.DONE_COUNT -> doneCount
        ViewDetail.DAY_LOAD -> dayLoad
        ViewDetail.BUSY_TIME -> busyTime
        ViewDetail.MOVED_MARK -> movedMark
        ViewDetail.TASK_NOTE -> taskNote
        ViewDetail.ICONS -> icons
        ViewDetail.THEN_LINE, ViewDetail.TASKS_PER_DAY -> null
    }

private fun TodayDetailsDto.with(
    detail: ViewDetail,
    on: Boolean,
): TodayDetailsDto? =
    when (detail) {
        ViewDetail.TIME -> copy(time = on)
        ViewDetail.ANCHOR_ICON -> copy(anchorIcon = on)
        ViewDetail.ENERGY -> copy(energy = on)
        ViewDetail.PRIORITY_MARK -> copy(priorityMark = on)
        ViewDetail.DONE_COUNT -> copy(doneCount = on)
        ViewDetail.DAY_LOAD -> copy(dayLoad = on)
        ViewDetail.BUSY_TIME -> copy(busyTime = on)
        ViewDetail.MOVED_MARK -> copy(movedMark = on)
        ViewDetail.TASK_NOTE -> copy(taskNote = on)
        ViewDetail.ICONS -> copy(icons = on)
        ViewDetail.THEN_LINE, ViewDetail.TASKS_PER_DAY -> null
    }

private fun WeekDetailsDto.valueOf(detail: ViewDetail): Boolean? =
    when (detail) {
        ViewDetail.TIME -> time
        ViewDetail.ANCHOR_ICON -> anchorIcon
        ViewDetail.ENERGY -> energy
        ViewDetail.PRIORITY_MARK -> priorityMark
        ViewDetail.DONE_COUNT -> doneCount
        ViewDetail.DAY_LOAD -> dayLoad
        ViewDetail.TASKS_PER_DAY -> tasksPerDay
        ViewDetail.BUSY_TIME -> busyTime
        ViewDetail.MOVED_MARK -> movedMark
        ViewDetail.ICONS -> icons
        ViewDetail.THEN_LINE, ViewDetail.TASK_NOTE -> null
    }

private fun WeekDetailsDto.with(
    detail: ViewDetail,
    on: Boolean,
): WeekDetailsDto? =
    when (detail) {
        ViewDetail.TIME -> copy(time = on)
        ViewDetail.ANCHOR_ICON -> copy(anchorIcon = on)
        ViewDetail.ENERGY -> copy(energy = on)
        ViewDetail.PRIORITY_MARK -> copy(priorityMark = on)
        ViewDetail.DONE_COUNT -> copy(doneCount = on)
        ViewDetail.DAY_LOAD -> copy(dayLoad = on)
        ViewDetail.TASKS_PER_DAY -> copy(tasksPerDay = on)
        ViewDetail.BUSY_TIME -> copy(busyTime = on)
        ViewDetail.MOVED_MARK -> copy(movedMark = on)
        ViewDetail.ICONS -> copy(icons = on)
        ViewDetail.THEN_LINE, ViewDetail.TASK_NOTE -> null
    }
