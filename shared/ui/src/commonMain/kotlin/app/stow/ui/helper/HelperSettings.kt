package app.stow.ui.helper

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.stow.client.helper.HelperActions
import app.stow.client.helper.HelperPlanState
import app.stow.domain.helper.HelperAction
import app.stow.domain.helper.Permission
import app.stow.ui.resources.Res
import app.stow.ui.resources.settings_title
import app.stow.ui.settings.SettingsPage
import kotlinx.coroutines.CoroutineScope
import org.jetbrains.compose.resources.StringResource

/** The pages of the user's settings the helper may change now (slice 005 AC-10, AC-14, AC-33), if any. */
internal fun HelperPlanState.Shown.settingsPages(): List<SettingsPage> {
    if (plan.planSettings == null) return emptyList()
    val may = { action: HelperAction -> HelperActions.allows(action, connection) }
    return buildList {
        // Until the plan is told for this right, its busy time has blocks the helper cannot change.
        val isToldForIt = Permission.CHANGE_CAPACITY in plan.permissions
        if (may(HelperAction.CHANGE_CAPACITY_HOURS_OR_BUSY_TIME) && isToldForIt) {
            add(SettingsPage.DAYS)
            add(SettingsPage.BUSY)
        }
        if (may(HelperAction.CHANGE_OTHER_PLAN_SETTINGS)) add(SettingsPage.PLANNING)
        if (may(HelperAction.CHANGE_VIEW_SETTINGS)) add(SettingsPage.VIEWS)
        if (may(HelperAction.CHANGE_REMINDER_SETTINGS) && plan.reminderSettings != null) {
            add(SettingsPage.REMINDERS)
            add(SettingsPage.FOLLOW_UP)
        }
    }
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
    private var chosenTab by mutableStateOf<SettingsPage?>(null)
    private val sayLate = { words: StringResource ->
        problems.add(PageProblem(title = null, words, about = Res.string.settings_title))
    }
    val days = HelperDays(page, SheetSender(page, scope), sayLate)
    val busy = HelperBusyTime(page, SheetSender(page, scope), sayLate) { movesFocus = true }
    val planning = HelperPlanning(page, SheetSender(page, scope), sayLate)
    val views = HelperViews(page, scope, sayLate)
    val reminders = HelperReminders(page, scope, sayLate)

    /** Changes when another page is in the place of the one before. */
    val pageKey: Any get() = isOpen to (busy.draft != null)

    /** What had the focus is gone, until the page in its place has taken it (AC-44). */
    private var movesFocus = false

    /** The open one of [pages]: the one chosen, while the helper may change it. */
    fun tabAmong(pages: List<SettingsPage>): SettingsPage? = chosenTab?.takeIf { it in pages } ?: pages.firstOrNull()

    fun choose(tab: SettingsPage) {
        chosenTab = tab
    }

    fun open() {
        isOpen = true
        chosenTab = null
        movesFocus = true
    }

    /** Back to the plan. */
    fun close() {
        // Without the settings the button that opened them is not there.
        movesFocus = isOpen &&
            page
                .shown()
                ?.settingsPages()
                .orEmpty()
                .isNotEmpty()
        isOpen = false
        days.forget()
        busy.forget()
        planning.forget()
        views.changes.leave()
        reminders.changes.leave()
    }

    /** Forgets what is chosen on pages that are not among [pages], as the helper may no longer change it. */
    fun keepOnly(pages: List<SettingsPage>) {
        if (SettingsPage.DAYS !in pages) days.forget()
        if (SettingsPage.BUSY !in pages) busy.forget()
        if (SettingsPage.PLANNING !in pages) planning.forget()
        if (SettingsPage.VIEWS !in pages) views.changes.forget()
        if (SettingsPage.REMINDERS !in pages) reminders.changes.forget()
    }

    /** Whether to take the focus, once. */
    fun takesFocus(): Boolean = movesFocus.also { movesFocus = false }
}
