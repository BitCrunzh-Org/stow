package app.stow.ui.settings

import app.stow.api.Action
import app.stow.api.BusyBlockDto
import app.stow.api.DayLimitDto
import app.stow.api.PlanSettingsDto
import app.stow.api.TimeRangeDto
import app.stow.client.sync.ShownPlan
import app.stow.domain.PreferredTime
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalTime

/** The server's limits (the server refuses settings outside them). */
private const val MAX_LOOK_AHEAD_DAYS = 366
private const val MAX_GRACE_MINUTES = 1440
private const val MAX_SETTING_DAYS = 366

/** Why a plan-settings change was not sent; each has its own plain Danish sentence. */
enum class PlanSettingsProblem { NO_DAYS, END_NOT_AFTER_START, TITLE_TOO_LONG, PAUSE_ENDS_BEFORE_START }

/**
 * The busy block in the editor: [block] as edited; [index] is the place in the busy list it was opened from and
 * [original] the block as it was opened, both null for a new block. Busy blocks have no id, so saving and
 * removing look for [original] at [index] first and elsewhere in the list after a pull has moved it.
 */
data class BusyDraft(
    val index: Int?,
    val block: BusyBlockDto,
    val original: BusyBlockDto? = null,
)

/**
 * What the plan settings show: [settings] are the synced plan settings with the unsent changes on top (null
 * before the first setup has synced); [busyDraft] is the busy time being edited; [problem] says why the last
 * change was not sent.
 */
data class PlanSettingsState(
    val settings: PlanSettingsDto? = null,
    val busyDraft: BusyDraft? = null,
    val problem: PlanSettingsProblem? = null,
)

/**
 * The plan settings' state holder (plan 003 `settings`; AC-41, AC-50) over the shown plan. Each change sends one
 * `UpdatePlanSettings` with the whole settings to the queue, built on the latest shown settings, so quick
 * changes all stay; a change to the value it already has sends nothing, and so does any change before there
 * are plan settings. Numbers are kept between zero and the server's limits; ranges that do not end after they
 * start are not sent and the state names the problem instead. Busy time is edited in a draft ([BusyEditing])
 * that is sent only when saved. Busy titles are task text: nothing here logs.
 */
class PlanSettingsFlow private constructor(
    private val store: PlanSettingsStore,
) : BusyEditing by BusyDrafts(store) {
    constructor(
        plan: StateFlow<ShownPlan?>,
        enqueue: suspend (Action) -> Action,
    ) : this(PlanSettingsStore(plan, enqueue))

    val state: StateFlow<PlanSettingsState> = store.screen.asStateFlow()

    /** Reads the settings again from the shown plan (a pull or another change). */
    fun refresh() = store.refresh()

    suspend fun setDayLimit(
        day: DayOfWeek,
        energy: Int,
        tasks: Int,
    ) = store.change {
        it.copy(dayLimits = it.dayLimits + (day to DayLimitDto(energy.coerceAtLeast(0), tasks.coerceAtLeast(0))))
    }

    suspend fun setWakingHours(
        day: DayOfWeek,
        start: LocalTime,
        end: LocalTime,
    ) = store.changeRange(start, end) { settings, range ->
        settings.copy(wakingHours = settings.wakingHours + (day to range))
    }

    suspend fun setGracePeriod(minutes: Int) {
        store.change { it.copy(gracePeriodMinutes = minutes.coerceIn(0, MAX_GRACE_MINUTES)) }
    }

    suspend fun setLookAheadDays(days: Int) {
        store.change { it.copy(lookAheadDays = days.coerceIn(0, MAX_LOOK_AHEAD_DAYS)) }
    }

    suspend fun setAutoMove(on: Boolean) = store.change { it.copy(autoMove = on) }

    /** [days] null turns cancelling near the next repeat off. */
    suspend fun setCancelNearNextRepeat(days: Int?) =
        store.change { it.copy(cancelNearNextRepeatDays = days?.coerceIn(0, MAX_SETTING_DAYS)) }

    suspend fun setAskAfterMoves(moves: Int) {
        store.change { it.copy(askAfterMoves = moves.coerceIn(0, MAX_SETTING_DAYS)) }
    }

    suspend fun setLateMarkingDays(days: Int) {
        store.change { it.copy(lateMarkingDays = days.coerceIn(0, MAX_SETTING_DAYS)) }
    }

    /** Sets the hours of [part]; Any has no hours, so it sends nothing. */
    suspend fun setTimeOfDay(
        part: PreferredTime,
        start: LocalTime,
        end: LocalTime,
    ) {
        if (part == PreferredTime.ANY) return
        store.changeRange(start, end) { settings, range ->
            val times = settings.timesOfDay
            val changed =
                when (part) {
                    PreferredTime.MORNING -> times.copy(morning = range)
                    PreferredTime.AFTERNOON -> times.copy(afternoon = range)
                    PreferredTime.EVENING, PreferredTime.ANY -> times.copy(evening = range)
                }
            settings.copy(timesOfDay = changed)
        }
    }
}

/** The screen state and the one way a plan-settings change is sent, for [PlanSettingsFlow] and [BusyDrafts]. */
internal class PlanSettingsStore(
    private val plan: StateFlow<ShownPlan?>,
    private val enqueue: suspend (Action) -> Action,
) {
    val screen = MutableStateFlow(PlanSettingsState(settings = current()))
    private val lock = Mutex()

    fun current(): PlanSettingsDto? = plan.value?.settings

    fun refresh() {
        screen.update { it.copy(settings = current()) }
    }

    /**
     * Sends [edit] of the latest shown settings (the queue gives the action its id) unless it changes nothing or
     * there are no settings yet, and clears the problem.
     */
    suspend fun change(edit: (PlanSettingsDto) -> PlanSettingsDto) =
        lock.withLock {
            val before = current() ?: return@withLock
            val after = edit(before)
            if (after != before) enqueue(Action.UpdatePlanSettings(clientActionId = "", settings = after))
            screen.update { it.copy(settings = current(), problem = null) }
        }

    /** Sends [edit] with the range [start] to [end], or names the problem when it does not end after it starts. */
    suspend fun changeRange(
        start: LocalTime,
        end: LocalTime,
        edit: (PlanSettingsDto, TimeRangeDto) -> PlanSettingsDto,
    ) {
        if (end <= start) {
            screen.update { it.copy(problem = PlanSettingsProblem.END_NOT_AFTER_START) }
            return
        }
        change { edit(it, TimeRangeDto(start, end)) }
    }
}
