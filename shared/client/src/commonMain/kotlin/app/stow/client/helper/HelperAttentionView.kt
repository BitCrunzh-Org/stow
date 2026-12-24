package app.stow.client.helper

import app.stow.api.helper.HandledRequest
import app.stow.api.helper.HandledTaskDto
import app.stow.api.helper.HelperAlertDto
import app.stow.api.helper.HelperPlan
import app.stow.api.helper.HelperSlidingDto
import app.stow.api.helper.HelperTaskDto
import app.stow.api.helper.HelperWaitingDto
import app.stow.domain.helper.AlertEnd
import app.stow.domain.helper.AlertKind
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime

/** One thing in Attention, about one time of a shared task. [title] is task text: never log it. */
sealed interface HelperAttentionRow {
    val taskId: String
    val repeatDate: LocalDate
    val title: String

    /** What to send to take the whole row off the list; see [HelperActionSender.markHandled]. */
    val handled: HandledRequest

    /** An open alert, with the title it was made with. */
    data class Open(
        val alert: HelperAlertDto,
        override val handled: HandledRequest,
    ) : HelperAttentionRow {
        override val taskId get() = alert.taskId
        override val repeatDate get() = alert.repeatDate
        override val title get() = alert.title
    }

    /** A task on the waiting list. */
    data class Waiting(
        override val taskId: String,
        override val repeatDate: LocalDate,
        override val title: String,
        val waitingSince: LocalDateTime?,
        override val handled: HandledRequest,
    ) : HelperAttentionRow

    /** A task that has moved [moves] times and is now planned for [date]. */
    data class Sliding(
        override val taskId: String,
        override val repeatDate: LocalDate,
        override val title: String,
        val date: LocalDate,
        val time: LocalTime?,
        val moves: Int,
        override val handled: HandledRequest,
    ) : HelperAttentionRow

    /** An alert that closed because the task was marked done, at its `closedAt`. */
    data class Done(
        val alert: HelperAlertDto,
        override val handled: HandledRequest,
    ) : HelperAttentionRow {
        override val taskId get() = alert.taskId
        override val repeatDate get() = alert.repeatDate
        override val title get() = alert.title
    }
}

/** The Attention area's logic (slice 005 AC-23): pure, from the helper's plan alone. */
object HelperAttentionView {
    /**
     * What needs the helper: open alerts, newest first; waiting tasks, longest first; sliding tasks, the next to come
     * first; and what was marked done after an alert, the latest first. Empty when there is nothing.
     *
     * A waiting or sliding task with an open alert that says the same is one row, the alert's.
     */
    fun rows(plan: HelperPlan): List<HelperAttentionRow> = Attention(plan).rows()
}

private class Attention(
    private val plan: HelperPlan,
) {
    private val tasks = plan.tasks.associateBy { it.id }
    private val alerts =
        plan.alerts
            .orEmpty()
            .filter { it.taskId in tasks }
            .sortedByDescending { it.id }
    private val open = alerts.filter { it.closedAt == null }

    private val waiting =
        plan.waiting
            .orEmpty()
            .filterNot { it.handled }
            .mapNotNull { waits -> tasks[waits.taskId]?.let { waitingRow(it, waits) } }
            .sortedWith(
                compareBy<HelperAttentionRow.Waiting, LocalDateTime?>(nullsLast()) { it.waitingSince }.thenByName(),
            )

    private val sliding =
        plan.sliding
            .orEmpty()
            .mapNotNull { slides -> tasks[slides.taskId]?.let { slidingRow(it, slides) } }
            .sortedWith(
                compareBy<HelperAttentionRow.Sliding> { it.date }.thenBy(nullsLast()) { it.time }.thenByName(),
            )

    fun rows(): List<HelperAttentionRow> =
        open.sortedByDescending { it.madeAt }.map(::openRow) +
            waiting.withoutAlert(AlertKind.WAITING) +
            sliding.withoutAlert(AlertKind.KEEPS_SLIDING) +
            alerts
                .filter { it.closedAt != null && it.end == AlertEnd.DONE }
                .sortedByDescending { it.closedAt }
                .map { HelperAttentionRow.Done(it, HandledRequest(alerts = listOf(it.id))) }

    /** With the waiting or sliding task it says the same as, so that both are marked together. */
    private fun openRow(alert: HelperAlertDto): HelperAttentionRow.Open {
        val same =
            when (alert.kind) {
                AlertKind.WAITING -> waiting
                AlertKind.KEEPS_SLIDING -> sliding
                AlertKind.LATE, AlertKind.NOT_DONE, AlertKind.DONE_BY_AT_RISK -> emptyList()
            }.firstOrNull { it.time() == alert.time() }
        val handled = same?.handled ?: HandledRequest()
        return HelperAttentionRow.Open(alert, handled.copy(alerts = listOf(alert.id)))
    }

    private fun List<HelperAttentionRow>.withoutAlert(kind: AlertKind): List<HelperAttentionRow> {
        val told = open.filter { it.kind == kind }.map { it.time() }.toSet()
        return filter { it.time() !in told }
    }

    private fun waitingRow(
        task: HelperTaskDto,
        waits: HelperWaitingDto,
    ) = HelperAttentionRow.Waiting(
        taskId = task.id,
        repeatDate = waits.repeatDate,
        title = waits.overrides?.title ?: task.title,
        waitingSince = waits.waitingSince,
        handled = HandledRequest(waiting = listOf(HandledTaskDto(task.id, waits.repeatDate))),
    )

    /** Null when that time is not in the plan, as there is then nothing to say of it. */
    private fun slidingRow(
        task: HelperTaskDto,
        slides: HelperSlidingDto,
    ): HelperAttentionRow.Sliding? =
        plan.occurrences
            .firstOrNull { it.taskId == slides.taskId && it.repeatDate == slides.repeatDate }
            ?.let {
                HelperAttentionRow.Sliding(
                    taskId = task.id,
                    repeatDate = slides.repeatDate,
                    title = it.overrides?.title ?: task.title,
                    date = it.date,
                    time = it.time,
                    moves = slides.moves,
                    handled = HandledRequest(sliding = listOf(HandledTaskDto(task.id, slides.repeatDate))),
                )
            }
}

/** Which time of which task it is about. */
private fun HelperAttentionRow.time() = HandledTaskDto(taskId, repeatDate)

private fun HelperAlertDto.time() = HandledTaskDto(taskId, repeatDate)

/** What is equal so far, in the order of the task ids and then the days. */
private fun <T : HelperAttentionRow> Comparator<T>.thenByName(): Comparator<T> {
    val byTask = thenBy { it.taskId }
    return byTask.thenBy { it.repeatDate }
}
