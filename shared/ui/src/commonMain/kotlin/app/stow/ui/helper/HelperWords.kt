// The words that several of the helper's pages use: of Plan (slice 005 AC-18, AC-24) and of permissions (AC-8).
@file:Suppress("ktlint:standard:filename")

package app.stow.ui.helper

import androidx.compose.runtime.Composable
import app.stow.api.RepeatRuleDto
import app.stow.api.helper.DayLevelDto
import app.stow.api.helper.HelperDayDto
import app.stow.client.helper.HelperMove
import app.stow.client.helper.HelperTaskStatus
import app.stow.client.views.ExpiredReason
import app.stow.client.views.MoveReasonKey
import app.stow.domain.helper.Permission
import app.stow.ui.resources.Res
import app.stow.ui.resources.helper_day_energy
import app.stow.ui.resources.helper_day_energy_private
import app.stow.ui.resources.helper_day_tasks
import app.stow.ui.resources.helper_day_tasks_private
import app.stow.ui.resources.helper_may_add_tasks
import app.stow.ui.resources.helper_may_answer_sliding
import app.stow.ui.resources.helper_may_change_capacity
import app.stow.ui.resources.helper_may_change_settings
import app.stow.ui.resources.helper_may_edit_added
import app.stow.ui.resources.helper_may_edit_all
import app.stow.ui.resources.helper_may_get_alerts
import app.stow.ui.resources.helper_may_mark
import app.stow.ui.resources.helper_may_move_tasks
import app.stow.ui.resources.helper_may_push_day
import app.stow.ui.resources.helper_may_see_history
import app.stow.ui.resources.helper_may_see_plan
import app.stow.ui.resources.helper_move_made_room
import app.stow.ui.resources.helper_moved
import app.stow.ui.resources.helper_repeat_every_n_days
import app.stow.ui.resources.helper_repeat_last_day
import app.stow.ui.resources.helper_repeat_monthly
import app.stow.ui.resources.helper_status_done
import app.stow.ui.resources.helper_status_missed
import app.stow.ui.resources.helper_status_not_marked
import app.stow.ui.resources.helper_status_planned
import app.stow.ui.resources.helper_status_skipped
import app.stow.ui.resources.load_full
import app.stow.ui.resources.load_over
import app.stow.ui.resources.moved_from
import app.stow.ui.resources.task_form_repeat_daily
import app.stow.ui.resources.task_form_repeat_yearly
import app.stow.ui.resources.waiting_since
import app.stow.ui.text.dayMonth
import app.stow.ui.text.dayName
import app.stow.ui.text.plainWords
import app.stow.ui.text.words
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.format
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/** "7 af 8 point, 2 fra private opgaver"; the share only when there is one. */
@Composable
internal fun energyWords(load: HelperDayDto): String =
    if (load.privateEnergy > 0) {
        stringResource(Res.string.helper_day_energy_private, load.energy, load.energyLimit, load.privateEnergy)
    } else {
        stringResource(Res.string.helper_day_energy, load.energy, load.energyLimit)
    }

/** "5 af 6 opgaver, 1 privat"; the share only when there is one. */
@Composable
internal fun tasksWords(load: HelperDayDto): String {
    val private = load.privateTasks
    return if (private > 0) {
        pluralStringResource(Res.plurals.helper_day_tasks_private, private, load.tasks, load.taskLimit, private)
    } else {
        stringResource(Res.string.helper_day_tasks, load.tasks, load.taskLimit)
    }
}

/** The level of a day that is full or over; a day with room left says nothing. */
@Composable
internal fun levelWords(load: HelperDayDto): String? =
    when (load.level) {
        DayLevelDto.ROOM_LEFT -> null
        DayLevelDto.FULL -> stringResource(Res.string.load_full)
        DayLevelDto.OVER -> stringResource(Res.string.load_over)
    }

internal fun HelperTaskStatus.words(): StringResource =
    when (this) {
        HelperTaskStatus.PLANNED -> Res.string.helper_status_planned
        HelperTaskStatus.NOT_MARKED -> Res.string.helper_status_not_marked
        HelperTaskStatus.DONE -> Res.string.helper_status_done
        HelperTaskStatus.SKIPPED -> Res.string.helper_status_skipped
        HelperTaskStatus.MISSED -> Res.string.helper_status_missed
    }

/** Where a moved task came from and why; only that it moved when the helper may not see [lastMove] (AC-20). */
@Composable
internal fun movedWords(lastMove: HelperMove?): String {
    if (lastMove == null) return stringResource(Res.string.helper_moved)
    val from = stringResource(Res.string.moved_from, lastMove.fromDate.format(dayMonth))
    return listOf(from, whyWords(lastMove)).joinToString(" · ")
}

/** Why the task moved; a task the helper cannot see is "another task" (AC-17). */
@Composable
internal fun whyWords(move: HelperMove): String {
    val forUnseen = move.why.key == MoveReasonKey.MADE_ROOM_FOR && move.why.madeRoomFor == null
    return if (forUnseen) stringResource(Res.string.helper_move_made_room) else move.why.words()
}

/** Why the task is on the expired list, in the phone's words. */
@Composable
internal fun ExpiredReason.words(): String {
    val nextDate = (this as? ExpiredReason.NearNextRepeat)?.nextDate?.format(dayMonth).orEmpty()
    return stringResource(kind.plainWords(), nextDate)
}

@Composable
internal fun waitingSinceWords(since: LocalDateTime): String {
    val day = since.date.format(dayMonth)
    return stringResource(Res.string.waiting_since, day)
}

/** How often the task comes; null for one that does not repeat. */
@Composable
internal fun repeatWords(rule: RepeatRuleDto): String? =
    when (rule) {
        RepeatRuleDto.None -> null
        RepeatRuleDto.Daily -> stringResource(Res.string.task_form_repeat_daily)
        is RepeatRuleDto.Weekdays -> rule.days.map { stringResource(it.dayName()) }.joinToString(", ")
        is RepeatRuleDto.EveryNDays -> stringResource(Res.string.helper_repeat_every_n_days, rule.n)
        is RepeatRuleDto.MonthlyOnDay -> stringResource(Res.string.helper_repeat_monthly, rule.day)
        RepeatRuleDto.MonthlyLastDay -> stringResource(Res.string.helper_repeat_last_day)
        RepeatRuleDto.Yearly -> stringResource(Res.string.task_form_repeat_yearly)
    }

/** What the helper may do with this permission (AC-8). */
internal fun Permission.words(): StringResource =
    when (this) {
        Permission.SEE_PLAN -> Res.string.helper_may_see_plan
        Permission.SEE_HISTORY -> Res.string.helper_may_see_history
        Permission.GET_ALERTS -> Res.string.helper_may_get_alerts
        Permission.ADD_TASKS -> Res.string.helper_may_add_tasks
        Permission.EDIT_ADDED -> Res.string.helper_may_edit_added
        Permission.EDIT_ALL -> Res.string.helper_may_edit_all
        Permission.MOVE_TASKS -> Res.string.helper_may_move_tasks
        Permission.ANSWER_SLIDING -> Res.string.helper_may_answer_sliding
        Permission.MARK -> Res.string.helper_may_mark
        Permission.CHANGE_CAPACITY -> Res.string.helper_may_change_capacity
        Permission.CHANGE_SETTINGS -> Res.string.helper_may_change_settings
        Permission.PUSH_DAY -> Res.string.helper_may_push_day
    }
