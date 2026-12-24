package app.stow.server.helper

import app.stow.api.MoveDto
import app.stow.api.MoveReasonDto
import app.stow.api.MoveTargetDto
import app.stow.api.OccurrenceDto
import app.stow.api.PauseDto
import app.stow.api.PlanSettingsDto
import app.stow.api.ReminderSettingsDto
import app.stow.api.TaskDto
import app.stow.api.ViewSettingsDto
import app.stow.api.helper.DayLevelDto
import app.stow.api.helper.HelperAlertDto
import app.stow.api.helper.HelperBusyDto
import app.stow.api.helper.HelperDayDto
import app.stow.api.helper.HelperEndedDto
import app.stow.api.helper.HelperExpiredDto
import app.stow.api.helper.HelperMoveDto
import app.stow.api.helper.HelperMoveReasonDto
import app.stow.api.helper.HelperMoveReasonKind
import app.stow.api.helper.HelperOccurrenceDto
import app.stow.api.helper.HelperPlan
import app.stow.api.helper.HelperProposalDto
import app.stow.api.helper.HelperPushPreview
import app.stow.api.helper.HelperPushTaskDto
import app.stow.api.helper.HelperSlidingDto
import app.stow.api.helper.HelperSlidingQuestionDto
import app.stow.api.helper.HelperTaskDto
import app.stow.api.helper.HelperWaitingDto
import app.stow.api.helper.toDto
import app.stow.domain.BusyBlock
import app.stow.domain.OccurrenceStatus
import app.stow.domain.forHelper
import app.stow.domain.helper.AlertSettings
import app.stow.domain.helper.BrowserAlertTimes
import app.stow.domain.helper.Permission
import app.stow.planner.CompletionStats
import app.stow.planner.LoadLevel
import app.stow.planner.PlanInput
import app.stow.planner.Planner
import app.stow.server.actions.LoadedPlan
import app.stow.server.actions.PushPreview
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

/** How far back the expired list reaches, as on the phone (Tasks "Expired tasks"). */
private const val EXPIRED_WINDOW_DAYS = 30

/** A user's whole plan as stored, private tasks included. Only for [HelperSerializer]. */
internal class StoredForHelper(
    val time: TimeOfAnswer,
    val tasks: List<TaskDto>,
    /** With the subtasks ticked for each time; null before the user has plan settings. */
    val plan: LoadedPlan?,
    val history: StoredHistory,
    val settings: StoredSettings,
    val ofHelper: StoredOfHelper,
) {
    val today: LocalDate get() = time.today
}

internal class StoredHistory(
    /** Oldest first. */
    val moves: List<MoveDto>,
    val sliding: SlidingQuestions,
)

/** The moment of the answer, and the user's time [zone]. */
internal class TimeOfAnswer(
    val now: Instant,
    val zone: TimeZone,
) {
    val today: LocalDate = now.toLocalDateTime(zone).date
}

/** What there is of the helper who gets the plan. */
internal class StoredOfHelper(
    /** The ids of the tasks they added. */
    val addedTasks: Set<String>,
    /** The alerts made for their connection that are still shown, newest first. */
    val alerts: List<HelperAlertDto>,
    /** The waiting and sliding tasks they have marked. */
    val handled: Set<Handled>,
    /** How they want their alerts; null when the connection has just ended. */
    val alertSettings: AlertSettings?,
    /** The user approves each task they add. */
    val askFirst: Boolean,
    /** The tasks they have added that wait for the user, oldest first. */
    val proposals: List<StoredProposal>,
)

internal class StoredSettings(
    /** Null before the user has any; the busy time has the private blocks too. */
    val plan: PlanSettingsDto?,
    val views: ViewSettingsDto,
    val reminders: ReminderSettingsDto,
)

/**
 * The one serializer for plan data that goes to a helper (spec 005 AC-17;
 * design §8.2). Everything is chosen from the tasks that are shared now, so
 * what belongs to a private task, or to a task that is gone, is left out
 * without having to be recognised. Of private tasks only their share of each
 * day's load is in the answer (AC-18).
 */
internal object HelperSerializer {
    fun serialize(
        stored: StoredForHelper,
        permissions: Set<Permission>,
    ): HelperPlan {
        val shared = stored.tasks.filterNot { it.private }.sortedBy { it.id }
        val sharedIds = shared.map { it.id }.toSet()
        val days = stored.plan?.let { daysOf(it.input) }.orEmpty()
        val (waiting, others) =
            stored.plan
                ?.occurrences
                .orEmpty()
                .filter { it.taskId in sharedIds }
                .partition { it.status == OccurrenceStatus.WAITING }
        val seesHistory = Permission.SEE_HISTORY in permissions
        val changesBusy = Permission.CHANGE_CAPACITY in permissions
        val changesOthers = Permission.CHANGE_SETTINGS in permissions
        val alerts =
            stored.ofHelper.alerts
                .filter { it.taskId in sharedIds }
                .takeIf { Permission.GET_ALERTS in permissions }
        return HelperPlan(
            today = stored.today,
            permissions = permissions.sorted(),
            tasks = shared.map { it.toHelper(addedByHelper = it.id in stored.ofHelper.addedTasks) },
            occurrences = others.filter { it.date >= stored.today }.map { it.toHelper() },
            days = days,
            busy =
                stored.plan
                    ?.input
                    ?.busy
                    .orEmpty()
                    .map { forHelper(it).toHelper(mayChange = changesBusy && !it.private) },
            waiting = if (seesHistory) waiting.map { it.toHelperWaiting(stored.ofHelper.handled) } else null,
            moves =
                if (seesHistory) {
                    stored.history.moves
                        .filter { it.taskId in sharedIds }
                        .map { it.toHelper(sharedIds) }
                } else {
                    null
                },
            expired = expiredOf(others, stored),
            viewSettings = stored.settings.views,
            planSettings =
                stored.settings.plan
                    ?.takeIf { changesBusy || changesOthers }
                    ?.toldToHelper(mayChangeBusy = changesBusy),
            reminderSettings = stored.settings.reminders.takeIf { changesOthers },
            statistics = if (seesHistory) endedOf(others) else null,
            alerts = alerts,
            sliding = if (seesHistory) slidingOf(others, stored) else null,
            alertSettings =
                stored.ofHelper.alertSettings
                    ?.toDto()
                    .takeIf { Permission.GET_ALERTS in permissions },
            toTell = toTell(alerts.orEmpty(), stored),
            askFirst = stored.ofHelper.askFirst,
            proposals = stored.ofHelper.proposals.map { it.toHelper() },
            slidingQuestions = questionsOf(others, stored, permissions),
        )
    }

    /** The ids of those of [alerts], which the helper gets, that the browser may tell of now (AC-37). */
    private fun toTell(
        alerts: List<HelperAlertDto>,
        stored: StoredForHelper,
    ): List<Long> {
        val settings = stored.ofHelper.alertSettings ?: return emptyList()
        return alerts
            .filter { it.closedAt == null }
            .filter { BrowserAlertTimes.mayTell(settings, stored.time.zone, it.madeAt, stored.time.now) }
            .map { it.id }
    }

    /** The open questions about the [shared] occurrences that are not Handled, by task id; none without permission. */
    private fun questionsOf(
        shared: List<OccurrenceDto>,
        stored: StoredForHelper,
        permissions: Set<Permission>,
    ): List<HelperSlidingQuestionDto> {
        if (Permission.ANSWER_SLIDING !in permissions) return emptyList()
        return shared
            .groupBy { it.taskId }
            .values
            .mapNotNull(stored.history.sliding::openFor)
            .filterNot { Handled(HandledKind.SLIDING, it.occurrence.named) in stored.ofHelper.handled }
            .map { HelperSlidingQuestionDto(it.occurrence.taskId, it.occurrence.repeatDate, it.date) }
            .sortedBy { it.taskId }
    }

    /** Those of the [shared] occurrences that keep sliding, unanswered and not Handled, in their order. */
    private fun slidingOf(
        shared: List<OccurrenceDto>,
        stored: StoredForHelper,
    ): List<HelperSlidingDto> =
        shared
            .filter(stored.history.sliding::slides)
            .filterNot { Handled(HandledKind.SLIDING, it.named) in stored.ofHelper.handled }
            .map { HelperSlidingDto(it.taskId, it.repeatDate, moves = it.moveCount) }

    /** Those of the [shared] occurrences that count in the statistics (AC-26), by date and then task id. */
    private fun endedOf(shared: List<OccurrenceDto>): List<HelperEndedDto> =
        shared
            .mapNotNull { occurrence ->
                CompletionStats.countsAsDone(occurrence.status)?.let { done ->
                    HelperEndedDto(occurrence.taskId, occurrence.date, done, occurrence.moveCount)
                }
            }.sortedWith(compareBy({ it.date }, { it.taskId }))

    /** Those of the [shared] occurrences that expired or were cancelled in the last 30 days, each with why. */
    private fun expiredOf(
        shared: List<OccurrenceDto>,
        stored: StoredForHelper,
    ): List<HelperExpiredDto> {
        val oldest = stored.today.minus(EXPIRED_WINDOW_DAYS, DateTimeUnit.DAY)
        return shared
            .filter { it.status == OccurrenceStatus.EXPIRED || it.status == OccurrenceStatus.CANCELLED }
            .filter { it.date >= oldest }
            .map {
                val reason = whyOut(it, stored.history.moves)
                HelperExpiredDto(it.taskId, it.repeatDate, it.date, reason, it.overrides, it.subtasksDone)
            }
    }

    /**
     * Why [occurrence] is out of the plan, as the phone says it: a cancelled one takes the reason of its task's
     * latest move to Cancelled, and without one the next repeat arrived.
     */
    private fun whyOut(
        occurrence: OccurrenceDto,
        moves: List<MoveDto>,
    ): HelperMoveReasonDto {
        if (occurrence.status == OccurrenceStatus.EXPIRED) {
            return HelperMoveReasonDto(HelperMoveReasonKind.DONE_BY_PASSED)
        }
        val cancel =
            moves
                .filter { it.taskId == occurrence.taskId && it.to == MoveTargetDto.Cancelled }
                .maxWithOrNull(compareBy({ it.madeAt }, { it.id }))
        return when (val reason = cancel?.reason) {
            is MoveReasonDto.NearNextRepeat -> {
                HelperMoveReasonDto(HelperMoveReasonKind.NEAR_NEXT_REPEAT, reason.nextDate)
            }

            else -> {
                HelperMoveReasonDto(HelperMoveReasonKind.NEXT_REPEAT_ARRIVED)
            }
        }
    }

    /**
     * What a push would do (AC-34), chosen from the shared ones of [tasks]: of
     * the private ones only how many move, and nothing about those that stay.
     */
    fun pushPreview(
        tasks: List<TaskDto>,
        preview: PushPreview?,
    ): HelperPushPreview {
        val titles = tasks.filterNot { it.private }.associate { it.id to it.title }
        val moving = preview?.moving.orEmpty()
        val shared = moving.mapNotNull { it.toHelperPush(titles) }
        return HelperPushPreview(
            moving = shared,
            privateMoving = moving.size - shared.size,
            staying = preview?.staying.orEmpty().mapNotNull { it.toHelperPush(titles) },
        )
    }

    /** Each day from today to the look-ahead limit, its load counted with private tasks. */
    private fun daysOf(input: PlanInput): List<HelperDayDto> =
        (0..input.settings.lookAheadDays).map { offset ->
            val date = input.now.date.plus(offset, DateTimeUnit.DAY)
            val share = Planner.dayShare(input, date)
            val limit = input.limits.on(date.dayOfWeek)
            HelperDayDto(
                date = date,
                energy = share.load.energy,
                energyLimit = limit.energy,
                privateEnergy = share.privateEnergy,
                tasks = share.load.count,
                taskLimit = limit.tasks,
                privateTasks = share.privateCount,
                level =
                    when (share.load.level) {
                        LoadLevel.ROOM_LEFT -> DayLevelDto.ROOM_LEFT
                        LoadLevel.FULL -> DayLevelDto.FULL
                        LoadLevel.OVER -> DayLevelDto.OVER
                    },
            )
        }
}

private fun TaskDto.toHelper(addedByHelper: Boolean): HelperTaskDto =
    HelperTaskDto(
        id = id,
        title = title,
        date = date,
        type = type,
        timeMode = timeMode,
        time = time,
        preferredTime = preferredTime,
        durationMinutes = durationMinutes,
        anchored = anchored,
        priority = priority,
        energy = energy,
        restAfterMinutes = restAfterMinutes,
        repeat = repeat,
        cancelNearNextRepeat = cancelNearNextRepeat,
        doneBy = doneBy,
        autoMoveOff = autoMoveOff,
        alertHelperAfterMinutes = alertHelperAfterMinutes,
        ifNotDone = ifNotDone,
        note = note,
        remindBefore = remindBefore,
        ownReminder = ownReminder,
        pictogram = pictogram,
        addedByHelper = addedByHelper,
        subtasks = subtasks,
    )

private fun StoredProposal.toHelper() = HelperProposalDto(id, madeAt, task.toHelper(addedByHelper = true))

private fun OccurrenceDto.toHelper(): HelperOccurrenceDto =
    HelperOccurrenceDto(
        taskId = taskId,
        repeatDate = repeatDate,
        date = date,
        time = time,
        status = status,
        moved = moveCount > 0,
        notMoved = notMoved,
        overrides = overrides,
        subtasksDone = subtasksDone,
    )

private fun OccurrenceDto.toHelperWaiting(handled: Set<Handled>): HelperWaitingDto =
    HelperWaitingDto(
        taskId = taskId,
        repeatDate = repeatDate,
        waitingSince = waitingSince,
        overrides = overrides,
        handled = Handled(HandledKind.WAITING, named) in handled,
        subtasksDone = subtasksDone,
    )

/** Null when the task is not in [sharedTitles]. */
private fun OccurrenceDto.toHelperPush(sharedTitles: Map<String, String>): HelperPushTaskDto? =
    sharedTitles[taskId]?.let { HelperPushTaskDto(taskId, repeatDate, overrides?.title ?: it, time) }

private fun BusyBlock.toHelper(mayChange: Boolean): HelperBusyDto =
    HelperBusyDto(
        days = days.sorted(),
        start = start,
        end = end,
        energy = energy,
        restAfterMinutes = restAfter.inWholeMinutes.toInt(),
        pauses = pauses.map { PauseDto(it.start, it.endInclusive) },
        title = title,
        mayChange = mayChange,
    )

private fun MoveDto.toHelper(sharedIds: Set<String>): HelperMoveDto =
    HelperMoveDto(
        id = id,
        taskId = taskId,
        fromDate = fromDate,
        fromTime = fromTime,
        to = to,
        reason = reason.toHelper(sharedIds),
        actor = actor,
        madeAt = madeAt,
    )

/** The reason, naming the task that got the room only when it is among [sharedIds]. */
private fun MoveReasonDto.toHelper(sharedIds: Set<String>): HelperMoveReasonDto =
    when (this) {
        MoveReasonDto.Automatic -> HelperMoveReasonDto(HelperMoveReasonKind.AUTOMATIC)
        MoveReasonDto.Push -> HelperMoveReasonDto(HelperMoveReasonKind.PUSH)
        MoveReasonDto.ByHand -> HelperMoveReasonDto(HelperMoveReasonKind.BY_HAND)
        MoveReasonDto.Undo -> HelperMoveReasonDto(HelperMoveReasonKind.UNDO)
        MoveReasonDto.NextRepeatArrived -> HelperMoveReasonDto(HelperMoveReasonKind.NEXT_REPEAT_ARRIVED)
        MoveReasonDto.DoneByPassed -> HelperMoveReasonDto(HelperMoveReasonKind.DONE_BY_PASSED)
        is MoveReasonDto.NearNextRepeat -> HelperMoveReasonDto(HelperMoveReasonKind.NEAR_NEXT_REPEAT, nextDate)
        MoveReasonDto.Postponed -> HelperMoveReasonDto(HelperMoveReasonKind.POSTPONED)
        is MoveReasonDto.MadeRoomFor -> madeRoomFor(taskId.takeIf { it in sharedIds })
    }

private fun madeRoomFor(sharedTaskId: String?): HelperMoveReasonDto =
    HelperMoveReasonDto(HelperMoveReasonKind.MADE_ROOM_FOR, taskId = sharedTaskId)
