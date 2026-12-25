package app.stow.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.runComposeUiTest
import app.stow.api.AccountDto
import app.stow.api.Action
import app.stow.api.ActorDto
import app.stow.api.MoveTargetDto
import app.stow.api.RejectReason
import app.stow.api.ViewSettingsDto
import app.stow.client.store.ActionKind
import app.stow.client.store.Notice
import app.stow.client.sync.ShownPlan
import app.stow.client.sync.SyncStatus
import app.stow.client.views.FormHelper
import app.stow.client.views.HistoryRow
import app.stow.client.views.MoveReasonKey
import app.stow.client.views.MoveWhy
import app.stow.client.views.PreviewSource
import app.stow.client.views.PushPreviewText
import app.stow.client.views.PushScreen
import app.stow.client.views.StayingTask
import app.stow.client.views.TaskForms
import app.stow.domain.TimeMode
import app.stow.ui.A11yFixtures.noActions
import app.stow.ui.helpers.ALL_PERMISSIONS
import app.stow.ui.helpers.HelpersPagePhone
import app.stow.ui.helpers.HelpersPageServer
import app.stow.ui.helpers.HelpersTags
import app.stow.ui.helpers.NOBODY
import app.stow.ui.helpers.bo
import app.stow.ui.nav.ShellState
import app.stow.ui.nav.ShellTags
import app.stow.ui.nav.StowShell
import app.stow.ui.next.NextFixtures.at
import app.stow.ui.next.NextScreen
import app.stow.ui.next.NextTags
import app.stow.ui.resources.Res
import app.stow.ui.resources.next_anchored
import app.stow.ui.settings.AccountActions
import app.stow.ui.settings.AccountState
import app.stow.ui.settings.PlanSettingsActions
import app.stow.ui.settings.PlanSettingsFixtures.SETTINGS
import app.stow.ui.settings.PlanSettingsState
import app.stow.ui.settings.ReminderSettingsActions
import app.stow.ui.settings.ReminderSettingsState
import app.stow.ui.settings.SettingsPage
import app.stow.ui.settings.SettingsScreen
import app.stow.ui.settings.SettingsTags
import app.stow.ui.settings.ViewSettingsActions
import app.stow.ui.settings.ViewSettingsState
import app.stow.ui.settings.page
import app.stow.ui.setup.SetupScreen
import app.stow.ui.setup.SetupState
import app.stow.ui.setup.SetupStep
import app.stow.ui.signin.SignInScreen
import app.stow.ui.signin.SignInState
import app.stow.ui.signin.SignInStep
import app.stow.ui.task.HistoryActions
import app.stow.ui.task.HistoryScreen
import app.stow.ui.task.HistoryState
import app.stow.ui.task.TaskFormActions
import app.stow.ui.task.TaskFormLook
import app.stow.ui.task.TaskFormScreen
import app.stow.ui.task.TaskFormState
import app.stow.ui.task.TaskSheetActions
import app.stow.ui.task.TaskSheetTags
import app.stow.ui.task.TaskSheetView
import app.stow.ui.today.PushScreenState
import app.stow.ui.today.TodayActions
import app.stow.ui.today.TodayScreen
import app.stow.ui.today.TodayTags
import app.stow.ui.week.WeekActions
import app.stow.ui.week.WeekScreen
import app.stow.ui.week.WeekTags
import app.stow.ui.week.WeekUiFixtures.FRIDAY
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * T-29 screen reader labels (spec 003 AC-43; OQ-11 (a) #80): every control that has only an icon (tick,
 * anchor, plus, settings, moved mark, close, priority mark …) has a Danish label for the screen reader.
 *
 * Compose UI tests on the JVM target (CI; also the sandbox with `--offline`). Each main screen is shown with
 * as much on it as it can hold ([A11yFixtures]: every detail switch on, moved marks, sheets open) and every
 * node a screen reader can activate (a click action, so also toggles, tabs and chips) must say what it is:
 * shown text or a content description, after merging with its children. A control that shows only an icon
 * and has neither is read out as an unnamed "button".
 *
 * The labels are Danish because they come from `strings.xml` (Danish is the default language), which
 * [HardCodedTextTest] guards; here only their presence is checked. Marks that are not controls (anchor,
 * priority) are checked by name further down, as they have no click action to find them by.
 */
@OptIn(ExperimentalTestApi::class)
class ScreenReaderLabelTest {
    private fun SemanticsNode.says(): String {
        val text = config.getOrNull(SemanticsProperties.Text).orEmpty().joinToString(" ") { it.text }
        val description = config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().joinToString(" ")
        val editable = config.getOrNull(SemanticsProperties.EditableText)?.text.orEmpty()
        return listOf(text, description, editable).joinToString(" ").trim()
    }

    private fun SemanticsNode.describe(): String {
        val tag = config.getOrNull(SemanticsProperties.TestTag) ?: "(no test tag)"
        val role = config.getOrNull(SemanticsProperties.Role)?.toString() ?: "no role"
        return "$tag [$role] at $boundsInRoot"
    }

    /** Every control on the screen has words a screen reader can say. */
    private fun ComposeUiTest.assertEveryControlIsLabelled(screen: String) {
        waitForIdle()
        val controls = onAllNodes(hasClickAction()).fetchSemanticsNodes()
        assertTrue(controls.isNotEmpty(), "$screen shows no controls, so the check proves nothing")

        val unnamed = controls.filter { it.says().isEmpty() }

        assertTrue(
            unnamed.isEmpty(),
            "$screen has controls a screen reader cannot name (add a Danish label from strings.xml; a " +
                "full-screen tap-to-close backdrop needs one too, or must be hidden from the screen reader):\n" +
                unnamed.joinToString("\n") { it.describe() },
        )
    }

    /**
     * The control or mark tagged [tag] has a label. A control is read with its children merged (an icon
     * button's label sits on its icon); a mark sits inside a row that merges it, so it is looked up in the
     * unmerged tree when the merged tree has no node with its tag.
     */
    private fun ComposeUiTest.assertLabelled(
        tag: String,
        what: String,
    ) {
        val merged = onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
        val node = if (merged) onNodeWithTag(tag) else onNodeWithTag(tag, useUnmergedTree = true)
        runCatching { node.performScrollTo() }
        val label = node.screenReaderLabel()
        val text = node.shownText()
        assertTrue((label + text).isNotBlank(), "the $what ($tag) has no screen reader label")
    }

    private fun text(resource: StringResource): String = runBlocking { getString(resource) }

    private fun ComposeUiTest.show(content: @Composable () -> Unit) = setContent(content)

    // ---- Every control on each main screen -------------------------------------

    @Test
    fun `AC-43 every control in the app frame has a screen reader label`() =
        runComposeUiTest {
            val notice = Notice(1, RejectReason.TOO_LATE, ActionKind.MARK_DONE, "task-1", "Vasketøj")
            show {
                StowShell(
                    state =
                        ShellState(
                            ViewSettingsDto(),
                            SyncStatus.Quiet,
                            listOf(notice),
                            TimeZone.of("Europe/Copenhagen"),
                        ),
                    onAdd = {},
                    onSettings = {},
                    onDismissNotice = {},
                ) { _ -> }
            }

            assertEveryControlIsLabelled("the app frame (bottom bar, plus, settings, notice)")
        }

    @Test
    fun `AC-43 every control on Next with all details on has a screen reader label`() =
        runComposeUiTest {
            show { NextScreen(A11yFixtures.next(), noActions()) }

            assertEveryControlIsLabelled("Next")
        }

    @Test
    fun `AC-43 every control in the Postpone sheet has a screen reader label`() =
        runComposeUiTest {
            show { NextScreen(A11yFixtures.nextWithPostpone(), noActions()) }

            assertEveryControlIsLabelled("the Postpone sheet")
        }

    @Test
    fun `AC-43 every control on Today with all details on has a screen reader label`() =
        runComposeUiTest {
            show { TodayScreen(A11yFixtures.today(), PushScreenState(), noActions<TodayActions>()) }

            assertEveryControlIsLabelled("Today")
        }

    @Test
    fun `AC-43 AC-40 every control on an earlier day has a screen reader label`() =
        runComposeUiTest {
            show { TodayScreen(A11yFixtures.yesterday(), PushScreenState(), noActions<TodayActions>()) }

            assertEveryControlIsLabelled("an earlier day")
            assertLabelled(TodayTags.DAY_BEFORE, "arrow back")
            assertLabelled(TodayTags.DAY_AFTER, "arrow forward")
        }

    @Test
    fun `AC-43 every control on the push screen has a screen reader label`() =
        runComposeUiTest {
            val preview =
                PushScreen(PushPreviewText(3, listOf(StayingTask("Medicin", LocalTime(20, 0)))), PreviewSource.SERVER)
            val push = PushScreenState(open = true, preview = preview)
            show { TodayScreen(A11yFixtures.today(), push, noActions<TodayActions>()) }

            assertEveryControlIsLabelled("the push screen")
        }

    @Test
    fun `AC-43 every control on Week with all details on has a screen reader label`() =
        runComposeUiTest {
            show { WeekScreen(A11yFixtures.week(), noActions<WeekActions>()) }

            assertEveryControlIsLabelled("Week")
        }

    @Test
    fun `AC-43 every control in the waiting list has a screen reader label`() =
        runComposeUiTest {
            show { WeekScreen(A11yFixtures.weekWithWaitingList(), noActions<WeekActions>()) }

            assertEveryControlIsLabelled("the waiting list")
        }

    @Test
    fun `AC-43 every control in an opened moved mark has a screen reader label`() =
        runComposeUiTest {
            show { WeekScreen(A11yFixtures.weekWithMarkOpen(), noActions<WeekActions>()) }

            assertEveryControlIsLabelled("the moved mark sheet")
        }

    @Test
    fun `AC-43 every control in the task sheet has a screen reader label`() =
        runComposeUiTest {
            show { TaskSheetView(A11yFixtures.taskSheet(), noActions<TaskSheetActions>()) }

            assertEveryControlIsLabelled("the task sheet")
        }

    @Test
    fun `AC-43 every control in the add form with time and more shown has a screen reader label`() =
        runComposeUiTest {
            val form = TaskForms.add(ShownPlan(emptyList(), emptyList(), emptyList(), null), at(15, 0), "task-new-1")
            val state = TaskFormState(form = form, timeShown = true, moreShown = true)
            show { TaskFormScreen(state, noActions<TaskFormActions>()) }

            assertEveryControlIsLabelled("the add form")
        }

    @Test
    fun `AC-23 every control in the add form with an own reminder has a screen reader label`() =
        runComposeUiTest {
            val form = TaskForms.add(ShownPlan(emptyList(), emptyList(), emptyList(), null), at(15, 0), "task-new-1")
            val state = TaskFormState(form = form.copy(ownReminder = LocalTime(9, 30)), moreShown = true)
            show { TaskFormScreen(state, noActions<TaskFormActions>()) }

            assertEveryControlIsLabelled("the add form with an own reminder")
        }

    @Test
    fun `AC-23 every control in the add form with a time and its Remind choices has a screen reader label`() =
        runComposeUiTest {
            val form = TaskForms.add(ShownPlan(emptyList(), emptyList(), emptyList(), null), at(15, 0), "task-new-1")
            val fixed = form.copy(timeMode = TimeMode.FIXED_TIME, time = LocalTime(10, 0))
            show { TaskFormScreen(TaskFormState(form = fixed, timeShown = true, moreShown = true), noActions()) }

            assertEveryControlIsLabelled("the add form with Remind")
        }

    @Test
    fun `slice 005 AC-44 every control in the form with the helper fields has a screen reader label`() =
        runComposeUiTest {
            val state = TaskFormState(form = A11yFixtures.formForHelper(), timeShown = true, moreShown = true)
            show { TaskFormScreen(state, noActions(), TaskFormLook(helper = FormHelper.ALERTED)) }

            assertEveryControlIsLabelled("the form with the helper fields")
        }

    @Test
    fun `slice 005 AC-44 every control on the Helpers page has a screen reader label`() {
        val asks = bo(asks = ALL_PERMISSIONS)
        listOf(NOBODY to HelpersTags.INVITE, asks to HelpersTags.APPROVE).forEach { (overview, shown) ->
            runComposeUiTest {
                val server = HelpersPageServer().apply { this.overview = overview }
                val phone = HelpersPagePhone(this, server).apply { open(isSmall = true) }
                phone.await(shown)

                assertEveryControlIsLabelled("the Helpers page")
                phone.close()
            }
        }
    }

    @Test
    fun `AC-43 every control in a task history has a screen reader label`() =
        runComposeUiTest {
            val rows =
                listOf(
                    HistoryRow(
                        2,
                        A11yFixtures.laundry.date,
                        LocalTime(9, 0),
                        MoveTargetDto.Slot(FRIDAY, null),
                        MoveWhy(MoveReasonKey.BY_HAND),
                        ActorDto.USER,
                        Action.UndoMoves("", listOf(2L)),
                    ),
                )
            show { HistoryScreen(HistoryState("task-laundry", "Vasketøj", rows), noActions<HistoryActions>()) }

            assertEveryControlIsLabelled("the history")
        }

    private fun ComposeUiTest.showSettings(
        planSettings: PlanSettingsState = PlanSettingsState(settings = SETTINGS),
        account: AccountState = AccountState(),
        reminders: ReminderSettingsState = ReminderSettingsState(),
    ) = show {
        SettingsScreen(
            views = ViewSettingsState(),
            viewActions = noActions<ViewSettingsActions>(),
            planSettings = planSettings,
            planActions = noActions<PlanSettingsActions>(),
            account = account,
            accountActions = noActions<AccountActions>(),
            onClose = {},
            reminders = reminders,
            reminderActions = noActions<ReminderSettingsActions>(),
        )
    }

    @Test
    fun `AC-43 every control in view settings has a screen reader label`() =
        runComposeUiTest {
            showSettings()

            assertEveryControlIsLabelled("view settings")
        }

    @Test
    fun `AC-43 every control on each plan settings page has a screen reader label`() =
        runComposeUiTest {
            showSettings()

            listOf(SettingsPage.DAYS, SettingsPage.BUSY, SettingsPage.PLANNING).forEach { page ->
                onNodeWithTag(SettingsTags.page(page)).performScrollTo().performClick()
                assertEveryControlIsLabelled("the $page settings page")
            }
        }

    @Test
    fun `AC-23 every control on the Reminders settings page has a screen reader label`() =
        runComposeUiTest {
            showSettings(reminders = ReminderSettingsState(exactAlarms = false))
            onNodeWithTag(SettingsTags.page(SettingsPage.REMINDERS)).performScrollTo().performClick()

            assertEveryControlIsLabelled("the Reminders settings page")
        }

    @Test
    fun `AC-23 every control on the Follow-up settings page has a screen reader label`() =
        runComposeUiTest {
            showSettings()
            onNodeWithTag(SettingsTags.page(SettingsPage.FOLLOW_UP)).performScrollTo().performClick()

            assertEveryControlIsLabelled("the Follow-up settings page")
        }

    @Test
    fun `AC-43 every control on the account settings page has a screen reader label`() =
        runComposeUiTest {
            showSettings(account = AccountState(account = AccountDto(email = "kim@example.org", nickname = "Kim")))
            onNodeWithTag(SettingsTags.page(SettingsPage.ACCOUNT)).performScrollTo().performClick()

            assertEveryControlIsLabelled("the account settings page")
        }

    @Test
    fun `AC-43 every control in the busy time editor has a screen reader label`() =
        runComposeUiTest {
            showSettings(PlanSettingsState(settings = SETTINGS, busyDraft = A11yFixtures.busyDraft()))
            onNodeWithTag(SettingsTags.page(SettingsPage.BUSY)).performScrollTo().performClick()

            assertEveryControlIsLabelled("the busy time editor")
        }

    @Test
    fun `AC-43 every control in sign-in has a screen reader label`() =
        runComposeUiTest {
            var step by mutableStateOf(SignInStep.EMAIL)
            show { SignInScreen(SignInState(step = step), {}, {}, {}, {}, {}) }

            SignInStep.entries.forEach {
                step = it
                assertEveryControlIsLabelled("sign-in step $it")
            }
        }

    @Test
    fun `AC-43 every control in the first-start setup has a screen reader label`() =
        runComposeUiTest {
            var step by mutableStateOf(SetupStep.DAY_LIMITS)
            show {
                SetupScreen(
                    state = SetupState(step = step),
                    onEnergy = {},
                    onTasks = {},
                    onNext = {},
                    onToggleDay = {},
                    onHours = { _, _ -> },
                    onBusyEnergy = {},
                    onRestAfter = {},
                    onSkip = {},
                    onSave = {},
                )
            }

            listOf(SetupStep.DAY_LIMITS, SetupStep.SCHOOL_OR_WORK, SetupStep.SCHOOL_OR_WORK_ENERGY).forEach {
                step = it
                assertEveryControlIsLabelled("setup step $it")
            }
        }

    // ---- The icon-only controls and marks the spec names -------------------------

    @Test
    fun `AC-43 the plus and settings buttons have screen reader labels`() =
        runComposeUiTest {
            show {
                StowShell(
                    ShellState(ViewSettingsDto(), SyncStatus.Quiet, emptyList(), TimeZone.of("Europe/Copenhagen")),
                    {},
                    {},
                    {},
                ) { _ -> }
            }

            assertLabelled(ShellTags.ADD_BUTTON, "plus button")
            assertLabelled(ShellTags.SETTINGS_BUTTON, "settings button")
        }

    @Test
    fun `AC-43 the tick the anchor the priority mark and the moved mark on Today have screen reader labels`() =
        runComposeUiTest {
            show { TodayScreen(A11yFixtures.today(), PushScreenState(), noActions<TodayActions>()) }
            val medicine = A11yFixtures.medicine.occurrenceId

            assertLabelled(TodayTags.tick(medicine), "tick")
            assertLabelled(TodayTags.priority(medicine), "priority mark")
            assertLabelled(TodayTags.movedMark(medicine), "moved mark")
            val anchor = Res.string.next_anchored
            assertTrue(
                onAllNodes(hasContentDescription(text(anchor)), useUnmergedTree = true)
                    .fetchSemanticsNodes()
                    .isNotEmpty(),
                "the anchor icon on Today has no screen reader label",
            )
        }

    @Test
    fun `AC-43 the folded groups on Today tell a screen reader whether they are open`() =
        runComposeUiTest {
            show { TodayScreen(A11yFixtures.today(), PushScreenState(), noActions<TodayActions>()) }

            listOf(TodayTags.GROUP_EARLIER, TodayTags.GROUP_DONE).forEach { tag ->
                val node = onNodeWithTag(tag)
                runCatching { node.performScrollTo() }
                val state = node.fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription)
                assertTrue(!state.isNullOrBlank(), "the group heading $tag does not say whether it is open")
            }
        }

    @Test
    fun `AC-43 the anchor the priority mark and the moved mark on Next have screen reader labels`() =
        runComposeUiTest {
            show { NextScreen(A11yFixtures.next(), noActions()) }

            assertLabelled(NextTags.ANCHOR, "anchor icon")
            assertLabelled(NextTags.PRIORITY, "priority mark")
            assertLabelled(NextTags.MOVED_MARK, "moved mark")
        }

    @Test
    fun `AC-43 the priority mark and the moved mark on Week have screen reader labels`() =
        runComposeUiTest {
            show { WeekScreen(A11yFixtures.week(), noActions<WeekActions>()) }
            val medicine = A11yFixtures.medicine.occurrenceId

            assertLabelled(WeekTags.priority(medicine), "priority mark")
            assertLabelled(WeekTags.movedMark(medicine), "moved mark")
        }

    @Test
    fun `AC-43 the task sheet close control has a screen reader label`() =
        runComposeUiTest {
            show { TaskSheetView(A11yFixtures.taskSheet(), noActions<TaskSheetActions>()) }

            assertLabelled(TaskSheetTags.CLOSE, "close control")
        }

    @Test
    fun `AC-43 the label check finds an icon button without a label`() =
        runComposeUiTest {
            show {
                IconButton(onClick = {}) { Box(Modifier) }
            }

            val unnamed = onAllNodes(hasClickAction()).fetchSemanticsNodes().filter { it.says().isEmpty() }
            assertTrue(unnamed.size == 1, "the check should find the unlabelled icon button, found ${unnamed.size}")
        }
}
