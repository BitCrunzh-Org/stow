package app.stow.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.stow.api.AppViewDto
import app.stow.api.ViewSettingsDto
import app.stow.client.helpers.PagedListState
import app.stow.client.helpers.ProposalProblem
import app.stow.client.helpers.SeenByHelperState
import app.stow.client.sync.SyncStatus
import app.stow.client.views.FormHelper
import app.stow.client.views.TodayRow
import app.stow.domain.IfNotDone
import app.stow.domain.MissedTasks
import app.stow.domain.Now
import app.stow.ui.A11yFixtures.noActions
import app.stow.ui.helpers.ALL_PERMISSIONS
import app.stow.ui.helpers.CHOIR
import app.stow.ui.helpers.HelperActivityPage
import app.stow.ui.helpers.HelperListActions
import app.stow.ui.helpers.HelpersTags
import app.stow.ui.helpers.LONG_ACTIVITY
import app.stow.ui.helpers.LONG_ALERT
import app.stow.ui.helpers.LONG_NAME
import app.stow.ui.helpers.MONDAY
import app.stow.ui.helpers.ProposalCards
import app.stow.ui.helpers.SEEN_PLAN
import app.stow.ui.helpers.SeenByHelperActions
import app.stow.ui.helpers.SeenByHelperPage
import app.stow.ui.helpers.SentAlertsPage
import app.stow.ui.helpers.bo
import app.stow.ui.helpers.proposed
import app.stow.ui.nav.ShellState
import app.stow.ui.nav.ShellTags
import app.stow.ui.nav.StowShell
import app.stow.ui.next.NextScreen
import app.stow.ui.next.NextTags
import app.stow.ui.settings.PlanSettingsActions
import app.stow.ui.settings.PlanSettingsFixtures.SETTINGS
import app.stow.ui.settings.PlanningPage
import app.stow.ui.settings.SettingsTags
import app.stow.ui.settings.less
import app.stow.ui.settings.missedTasks
import app.stow.ui.settings.more
import app.stow.ui.task.SheetQuestion
import app.stow.ui.task.TaskFormActions
import app.stow.ui.task.TaskFormLook
import app.stow.ui.task.TaskFormScreen
import app.stow.ui.task.TaskFormState
import app.stow.ui.task.TaskFormTags
import app.stow.ui.task.TaskSheetActions
import app.stow.ui.task.TaskSheetTags
import app.stow.ui.task.TaskSheetView
import app.stow.ui.task.alertAfter
import app.stow.ui.task.ifNotDone
import app.stow.ui.theme.StowTheme
import app.stow.ui.today.PushScreenState
import app.stow.ui.today.TodayActions
import app.stow.ui.today.TodayScreen
import app.stow.ui.today.TodayState
import app.stow.ui.today.TodayTags
import app.stow.ui.week.WeekActions
import app.stow.ui.week.WeekScreen
import app.stow.ui.week.WeekTags
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * T-29 font scaling (spec 003 AC-43; ADR-0003 "Consequences"): text follows the phone's font size setting.
 * [app.stow.ui.theme.StowThemeTest] pins the type scale in `sp`; this test shows the key screens on a
 * phone-sized area (360 by 720 dp, a small common Android phone) with the font size at 200 percent, the
 * largest Android offers, and checks that
 * - the screens' text really grows (no size fixed in `dp` or converted away from the font scale),
 * - no text is cut off: a text that does not fit must wrap or end in an ellipsis, never be clipped by a
 *   too-small box (taller than its box, or a line wider than it, without an ellipsis on its last line),
 * - the main controls can still be reached (scrolled to and shown).
 *
 * Readings chosen: an ellipsis is allowed (a long title may end in "…" at 200 percent), clipping is not;
 * how the screens look at that size is checked by eye on real phones (AC-46), not here.
 */
@OptIn(ExperimentalTestApi::class)
class FontScaleTest {
    private fun ComposeUiTest.showOnPhone(
        fontScale: Float = LARGEST_FONT_SCALE,
        width: Int = PHONE_WIDTH,
        content: @Composable () -> Unit,
    ) = setContent {
        val density = LocalDensity.current.density
        CompositionLocalProvider(LocalDensity provides Density(density, fontScale)) {
            StowTheme {
                Box(Modifier.requiredSize(width.dp, PHONE_HEIGHT.dp)) { content() }
            }
        }
    }

    private fun SemanticsNode.layout(): TextLayoutResult? {
        val results = mutableListOf<TextLayoutResult>()
        config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(results)
        return results.firstOrNull()
    }

    /**
     * Clipped: a quarter of a line or more taller than its box, or a line wider than its box, and not because
     * it ends in an ellipsis. (`hasVisualOverflow` and `didOverflowHeight` are not used as they are: on the JVM
     * they report an overflow for every text narrower than the space it was offered, and for the pixel or two
     * line height trimming takes off; the line top and bottom are not reliable there either.)
     */
    private fun TextLayoutResult.isClipped(): Boolean {
        val last = lineCount - 1
        if (last < 0 || isLineEllipsized(last)) return false
        val lineHeight = multiParagraph.height / lineCount
        val tooTall = multiParagraph.height - size.height > lineHeight * PART_OF_A_LINE
        val tooWide = (0..last).any { getLineRight(it) - getLineLeft(it) > size.width + ROUNDING_PX }
        return tooTall || tooWide
    }

    private fun SemanticsNode.shown(): String {
        val texts = config.getOrNull(SemanticsProperties.Text).orEmpty()
        return texts.joinToString(" ") { it.text }
    }

    private fun ComposeUiTest.assertNoTextIsCutOff(screen: String) {
        waitForIdle()
        val texts =
            onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult), useUnmergedTree = true)
                .fetchSemanticsNodes()
        assertTrue(texts.isNotEmpty(), "$screen shows no text, so the check proves nothing")

        val clipped =
            texts.mapNotNull { node ->
                val layout = node.layout()?.takeIf { it.isClipped() } ?: return@mapNotNull null
                val needs = (0 until layout.lineCount).maxOf { layout.getLineRight(it) - layout.getLineLeft(it) }
                val height = layout.multiParagraph.height.toInt()
                "\"${node.shown()}\" (box ${layout.size}, text ${needs.toInt()} x $height)"
            }

        assertTrue(clipped.isEmpty(), "$screen at 200 percent font size cuts off text: $clipped")
    }

    private fun ComposeUiTest.assertReachable(vararg tags: String) {
        tags.forEach { tag ->
            val node = onNodeWithTag(tag)
            runCatching { node.performScrollTo() }
            node.assertIsDisplayed()
        }
    }

    private fun ComposeUiTest.heightOf(tag: String): Int =
        onNodeWithTag(tag, useUnmergedTree = true)
            .fetchSemanticsNode()
            .size.height

    @Test
    fun `AC-43 the Next title grows with the phone font size setting`() {
        var normal = 0
        var large = 0
        runComposeUiTest {
            showOnPhone(fontScale = 1f) { NextScreen(A11yFixtures.next(), noActions()) }
            normal = heightOf(NextTags.TITLE)
        }
        runComposeUiTest {
            showOnPhone { NextScreen(A11yFixtures.next(), noActions()) }
            large = heightOf(NextTags.TITLE)
        }

        assertTrue(large > normal, "the Next title at 200 percent ($large px) is not taller than at 100 ($normal px)")
    }

    @Test
    fun `AC-43 Next at the largest font size cuts off no text and keeps Done and Postpone in reach`() =
        runComposeUiTest {
            showOnPhone { NextScreen(A11yFixtures.next(), noActions()) }

            assertNoTextIsCutOff("Next")
            assertReachable(NextTags.TITLE, NextTags.DONE, NextTags.POSTPONE)
        }

    @Test
    fun `AC-43 the Postpone sheet at the largest font size cuts off no text and keeps its choices in reach`() =
        runComposeUiTest {
            showOnPhone { NextScreen(A11yFixtures.nextWithPostpone(), noActions()) }

            assertNoTextIsCutOff("the Postpone sheet")
            assertReachable(NextTags.later(15), NextTags.PICK_TIME, NextTags.ANOTHER_DAY, NextTags.SKIP)
        }

    @Test
    fun `AC-43 Today at the largest font size cuts off no text and keeps the ticks in reach`() =
        runComposeUiTest {
            showOnPhone { TodayScreen(A11yFixtures.today(), PushScreenState(), noActions<TodayActions>()) }

            assertNoTextIsCutOff("Today")
            assertReachable(
                TodayTags.tick(A11yFixtures.dentist.occurrenceId),
                TodayTags.tick(A11yFixtures.medicine.occurrenceId),
                TodayTags.tick(A11yFixtures.laundry.occurrenceId),
            )
        }

    @Test
    fun `AC-43 AC-40 the arrows and the way back to today work on a narrow phone at the largest font size`() {
        val arrows = arrayOf(TodayTags.DAY_BEFORE, TodayTags.DAY_AFTER)
        // Without the tasks: how their cards look on so narrow a phone is not looked at here.
        val today = checkNotNull(A11yFixtures.today().today)
        val none = emptyList<TodayRow>()
        val noTasks = today.copy(withTime = none, anyTime = none, done = none, earlierNotMarked = none, load = null)
        val screens =
            mapOf(
                TodayState(noTasks) to arrows,
                A11yFixtures.yesterday(tasks = false) to arrows + TodayTags.BACK_TO_TODAY + TodayTags.NOTHING,
            )
        screens.forEach { (state, controls) ->
            runComposeUiTest {
                showOnPhone(width = NARROW_PHONE) {
                    TodayScreen(state, PushScreenState(), noActions<TodayActions>())
                }

                assertNoTextIsCutOff("${state.today?.day}")
                assertReachable(TodayTags.DAY_TITLE, *controls)
                val screen = onRoot().fetchSemanticsNode().boundsInRoot
                val places = controls.map { onNodeWithTag(it).fetchSemanticsNode().boundsInRoot }
                places.forEach { assertTrue(it.left >= screen.left && it.right <= screen.right, "$it in $screen") }
                val overlaps = places.indices.any { i -> places.drop(i + 1).any { it.overlaps(places[i]) } }
                assertTrue(!overlaps, "the controls ${controls.toList()} at $places are apart")
            }
        }
    }

    @Test
    fun `AC-43 slice 005 AC-13 a helper's proposal at the largest font size cuts off no text and keeps its buttons`() =
        runComposeUiTest {
            val title = "Hente medicin på apoteket ved siden af genbrugsstationen"
            val proposal = CHOIR.copy(title = title).proposed(1)
            val problem = ProposalProblem(1, ProposalProblem.Reason.NOT_ADDED)
            showOnPhone {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    ProposalCards(listOf(proposal), problem) { _, _ -> false }
                }
            }

            assertNoTextIsCutOff("a helper's proposal")
            assertReachable(HelpersTags.proposalApprove(1), HelpersTags.proposalDecline(1))
        }

    @Test
    fun `AC-43 slice 005 AC-40 the helper's activity and alerts at the largest font size cut off no text`() {
        val pages =
            mapOf<String, @Composable () -> Unit>(
                "Activity" to {
                    val state = PagedListState(listOf(LONG_ACTIVITY), hasMore = true, noContact = true)
                    HelperActivityPage(state, TimeZone.UTC, { MONDAY }, noActions<HelperListActions>())
                },
                "Alerts sent" to {
                    val state = PagedListState(listOf(LONG_ALERT), hasMore = true, noContact = true)
                    SentAlertsPage(state, TimeZone.UTC, { MONDAY }, noActions<HelperListActions>())
                },
            )
        pages.forEach { (name, page) ->
            runComposeUiTest {
                showOnPhone { page() }

                assertNoTextIsCutOff(name)
                assertReachable(HelpersTags.LIST_PROBLEM, HelpersTags.LIST_MORE, HelpersTags.BACK)
            }
        }
    }

    @Test
    fun `AC-43 slice 005 AC-12 the page around what the helper sees cuts off no text at the largest font size`() {
        val pages =
            mapOf(
                SeenByHelperState.Shown(SEEN_PLAN) to HelpersTags.SEEN_ABOUT,
                SeenByHelperState.Paused(LocalDate(2026, 12, 21)) to HelpersTags.SEEN_PAUSED,
                SeenByHelperState.NoContact to HelpersTags.LIST_RETRY,
            )
        val helper = checkNotNull(bo(ALL_PERMISSIONS).helper).copy(nickname = LONG_NAME)
        pages.forEach { (state, tag) ->
            runComposeUiTest {
                showOnPhone {
                    val now = Now(MONDAY, LocalTime(0, 30))
                    SeenByHelperPage(state, helper, "Kim", now, TimeZone.UTC, noActions<SeenByHelperActions>())
                }

                assertNoTextIsCutOff(tag)
                assertReachable(tag, HelpersTags.BACK)
            }
        }
    }

    @Test
    fun `AC-43 Week at the largest font size cuts off no text and keeps every day in reach`() =
        runComposeUiTest {
            val state = A11yFixtures.week()
            showOnPhone { WeekScreen(state, noActions<WeekActions>()) }

            assertNoTextIsCutOff("Week")
            val days = checkNotNull(state.week).days.map { WeekTags.dayHeading(it.date) }
            assertReachable(*days.toTypedArray(), WeekTags.WAITING_LINE)
        }

    @Test
    fun `AC-43 the task sheet at the largest font size cuts off no text and keeps every action in reach`() =
        runComposeUiTest {
            showOnPhone { TaskSheetView(A11yFixtures.taskSheet(), noActions<TaskSheetActions>()) }

            assertNoTextIsCutOff("the task sheet")
            assertReachable(
                TaskSheetTags.ADDED_BY,
                TaskSheetTags.DONE,
                TaskSheetTags.POSTPONE,
                TaskSheetTags.EDIT,
                TaskSheetTags.UNANCHOR,
                TaskSheetTags.MAKE_SHARED,
                TaskSheetTags.HISTORY,
                TaskSheetTags.DELETE,
                TaskSheetTags.CLOSE,
            )
        }

    @Test
    fun `AC-37a AC-43 a question in the task sheet at the largest font size can be read and answered`() =
        SheetQuestion.entries.forEach { question ->
            runComposeUiTest {
                showOnPhone { TaskSheetView(A11yFixtures.taskSheetAsking(question), noActions<TaskSheetActions>()) }

                assertNoTextIsCutOff("the question $question")
                assertReachable(TaskSheetTags.QUESTION_CONFIRM, TaskSheetTags.QUESTION_CANCEL)
            }
        }

    @Test
    fun `AC-43 slice 005 AC-42 the helper fields at the largest font size cut off no text and stay in reach`() =
        runComposeUiTest {
            val form = A11yFixtures.formForHelper()
            val state = TaskFormState(form = form, timeShown = true, moreShown = true)
            val look = TaskFormLook(helper = FormHelper.NO_ALERTS)
            showOnPhone { TaskFormScreen(state, noActions<TaskFormActions>(), look) }

            assertNoTextIsCutOff("the task form with the helper fields")
            val waits = listOf(null, 15, 30, 60, 120).map { TaskFormTags.alertAfter(it) }
            val choices = IfNotDone.entries.map { TaskFormTags.ifNotDone(it) }
            val lines = listOf(TaskFormTags.ALERT_SUGGESTED, TaskFormTags.HELPER_NO_ALERTS, TaskFormTags.SAVE)
            assertReachable(*(waits + choices + lines).toTypedArray())
        }

    @Test
    fun `AC-43 the app frame at the largest font size cuts off no text and keeps plus settings and the views`() =
        runComposeUiTest {
            val state = ShellState(ViewSettingsDto(), SyncStatus.Quiet, emptyList(), TimeZone.of("Europe/Copenhagen"))
            showOnPhone { StowShell(state, {}, {}, {}) { _ -> } }

            assertNoTextIsCutOff("the app frame")
            val tabs = AppViewDto.entries.map { ShellTags.tab(it) }
            assertReachable(ShellTags.ADD_BUTTON, ShellTags.SETTINGS_BUTTON, *tabs.toTypedArray())
        }

    @Test
    fun `AC-41a AC-43 the planning settings at the largest font size cut off no text and keep the choices in reach`() =
        runComposeUiTest {
            showOnPhone {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    PlanningPage(SETTINGS, problem = null, noActions<PlanSettingsActions>())
                }
            }

            assertNoTextIsCutOff("the planning settings")
            val choices = MissedTasks.entries.map { SettingsTags.missedTasks(it) }
            val wait = listOf(SettingsTags.less(SettingsTags.GRACE), SettingsTags.more(SettingsTags.GRACE))
            assertReachable(*(choices + SettingsTags.MISSED_RULE + SettingsTags.GRACE + wait).toTypedArray())
        }

    @Test
    fun `AC-43 the cut-off check finds clipped text`() =
        runComposeUiTest {
            setContent {
                CompositionLocalProvider(LocalDensity provides Density(1f, LARGEST_FONT_SCALE)) {
                    Box(Modifier.requiredSize(PHONE_WIDTH.dp, CLIPPING_HEIGHT.dp)) {
                        Text(
                            "Vaske op efter aftensmaden og tørre af bagefter",
                            Modifier.requiredSize(PHONE_WIDTH.dp, CLIPPING_HEIGHT.dp),
                        )
                    }
                }
            }
            waitForIdle()

            val texts =
                onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult), useUnmergedTree = true)
                    .fetchSemanticsNodes()
            assertTrue(texts.single().layout()?.isClipped() == true, "text in a too-small box should count as cut off")
        }

    private companion object {
        const val LARGEST_FONT_SCALE = 2f
        const val PHONE_WIDTH = 360
        const val NARROW_PHONE = 320
        const val PHONE_HEIGHT = 720
        const val CLIPPING_HEIGHT = 12

        /** "Afvis" alone in a wide row gets a box 1.4 px narrower than its line on the JVM. */
        const val ROUNDING_PX = 2f
        const val PART_OF_A_LINE = 0.25f
    }
}
