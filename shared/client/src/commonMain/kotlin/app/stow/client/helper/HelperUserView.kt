package app.stow.client.helper

import app.stow.api.MoveDto
import app.stow.api.MoveReasonDto
import app.stow.api.helper.DayLevelDto
import app.stow.api.helper.HelperExpiredDto
import app.stow.api.helper.HelperMoveDto
import app.stow.api.helper.HelperMoveReasonKind
import app.stow.api.helper.HelperOccurrenceDto
import app.stow.api.helper.HelperPlan
import app.stow.api.helper.HelperWaitingDto
import app.stow.client.sync.ShownPlan
import app.stow.client.views.BusyItem
import app.stow.client.views.Today
import app.stow.client.views.TodayCalendars
import app.stow.client.views.TodayModel
import app.stow.client.views.Week
import app.stow.client.views.WeekModel
import app.stow.domain.Now
import app.stow.domain.OccurrenceStatus
import app.stow.planner.LoadLevel
import kotlinx.datetime.LocalDate

/**
 * The user's own Next, Today and Week as the helper sees them (slice 005 AC-25): the phone's models over the helper's
 * plan. Pure. The load is always the server's, which counts private tasks (AC-18); it is never worked out here.
 */
object HelperUserView {
    /**
     * [plan] as the phone's logic takes it, with the ids of [formOccurrenceId]. For what needs no load: `NextTask`,
     * `Moves.marks` and the subtasks. The moves are for the marks alone, so their reasons are left out: every one is
     * [MoveReasonDto.Automatic].
     */
    fun shownPlan(plan: HelperPlan): ShownPlan {
        val planned = plan.occurrences.map { it.forForm().copy(subtasksDone = it.subtasksDone) }
        val left = plan.waiting.orEmpty().map { it.asOccurrence() } + plan.expired.map { it.asOccurrence() }
        return plan.forTaskForm().copy(
            // One that expired today is in the plan's occurrences too.
            occurrences = (left.map { it.forForm() } + planned).distinctBy { it.id },
            moves = plan.moves.orEmpty().map { it.forMarks() },
            // The settings can lack the private blocks.
            settings = plan.planSettings?.copy(busy = plan.busy.map { it.asBlock() }),
            viewSettings = plan.viewSettings,
        )
    }

    /** Today, or another [day] in its layout. */
    fun today(
        plan: HelperPlan,
        now: Now,
        day: LocalDate = now.date,
    ): Today {
        val today = TodayModel.of(shownPlan(plan), now, nowOccurrenceId = null, day = day)
        val details = plan.viewSettings.today
        return today.copy(
            load = if (details.dayLoad) loadOf(plan, day) else null,
            busy = if (details.busyTime) busyOf(plan, day) else emptyList(),
        )
    }

    fun week(
        plan: HelperPlan,
        now: Now,
    ): Week {
        val week = WeekModel.of(shownPlan(plan), now)
        val details = plan.viewSettings.week
        val days =
            week.days.map {
                it.copy(
                    load = if (details.dayLoad) loadOf(plan, it.date) else null,
                    busy = if (details.busyTime) busyOf(plan, it.date) else emptyList(),
                )
            }
        return week.copy(days = days)
    }

    /** Null for a day the server gives no load for. */
    private fun loadOf(
        plan: HelperPlan,
        day: LocalDate,
    ): LoadLevel? =
        when (plan.days.firstOrNull { it.date == day }?.level) {
            DayLevelDto.ROOM_LEFT -> LoadLevel.ROOM_LEFT
            DayLevelDto.FULL -> LoadLevel.FULL
            DayLevelDto.OVER -> LoadLevel.OVER
            null -> null
        }

    private fun busyOf(
        plan: HelperPlan,
        day: LocalDate,
    ): List<BusyItem> = TodayCalendars.busyOn(plan.busy.map { it.asBlock() }, day)

    private fun HelperWaitingDto.asOccurrence() =
        HelperOccurrenceDto(
            taskId = taskId,
            repeatDate = repeatDate,
            date = repeatDate,
            time = null,
            status = OccurrenceStatus.WAITING,
            moved = false,
            notMoved = false,
            overrides = overrides,
        )

    private fun HelperExpiredDto.asOccurrence() =
        HelperOccurrenceDto(
            taskId = taskId,
            repeatDate = repeatDate,
            date = date,
            time = null,
            status =
                if (reason.kind == HelperMoveReasonKind.DONE_BY_PASSED) {
                    OccurrenceStatus.EXPIRED
                } else {
                    OccurrenceStatus.CANCELLED
                },
            moved = false,
            notMoved = false,
            overrides = overrides,
        )

    private fun HelperMoveDto.forMarks() =
        MoveDto(
            id = id,
            taskId = taskId,
            fromDate = fromDate,
            fromTime = fromTime,
            to = to,
            reason = MoveReasonDto.Automatic,
            actor = actor,
            madeAt = madeAt,
        )
}
