package app.stow.ui.next

import app.stow.api.Action
import app.stow.api.CancelNearNextRepeatDto
import app.stow.api.NextDetailsDto
import app.stow.api.OccurrenceDto
import app.stow.api.RepeatRuleDto
import app.stow.api.TaskDto
import app.stow.api.ViewSettingsDto
import app.stow.api.planSettingsDto
import app.stow.client.store.ServerCopy
import app.stow.client.sync.LocalApply
import app.stow.client.sync.ShownPlan
import app.stow.domain.DayLimit
import app.stow.domain.DayLimits
import app.stow.domain.IfNotDone
import app.stow.domain.Now
import app.stow.domain.OccurrenceStatus
import app.stow.domain.PreferredTime
import app.stow.domain.Priority
import app.stow.domain.TaskType
import app.stow.domain.TimeMode
import app.stow.domain.UserSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime

/**
 * Plans for the Next view tests (T-20): today is Tuesday 15 December 2026,
 * default plan settings in Europe/Copenhagen (grace period 30 minutes). Occurrence ids are
 * `occ-<name>`, task ids `task-<name>`.
 */
object NextFixtures {
    val TODAY: LocalDate = LocalDate(2026, 12, 15)

    /**
     * Default settings: the grace period is 30 minutes, and each task takes 30. Without plan settings
     * occurrence actions do not apply.
     */
    private val SETTINGS =
        planSettingsDto("Europe/Copenhagen", UserSettings.DEFAULT, DayLimits.everyDay(DayLimit(6, 5)), emptyList())

    fun at(
        hour: Int,
        minute: Int = 0,
    ): Now = Now(TODAY, LocalTime(hour, minute))

    /** A task open for the day (no time), Normal priority, 2 energy points. */
    fun openTask(
        name: String,
        title: String,
        repeat: RepeatRuleDto = RepeatRuleDto.None,
        priority: Priority = Priority.NORMAL,
    ): TaskDto = task(name, title, time = null, anchored = false, repeat = repeat).copy(priority = priority)

    /** A task at a fixed [time] of day. */
    fun fixedTask(
        name: String,
        title: String,
        time: LocalTime,
        anchored: Boolean = false,
    ): TaskDto = task(name, title, time, anchored, RepeatRuleDto.None)

    fun occurrenceOf(
        task: TaskDto,
        status: OccurrenceStatus = OccurrenceStatus.PLANNED,
    ): OccurrenceDto =
        OccurrenceDto(
            id = "occ-" + task.id.removePrefix("task-"),
            taskId = task.id,
            repeatDate = TODAY,
            date = TODAY,
            time = task.time,
            status = status,
            moveCount = 0,
            handPlaced = false,
            waitingSince = null,
            notMoved = false,
            postponedTo = null,
        )

    /** The server copy with one Planned occurrence today of each of [tasks]. */
    fun copyOf(
        vararg tasks: TaskDto,
        details: NextDetailsDto = NextDetailsDto(),
    ): ServerCopy {
        val occurrences = tasks.map { occurrenceOf(it) }
        return ServerCopy(tasks.toList(), occurrences, emptyList(), SETTINGS, ViewSettingsDto(next = details))
    }

    private fun task(
        name: String,
        title: String,
        time: LocalTime?,
        anchored: Boolean,
        repeat: RepeatRuleDto,
    ): TaskDto =
        TaskDto(
            id = "task-$name",
            title = title,
            date = TODAY,
            type = if (time == null) TaskType.HOUSEHOLD else TaskType.APPOINTMENT,
            timeMode = if (time == null) TimeMode.OPEN_FOR_DAY else TimeMode.FIXED_TIME,
            time = time,
            preferredTime = PreferredTime.ANY,
            durationMinutes = 30,
            anchored = anchored,
            priority = Priority.NORMAL,
            energy = 2,
            restAfterMinutes = 0,
            repeat = repeat,
            cancelNearNextRepeat = CancelNearNextRepeatDto.FollowUser,
            doneBy = null,
            autoMoveOff = false,
            alertHelperAfterMinutes = null,
            ifNotDone = IfNotDone.NOTHING,
            private = false,
            note = null,
        )
}

/**
 * The sync engine as the Next view sees it: a server copy with the unsent
 * actions applied by [LocalApply] (what `SyncEngine.plan` shows), `enqueue`
 * giving ids `action-1`, `action-2`, … and `cancel` taking an action back
 * while [holdOver] is false and the action was held (Done, Skip, Delete);
 * [takeBack] takes any unsent action back (the push, T-21).
 */
class FakeQueue(
    private var copy: ServerCopy,
    private val now: () -> Now,
) {
    private val unsent = mutableListOf<Action>()
    private val shown = MutableStateFlow<ShownPlan?>(LocalApply.shownPlan(copy, emptyList(), now()))

    /** Every action enqueued, in order, also the ones Undo took back. */
    val enqueued = mutableListOf<Action>()

    /** True once the 5 second hold has passed: Undo can no longer take an action back. */
    var holdOver = false

    val plan: StateFlow<ShownPlan?> = shown

    val unsentActions: List<Action> get() = unsent.toList()

    suspend fun enqueue(action: Action): Action {
        val queued = action.withId("action-${enqueued.size + 1}")
        enqueued += queued
        unsent += queued
        shown.value = LocalApply.shownPlan(copy, unsent, now())
        return queued
    }

    suspend fun cancel(clientActionId: String): Boolean {
        val action = unsent.firstOrNull { it.clientActionId == clientActionId }
        val held = action is Action.MarkDone || action is Action.MarkSkipped || action is Action.DeleteTask
        val canTakeBack = held && !holdOver
        if (action != null && canTakeBack) {
            unsent -= action
            shown.value = LocalApply.shownPlan(copy, unsent, now())
        }
        return canTakeBack
    }

    /**
     * A sync pull (spec 006 AC-11): the server copy becomes [change] of it, for example a tick made by a helper
     * or on another device; the unsent actions stay on top. Nothing is enqueued.
     */
    fun arrive(change: (ServerCopy) -> ServerCopy) {
        copy = change(copy)
        shown.value = LocalApply.shownPlan(copy, unsent, now())
    }

    /** Takes an unsent action back at once, held or not (a push not sent yet, AC-29); false when it is not queued. */
    fun takeBack(clientActionId: String): Boolean {
        val action = unsent.firstOrNull { it.clientActionId == clientActionId } ?: return false
        unsent -= action
        shown.value = LocalApply.shownPlan(copy, unsent, now())
        return true
    }

    @Suppress("CyclomaticComplexMethod") // one branch per kind of action the views send
    private fun Action.withId(id: String): Action =
        when (this) {
            is Action.MarkDone -> copy(clientActionId = id)
            is Action.UnmarkDone -> copy(clientActionId = id)
            is Action.MarkSkipped -> copy(clientActionId = id)
            is Action.PostponeReminder -> copy(clientActionId = id)
            is Action.MoveByHand -> copy(clientActionId = id)
            is Action.PostponeToAnotherDay -> copy(clientActionId = id)
            is Action.PushRestOfToday -> copy(clientActionId = id)
            is Action.UndoMoves -> copy(clientActionId = id)
            is Action.Unanchor -> copy(clientActionId = id)
            is Action.ReplanExpired -> copy(clientActionId = id)
            is Action.AddTask -> copy(clientActionId = id)
            is Action.EditTask -> copy(clientActionId = id)
            is Action.EditOccurrence -> copy(clientActionId = id)
            is Action.DeleteTask -> copy(clientActionId = id)
            is Action.UpdateViewSettings -> copy(clientActionId = id)
            is Action.UpdateReminderSettings -> copy(clientActionId = id)
            is Action.AnswerCheckIn -> copy(clientActionId = id)
            is Action.UpdatePlanSettings -> copy(clientActionId = id)
            is Action.MarkSubtask -> copy(clientActionId = id)
        }
}
