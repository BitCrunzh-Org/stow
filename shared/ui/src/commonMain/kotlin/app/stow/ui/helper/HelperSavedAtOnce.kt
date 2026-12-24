package app.stow.ui.helper

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.stow.api.AppViewDto
import app.stow.api.ReminderSettingsDto
import app.stow.api.ViewSettingsDto
import app.stow.client.helper.HelperPlanState
import app.stow.client.helper.HelperSendResult
import app.stow.client.helper.HelperSettingsChange
import app.stow.domain.FollowUpLevel
import app.stow.domain.ReminderSound
import app.stow.ui.settings.ReminderSettingsActions
import app.stow.ui.settings.ViewDetail
import app.stow.ui.settings.ViewSettingsActions
import app.stow.ui.settings.withDetail
import app.stow.ui.settings.withShown
import app.stow.ui.settings.withStartView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.LocalTime
import org.jetbrains.compose.resources.StringResource
import kotlin.time.Instant

/** One tap: what to send, and how to put it [onto] settings. */
internal class SettingsTap<T : Any>(
    val change: HelperSettingsChange,
    val onto: (T) -> T,
) {
    /** When the plan on the page is from as this is saved; the next one has it, or what the user chose since. */
    var savedAt by mutableStateOf<Instant?>(null)
}

/**
 * Settings that are saved at each tap, as on the phone. The taps are sent one after the other and show at once. One
 * that is not done goes back to what the user has, with the [problem].
 */
@Stable
internal class SavedAtOnce<T : Any>(
    private val page: PageNow,
    private val scope: CoroutineScope,
    private val onLate: (StringResource) -> Unit,
    private val settingsIn: (HelperPlanState.Shown) -> T?,
    private val tapOf: (opened: T, chosen: T) -> SettingsTap<T>,
) {
    private var taps by mutableStateOf<List<SettingsTap<T>>>(emptyList())
    private val sending = Mutex()

    /** Goes up when the page is left, so that a tap from before says nothing on it afterwards. */
    private var visit = 0

    /** Why a tap was not done, until the next tap. */
    var problem by mutableStateOf<StringResource?>(null)
        private set

    /** All taps are done. */
    var isSaved by mutableStateOf(false)
        private set
    val isSending: Boolean get() = taps.any { it.savedAt == null }

    /** The settings in [shown] with what the helper has chosen. */
    fun onto(
        settings: T,
        shown: HelperPlanState.Shown,
    ): T = taps.filter { it.isNewerThan(shown) }.fold(settings) { chosen, tap -> tap.onto(chosen) }

    private fun SettingsTap<T>.isNewerThan(shown: HelperPlanState.Shown) = savedAt == null || savedAt == shown.fetchedAt

    fun change(choose: (T) -> T) {
        val shown = page.shown() ?: return
        val opened = settingsIn(shown)?.let { onto(it, shown) } ?: return
        val chosen = choose(opened)
        if (chosen != opened) add(tapOf(opened, chosen), shown)
    }

    private fun add(
        tap: SettingsTap<T>,
        shown: HelperPlanState.Shown,
    ) {
        taps = taps.filter { it.isNewerThan(shown) } + tap
        problem = null
        isSaved = false
        val mine = visit
        scope.launch { sending.withLock { if (tap in taps) send(tap, mine) } }
    }

    private suspend fun send(
        tap: SettingsTap<T>,
        mine: Int,
    ) {
        val result = page.sendSettings(tap.change)
        val now = page.shown()?.fetchedAt
        if (result == HelperSendResult.Done && now != null) tap.savedAt = now else taps -= tap
        when {
            result != HelperSendResult.Done -> {
                val words = result.words(isAlone = true)
                if (mine == visit) problem = words else onLate(words)
            }

            mine == visit -> {
                isSaved = problem == null && !isSending
            }
        }
    }

    /** The page is left: what is tapped is still sent. */
    fun leave() {
        visit++
        problem = null
        isSaved = false
    }

    /** The helper may no longer change them: what is not sent yet is dropped. */
    fun forget() {
        leave()
        taps = emptyList()
    }
}

/** The view settings. */
@Stable
internal class HelperViews(
    page: PageNow,
    scope: CoroutineScope,
    onLate: (StringResource) -> Unit,
) : ViewSettingsActions {
    val changes =
        SavedAtOnce(page, scope, onLate, { it.plan.viewSettings }) { opened: ViewSettingsDto, chosen ->
            HelperSettingsChange.Views(opened, chosen).let { SettingsTap(it, it::onto) }
        }

    /** The view whose details are listed. */
    var detailsView by mutableStateOf(AppViewDto.NEXT)
        private set

    override fun startView(view: AppViewDto) = changes.change { it.withStartView(view) }

    override fun shown(
        view: AppViewDto,
        shown: Boolean,
    ) = changes.change { it.withShown(view, shown) }

    override fun calendar(on: Boolean) = changes.change { it.copy(calendarOn = on) }

    override fun subtaskProgress(on: Boolean) = changes.change { it.copy(subtaskProgress = on) }

    override fun detailsOf(view: AppViewDto) {
        detailsView = view
    }

    override fun detail(
        view: AppViewDto,
        detail: ViewDetail,
        on: Boolean,
    ) = changes.change { it.withDetail(view, detail, on) }
}

/** The reminder settings and the follow-up level. */
@Stable
internal class HelperReminders(
    page: PageNow,
    scope: CoroutineScope,
    onLate: (StringResource) -> Unit,
) : ReminderSettingsActions {
    val changes =
        SavedAtOnce(page, scope, onLate, { it.plan.reminderSettings }) { opened: ReminderSettingsDto, chosen ->
            HelperSettingsChange.Reminders(opened, chosen).let { SettingsTap(it, it::onto) }
        }

    override fun bundleTime(time: LocalTime) = changes.change { it.copy(bundleTime = time) }

    override fun gentleRepeats(repeats: Int) = changes.change { it.copy(gentleRepeats = repeats) }

    override fun showTitles(on: Boolean) = changes.change { it.copy(showTitles = on) }

    override fun sound(sound: ReminderSound) = changes.change { it.copy(sound = sound) }

    override fun anchoredThroughFocus(on: Boolean) = changes.change { it.copy(anchoredThroughFocus = on) }

    override fun openTaskReminders(on: Boolean) = changes.change { it.copy(openTaskReminders = on) }

    override fun followUp(level: FollowUpLevel) = changes.change { it.copy(followUp = level) }
}
