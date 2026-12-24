package app.stow.ui.helper

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.stow.api.BusyBlockDto
import app.stow.api.DayLimitDto
import app.stow.api.PlanSettingsDto
import app.stow.api.TimeRangeDto
import app.stow.client.helper.HelperActions
import app.stow.client.helper.HelperPlanState
import app.stow.client.helper.HelperSettingsChange
import app.stow.domain.helper.HelperAction
import app.stow.ui.resources.Res
import app.stow.ui.resources.settings_title
import app.stow.ui.settings.BusyDraft
import app.stow.ui.settings.BusyTimeActions
import app.stow.ui.settings.DaysActions
import app.stow.ui.settings.PlanSettingsProblem
import app.stow.ui.settings.SettingsPage
import app.stow.ui.settings.cleaned
import app.stow.ui.settings.newBusyDraft
import app.stow.ui.settings.problemOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalTime
import org.jetbrains.compose.resources.StringResource
import kotlin.time.Instant

/** The settings the helper may change now (slice 005 AC-14, AC-33), if any. */
internal fun HelperPlanState.Shown.settingsToChange(): PlanSettingsDto? =
    plan.planSettings?.takeIf {
        HelperActions.allows(HelperAction.CHANGE_CAPACITY_HOURS_OR_BUSY_TIME, connection)
    }

/**
 * The page of Plan with the user's settings (slice 005 AC-33). What is chosen there and not saved is kept while the
 * helper looks at another area, and gone with [close], as on the phone's busy time.
 */
@Stable
internal class HelperSettings(
    private val page: PageNow,
    scope: CoroutineScope,
    problems: PageProblems,
) {
    var isOpen by mutableStateOf(false)
        private set
    var tab by mutableStateOf(PAGES.first())
    private val sayLate = { words: StringResource ->
        problems.add(PageProblem(title = null, words, about = Res.string.settings_title))
    }
    val days = HelperDays(page, SheetSender(page, scope), sayLate)
    val busy = HelperBusyTime(page, SheetSender(page, scope), sayLate) { movesFocus = true }

    /** Changes when another page is in the place of the one before. */
    val pageKey: Any get() = isOpen to (busy.draft != null)

    /** What had the focus is gone, until the page in its place has taken it (AC-44). */
    private var movesFocus = false

    fun open() {
        isOpen = true
        tab = PAGES.first()
        movesFocus = true
    }

    /** Back to the plan. */
    fun close() {
        // Without the settings the button that opened them is not there.
        movesFocus = isOpen && page.shown()?.settingsToChange() != null
        isOpen = false
        forget()
    }

    /** Forgets what is not saved, as the helper may no longer change it. */
    fun forget() {
        days.forget()
        busy.forget()
    }

    /** Whether to take the focus, once. */
    fun takesFocus(): Boolean = movesFocus.also { movesFocus = false }

    companion object {
        val PAGES = listOf(SettingsPage.DAYS, SettingsPage.BUSY)
    }
}

/** Day limits and waking hours: chosen first, then saved all at once. */
@Stable
internal class HelperDays(
    private val page: PageNow,
    private val sender: SheetSender,
    private val onLate: (StringResource) -> Unit,
) : DaysActions {
    private var change by mutableStateOf<HelperSettingsChange.Days?>(null)

    /** When the plan on the page is from as [change] is saved; the next one has it, or what the user chose since. */
    private var savedAt by mutableStateOf<Instant?>(null)
    val isSaved: Boolean get() = savedAt != null

    /** The day whose waking hours were not taken, as they would end before they start. */
    var problemDay by mutableStateOf<DayOfWeek?>(null)
        private set
    val problem: StringResource? get() = sender.problem

    /** The user's [settings] in [shown] with what the helper has chosen. */
    fun onto(
        settings: PlanSettingsDto,
        shown: HelperPlanState.Shown,
    ): PlanSettingsDto = change?.takeIf { savedAt == null || savedAt == shown.fetchedAt }?.onto(settings) ?: settings

    override fun dayLimit(
        day: DayOfWeek,
        energy: Int,
        tasks: Int,
    ) = edit {
        it.copy(dayLimits = it.dayLimits + (day to DayLimitDto(energy.coerceAtLeast(0), tasks.coerceAtLeast(0))))
    }

    override fun wakingHours(
        day: DayOfWeek,
        start: LocalTime,
        end: LocalTime,
    ) {
        if (end <= start) {
            problemDay = day
        } else {
            edit { it.copy(wakingHours = it.wakingHours + (day to TimeRangeDto(start, end))) }
        }
    }

    /** Begins from the settings as they are now, so what the user has changed since is not taken for the helper's. */
    private fun edit(choose: (PlanSettingsDto) -> PlanSettingsDto) {
        val shown = page.shown()
        val now = shown?.settingsToChange() ?: return
        change = HelperSettingsChange.Days(now, choose(onto(now, shown)))
        savedAt = null
        problemDay = null
        sender.problem = null
    }

    fun save() {
        val sent = change?.takeIf { savedAt == null && it.chosen != it.opened } ?: return
        problemDay = null
        sender.send({ page.sendSettings(sent) }, { it.words(isAlone = true) }, onLate) {
            // Not when something else has been chosen since.
            if (change === sent) savedAt = page.shown()?.fetchedAt
        }
    }

    fun forget() {
        sender.startOver()
        change = null
        savedAt = null
        problemDay = null
    }
}

/** Busy time, saved one at a time from a [draft], which stays open until the server has it. */
@Stable
internal class HelperBusyTime(
    private val page: PageNow,
    private val sender: SheetSender,
    private val onLate: (StringResource) -> Unit,
    private val onPage: () -> Unit,
) : BusyTimeActions {
    var draft by mutableStateOf<BusyDraft?>(null)
        private set
    var invalid by mutableStateOf<PlanSettingsProblem?>(null)
        private set
    val problem: StringResource? get() = sender.problem

    private val settings: PlanSettingsDto? get() = page.shown()?.settingsToChange()

    /** The settings as they were when the draft was opened. */
    private var opened: PlanSettingsDto? = null

    /** What was sent last from the open draft. */
    private var tried: HelperSettingsChange.Busy? = null

    override fun addBusy() = open(newBusyDraft())

    override fun editBusy(index: Int) {
        settings?.busy?.getOrNull(index)?.let { open(BusyDraft(index, it, original = it)) }
    }

    private fun open(new: BusyDraft) {
        forget()
        opened = settings
        draft = new
        onPage()
    }

    override fun draft(block: BusyBlockDto) {
        draft = draft?.copy(block = block)
        invalid = null
        sender.problem = null
    }

    override fun saveBusy() {
        val block = draft?.block?.cleaned() ?: return
        invalid = problemOf(block)
        if (invalid == null) send(block)
    }

    override fun removeBusy(index: Int) = send(block = null)

    override fun cancelBusy() {
        forget()
        onPage()
    }

    /** Sends the draft as [block], or removes the busy time it was opened on. */
    private fun send(block: BusyBlockDto?) {
        goOnFromLastTry()
        val change = HelperSettingsChange.Busy(opened ?: return, draft?.original, block)
        val isSent =
            sender.send({ page.sendSettings(change) }, { it.words(isAlone = true) }, onLate) {
                forget()
                onPage()
            }
        if (isSent) tried = change
    }

    /** When only the answer to the last try was lost, that is the busy time to change now. */
    private fun goOnFromLastTry() {
        val now = settings
        val last = tried
        if (now == null || last?.block == null || last.onto(now) != now) return
        opened = now
        draft = draft?.copy(original = last.block)
        tried = null
    }

    fun forget() {
        sender.startOver()
        opened = null
        tried = null
        draft = null
        invalid = null
    }
}
