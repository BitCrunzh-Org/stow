package app.stow.ui.settings

import app.stow.api.Action
import app.stow.api.AppViewDto
import app.stow.api.ViewSettingsDto
import app.stow.client.sync.ShownPlan
import app.stow.client.views.ViewPrefs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * What the view settings show: [settings] are the synced view settings with the unsent changes on top (the
 * *Views* defaults before any sync); [detailsView] is the view whose detail switches and preview are shown.
 */
data class ViewSettingsState(
    val settings: ViewSettingsDto = ViewSettingsDto(),
    val detailsView: AppViewDto = AppViewDto.NEXT,
)

/**
 * The view settings' state holder (plan 003 `settings`; AC-21, AC-35, AC-49) over the shown [plan]. Each
 * change sends one `UpdateViewSettings` with the whole settings to [enqueue], built on the latest shown
 * settings, so quick changes all stay; a change to the value it already has sends nothing. Next cannot be
 * hidden, a hidden view cannot be the start view, and hiding the start view sets the start view back to Next
 * in the same change.
 */
class ViewSettingsFlow(
    private val plan: StateFlow<ShownPlan?>,
    private val enqueue: suspend (Action) -> Action,
) {
    private val screen = MutableStateFlow(ViewSettingsState(settings = current()))
    private val lock = Mutex()

    val state: StateFlow<ViewSettingsState> = screen.asStateFlow()

    /** Reads the settings again from the shown plan (a pull or another change). */
    fun refresh() {
        screen.update { it.copy(settings = current()) }
    }

    /** Picks the view the app opens on; a hidden view cannot be picked (AC-21). */
    suspend fun setStartView(view: AppViewDto) = change { it.withStartView(view) }

    /** Shows or hides Today or Week; Next is always shown (AC-21). */
    suspend fun setShown(
        view: AppViewDto,
        shown: Boolean,
    ) = change { it.withShown(view, shown) }

    /** Turns the Today calendar on or off (AC-35). */
    suspend fun setCalendarOn(on: Boolean) = change { it.copy(calendarOn = on) }

    /** Turns the subtask progress bar in Today and Week on or off, app-wide (spec 006 AC-12). */
    suspend fun setSubtaskProgress(on: Boolean) = change { it.copy(subtaskProgress = on) }

    /** Sets one detail switch of [view] (AC-35). */
    suspend fun setDetail(
        view: AppViewDto,
        detail: ViewDetail,
        on: Boolean,
    ) = change { it.withDetail(view, detail, on) }

    /** Shows the detail switches and preview of [view]; screen state only, nothing is sent. */
    fun showDetailsOf(view: AppViewDto) {
        screen.update { it.copy(detailsView = view) }
    }

    private suspend fun change(edit: (ViewSettingsDto) -> ViewSettingsDto) =
        lock.withLock {
            val before = current()
            if (edit(before) != before) enqueue(ViewPrefs.change(before, edit))
            refresh()
        }

    private fun current(): ViewSettingsDto = ViewPrefs.of(plan.value?.viewSettings)
}

/** These settings opening on [view]; unchanged when it is hidden. */
internal fun ViewSettingsDto.withStartView(view: AppViewDto): ViewSettingsDto =
    if (view in ViewPrefs.visibleViews(this)) copy(startView = view) else this

/** These settings with [view] shown or hidden; the app opens on Next when it would open on a hidden one. */
internal fun ViewSettingsDto.withShown(
    view: AppViewDto,
    shown: Boolean,
): ViewSettingsDto {
    val changed =
        when (view) {
            AppViewDto.NEXT -> this
            AppViewDto.TODAY -> copy(todayHidden = !shown)
            AppViewDto.WEEK -> copy(weekHidden = !shown)
        }
    val opensOnShown = changed.startView in ViewPrefs.visibleViews(changed)
    return if (opensOnShown) changed else changed.copy(startView = AppViewDto.NEXT)
}
