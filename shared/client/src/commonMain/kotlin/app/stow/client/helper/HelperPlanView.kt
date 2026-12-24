package app.stow.client.helper

import app.stow.api.BusyBlockDto
import app.stow.api.MoveTargetDto
import app.stow.api.helper.HelperBusyDto
import app.stow.api.helper.HelperMoveDto
import app.stow.api.helper.HelperMoveReasonDto
import app.stow.api.helper.HelperMoveReasonKind
import app.stow.api.helper.HelperOccurrenceDto
import app.stow.api.helper.HelperPlan
import app.stow.api.helper.HelperTaskDto
import app.stow.client.views.MoveOrder
import app.stow.client.views.MoveReasonKey
import app.stow.client.views.MoveWhy
import app.stow.client.views.SubtaskProgress
import app.stow.client.views.TodayCalendars
import app.stow.client.views.TodayOrder
import app.stow.client.views.TodayRow
import app.stow.domain.Now
import app.stow.domain.OccurrenceStatus
import kotlinx.datetime.LocalDate
import kotlinx.datetime.atTime

/**
 * Plan's logic (slice 005 AC-24): pure, from the helper's plan alone. `now` is the user's local date and time.
 * The order, busy time and reasons are the phone's (`app.stow.client.views`).
 */
object HelperPlanView {
    /** Each day of [plan], today first; empty before the user has plan settings. */
    fun days(
        plan: HelperPlan,
        now: Now,
    ): List<HelperPlanDay> {
        val rows = HelperRows(plan, now)
        val busy = plan.busy.map { it.asBlock() }
        return plan.days.map { day ->
            HelperPlanDay(
                date = day.date,
                isToday = day.date == now.date,
                load = day,
                tasks = rows.on(day.date),
                busy = TodayCalendars.busyOn(busy, day.date),
            )
        }
    }

    /** The occurrence of task [taskId] for [repeatDate], or null when it is no longer in the plan. */
    fun details(
        plan: HelperPlan,
        taskId: String,
        repeatDate: LocalDate,
        now: Now,
    ): HelperTaskDetails? {
        val rows = HelperRows(plan, now)
        val task = rows.tasksById[taskId]
        val row = plan.occurrences.firstOrNull { it.taskId == taskId && it.repeatDate == repeatDate }?.let(rows::of)
        return if (task == null || row == null) null else HelperTaskDetails(row, task, rows.history(taskId))
    }

    /** The phone's type for the same block. The helper cannot tell a private one, so neither can this. */
    private fun HelperBusyDto.asBlock() = BusyBlockDto(days, start, end, energy, restAfterMinutes, pauses, title)
}

/** Those of the subtasks [ids] that are still in the list of the task. */
internal fun HelperTaskDto.ownAmong(ids: List<String>): Set<String> = subtasks.map { it.id }.intersect(ids.toSet())

/** The rows and moves of one [plan] at [now]. */
internal class HelperRows(
    private val plan: HelperPlan,
    private val now: Now,
) {
    val tasksById: Map<String, HelperTaskDto> = plan.tasks.associateBy { it.id }

    private val movesByTask = plan.moves?.sortedWith(newestFirst)?.groupBy { it.taskId }

    fun on(date: LocalDate): List<HelperTaskRow> {
        val shown = plan.occurrences.filter { it.date == date }.mapNotNull(::of)
        val (timed, open) = shown.partition { it.time != null }
        return timed.sortedWith(compareBy(TodayOrder.withTime, ::asTodayRow)) +
            open.sortedWith(compareBy(TodayOrder.anyTime { tasksById[it]?.doneBy }, ::asTodayRow))
    }

    /** The row of [occurrence], or null when it has left its day or its task is not in the plan. */
    fun of(occurrence: HelperOccurrenceDto): HelperTaskRow? {
        val task = tasksById[occurrence.taskId]
        val status = statusOf(occurrence)
        if (task == null || status == null) return null
        val changed = occurrence.overrides
        return HelperTaskRow(
            taskId = task.id,
            repeatDate = occurrence.repeatDate,
            date = occurrence.date,
            time = occurrence.time,
            title = changed?.title ?: task.title,
            energy = changed?.energy ?: task.energy,
            durationMinutes = changed?.durationMinutes ?: task.durationMinutes,
            note = changed?.note ?: task.note,
            priority = task.priority,
            anchored = task.anchored,
            type = task.type,
            pictogram = task.pictogram,
            status = status,
            moved = occurrence.moved,
            notMoved = occurrence.notMoved,
            lastMove = if (occurrence.moved) lastMoveTo(occurrence) else null,
            progress = progressOf(task, occurrence),
        )
    }

    private fun progressOf(
        task: HelperTaskDto,
        occurrence: HelperOccurrenceDto,
    ): SubtaskProgress? {
        if (task.subtasks.isEmpty() || !plan.viewSettings.subtaskProgress) return null
        return SubtaskProgress(task.ownAmong(occurrence.subtasksDone).size, task.subtasks.size)
    }

    /** The moves of task [taskId], newest first; null when the helper may not see them. */
    fun history(taskId: String): List<HelperMove>? = movesByTask?.let { it[taskId].orEmpty().map(::moveOf) }

    private fun lastMoveTo(occurrence: HelperOccurrenceDto): HelperMove? =
        movesByTask
            ?.get(occurrence.taskId)
            ?.firstOrNull { (it.to as? MoveTargetDto.Slot)?.date == occurrence.date }
            ?.let(::moveOf)

    private fun statusOf(occurrence: HelperOccurrenceDto): HelperTaskStatus? =
        when (occurrence.status) {
            OccurrenceStatus.PLANNED -> {
                val start = occurrence.time?.let(occurrence.date::atTime)
                val passed = start != null && start < now.date.atTime(now.time)
                if (passed) HelperTaskStatus.NOT_MARKED else HelperTaskStatus.PLANNED
            }

            OccurrenceStatus.DONE -> {
                HelperTaskStatus.DONE
            }

            OccurrenceStatus.SKIPPED -> {
                HelperTaskStatus.SKIPPED
            }

            OccurrenceStatus.MISSED -> {
                HelperTaskStatus.MISSED
            }

            OccurrenceStatus.MOVED,
            OccurrenceStatus.CANCELLED,
            OccurrenceStatus.WAITING,
            OccurrenceStatus.EXPIRED,
            -> {
                null
            }
        }

    private fun moveOf(move: HelperMoveDto) =
        HelperMove(move.id, move.fromDate, move.fromTime, move.to, whyOf(move.reason), move.actor, move.madeAt)

    private fun whyOf(reason: HelperMoveReasonDto) =
        MoveWhy(keyOf(reason.kind), reason.nextDate, madeRoomFor = reason.taskId?.let { tasksById[it]?.title })

    private companion object {
        val newestFirst: Comparator<HelperMoveDto> =
            MoveOrder.oldestFirst<HelperMoveDto>({ it.madeAt }, { it.id }).reversed()

        fun keyOf(kind: HelperMoveReasonKind): MoveReasonKey =
            when (kind) {
                HelperMoveReasonKind.AUTOMATIC -> MoveReasonKey.AUTOMATIC
                HelperMoveReasonKind.PUSH -> MoveReasonKey.PUSH
                HelperMoveReasonKind.BY_HAND -> MoveReasonKey.BY_HAND
                HelperMoveReasonKind.UNDO -> MoveReasonKey.UNDO
                HelperMoveReasonKind.NEXT_REPEAT_ARRIVED -> MoveReasonKey.NEXT_REPEAT_ARRIVED
                HelperMoveReasonKind.DONE_BY_PASSED -> MoveReasonKey.DONE_BY_PASSED
                HelperMoveReasonKind.NEAR_NEXT_REPEAT -> MoveReasonKey.NEAR_NEXT_REPEAT
                HelperMoveReasonKind.POSTPONED -> MoveReasonKey.POSTPONED
                HelperMoveReasonKind.MADE_ROOM_FOR -> MoveReasonKey.MADE_ROOM_FOR
            }

        /** [row] as the phone's row, which its orders are made for. An occurrence is named by task and repeat date. */
        fun asTodayRow(row: HelperTaskRow) =
            TodayRow(
                occurrenceId = "${row.taskId} ${row.repeatDate}",
                taskId = row.taskId,
                repeatDate = row.repeatDate,
                date = row.date,
                time = row.time,
                title = row.title,
                energy = row.energy,
                durationMinutes = row.durationMinutes,
                note = row.note,
                priority = row.priority,
                anchored = row.anchored,
            )
    }
}
