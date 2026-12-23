package app.stow.ui.settings

import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.runComposeUiTest
import app.stow.api.Action
import app.stow.api.AppViewDto
import app.stow.api.NextDetailsDto
import app.stow.api.TodayDetailsDto
import app.stow.api.ViewSettingsDto
import app.stow.api.WeekDetailsDto
import app.stow.ui.next.FakeQueue
import app.stow.ui.next.NextFixtures
import app.stow.ui.next.NextFixtures.at
import app.stow.ui.next.NextTags
import app.stow.ui.shownText
import app.stow.ui.text.label
import app.stow.ui.today.TodayTags
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * T-27 view settings section (spec 003 AC-21, AC-35, AC-49 UI; Views "Navigation", "Detail settings") as
 * Compose UI tests on the JVM target (CI only). The section is stateless: it shows a `ViewSettingsState` (see
 * [ViewSettingsFlowTest]) and reports taps.
 *
 * API (plan 003 `shared/ui` `settings`; names chosen by these tests), package `app.stow.ui.settings`:
 * - `interface ViewSettingsActions { fun startView(view: AppViewDto); fun shown(view: AppViewDto, shown: Boolean);
 *    fun calendar(on: Boolean); fun detailsOf(view: AppViewDto);
 *    fun detail(view: AppViewDto, detail: ViewDetail, on: Boolean) }`
 * - `@Composable fun ViewSettingsSection(state: ViewSettingsState, actions: ViewSettingsActions)`: the start view
 *   choice (only views that are shown can be picked), a Show switch for Today and for Week (none for Next), the
 *   calendar switch, a choice of the view whose detail switches are listed (`detailsOf(view)` in table order),
 *   and a live preview of that view drawn with the shown settings. The preview uses the views' own
 *   composables (`NextScreen`, `TodayScreen`, `WeekScreen`) with sample tasks, keeps their semantics (so their
 *   test tags can be found under the preview), and taps in it do nothing.
 * - `object SettingsTags` with `PREVIEW`, `CALENDAR` and `fun startView(view: AppViewDto): String`,
 *   `fun shown(view: AppViewDto): String`, `fun detailsOf(view: AppViewDto): String`,
 *   `fun detail(view: AppViewDto, detail: ViewDetail): String`. The tags sit on the whole selectable or
 *   toggleable row, so its text and its selected or on state are on one node. The section scrolls as a plain
 *   scrollable column (not a lazy list), so every row exists and can be scrolled to.
 * - in `app.stow.ui.text`: `fun ViewDetail.label(): StringResource`, Danish words per detail.
 *
 * T-27c (AC-35 "Icons"): `ViewDetail.ICONS` is listed last for Next, Today and Week, off by default, with the
 * Danish words "Vis ikoner" from resources.
 */
@OptIn(ExperimentalTestApi::class)
class ViewSettingsSectionTest {
    private val taps = mutableListOf<String>()

    /** The details the Views table uses per view, in table order. */
    private val nextDetails =
        listOf(
            ViewDetail.TIME,
            ViewDetail.ANCHOR_ICON,
            ViewDetail.ENERGY,
            ViewDetail.PRIORITY_MARK,
            ViewDetail.THEN_LINE,
            ViewDetail.DONE_COUNT,
            ViewDetail.MOVED_MARK,
            ViewDetail.TASK_NOTE,
            ViewDetail.ICONS,
        )
    private val todayDetails =
        listOf(
            ViewDetail.TIME,
            ViewDetail.ANCHOR_ICON,
            ViewDetail.ENERGY,
            ViewDetail.PRIORITY_MARK,
            ViewDetail.DONE_COUNT,
            ViewDetail.DAY_LOAD,
            ViewDetail.BUSY_TIME,
            ViewDetail.MOVED_MARK,
            ViewDetail.TASK_NOTE,
            ViewDetail.ICONS,
        )

    // Week has no Done count switch (AC-35 as updated, OQ-18: the owner left it out on 2026-12-22).
    private val weekDetails =
        listOf(
            ViewDetail.TIME,
            ViewDetail.ANCHOR_ICON,
            ViewDetail.ENERGY,
            ViewDetail.PRIORITY_MARK,
            ViewDetail.DAY_LOAD,
            ViewDetail.TASKS_PER_DAY,
            ViewDetail.BUSY_TIME,
            ViewDetail.MOVED_MARK,
            ViewDetail.ICONS,
        )

    private val actions =
        object : ViewSettingsActions {
            override fun startView(view: AppViewDto) {
                taps += "start $view"
            }

            override fun shown(
                view: AppViewDto,
                shown: Boolean,
            ) {
                taps += "shown $view $shown"
            }

            override fun calendar(on: Boolean) {
                taps += "calendar $on"
            }

            override fun detailsOf(view: AppViewDto) {
                taps += "details of $view"
            }

            override fun subtaskProgress(on: Boolean) = Unit

            override fun detail(
                view: AppViewDto,
                detail: ViewDetail,
                on: Boolean,
            ) {
                taps += "detail $view $detail $on"
            }
        }

    private fun text(resource: StringResource): String = runBlocking { getString(resource) }

    private fun ComposeUiTest.show(
        settings: ViewSettingsDto = ViewSettingsDto(),
        detailsView: AppViewDto = AppViewDto.NEXT,
    ) = setContent { ViewSettingsSection(ViewSettingsState(settings, detailsView), actions) }

    private fun tagStartsWith(prefix: String): SemanticsMatcher =
        SemanticsMatcher("test tag starts with $prefix") { node ->
            node.config.getOrNull(SemanticsProperties.TestTag)?.startsWith(prefix) == true
        }

    private val inPreview = hasAnyAncestor(hasTestTag(SettingsTags.PREVIEW))

    private fun ComposeUiTest.previewCount(matcher: SemanticsMatcher): Int =
        onAllNodes(matcher and inPreview, useUnmergedTree = true).fetchSemanticsNodes().size

    private fun ComposeUiTest.assertSwitch(
        view: AppViewDto,
        detail: ViewDetail,
        on: Boolean,
    ) {
        val node = onNodeWithTag(SettingsTags.detail(view, detail)).performScrollTo()
        if (on) node.assertIsOn() else node.assertIsOff()
    }

    private fun ComposeUiTest.assertNoSwitch(
        view: AppViewDto,
        detail: ViewDetail,
    ) {
        onNodeWithTag(SettingsTags.detail(view, detail)).assertDoesNotExist()
    }

    // AC-21 start view

    @Test
    fun `AC-21 the start view choice offers Next Today and Week with Next picked by default`() =
        runComposeUiTest {
            show()

            onNodeWithTag(SettingsTags.startView(AppViewDto.NEXT)).performScrollTo().assertIsSelected()
            onNodeWithTag(SettingsTags.startView(AppViewDto.TODAY)).performScrollTo().assertIsNotSelected()
            onNodeWithTag(SettingsTags.startView(AppViewDto.WEEK)).performScrollTo().assertIsNotSelected()
        }

    @Test
    fun `AC-21 each start view choice is named after its view`() =
        runComposeUiTest {
            show()

            AppViewDto.entries.forEach { view ->
                val shown = onNodeWithTag(SettingsTags.startView(view)).performScrollTo().shownText()
                assertTrue(text(view.label()) in shown, "start view choice $view shows: $shown")
            }
        }

    @Test
    fun `AC-21 tapping Week as start view reports it`() =
        runComposeUiTest {
            show()

            onNodeWithTag(SettingsTags.startView(AppViewDto.WEEK)).performScrollTo().performClick()

            assertEquals(listOf("start WEEK"), taps)
        }

    @Test
    fun `AC-21 a hidden view cannot be picked as start view`() =
        runComposeUiTest {
            show(ViewSettingsDto(todayHidden = true))

            onNodeWithTag(SettingsTags.startView(AppViewDto.WEEK)).performScrollTo().assertIsEnabled()

            onAllNodes(hasTestTag(SettingsTags.startView(AppViewDto.TODAY)) and isEnabled()).assertCountEquals(0)
        }

    // AC-21 hidden views

    @Test
    fun `AC-21 Today and Week each have a Show switch that is on by default and Next has none`() =
        runComposeUiTest {
            show()

            onNodeWithTag(SettingsTags.shown(AppViewDto.TODAY)).performScrollTo().assertIsOn()
            onNodeWithTag(SettingsTags.shown(AppViewDto.WEEK)).performScrollTo().assertIsOn()
            onNodeWithTag(SettingsTags.shown(AppViewDto.NEXT)).assertDoesNotExist()
        }

    @Test
    fun `AC-21 each Show switch is named after its view`() =
        runComposeUiTest {
            show()

            listOf(AppViewDto.TODAY, AppViewDto.WEEK).forEach { view ->
                val shown = onNodeWithTag(SettingsTags.shown(view)).performScrollTo().shownText()
                assertTrue(text(view.label()) in shown, "show switch of $view shows: $shown")
            }
        }

    @Test
    fun `AC-21 turning off the Today switch reports Today hidden`() =
        runComposeUiTest {
            show()

            onNodeWithTag(SettingsTags.shown(AppViewDto.TODAY)).performScrollTo().performClick()

            assertEquals(listOf("shown TODAY false"), taps)
        }

    @Test
    fun `AC-21 a hidden Week shows its switch off and turning it on reports Week shown`() =
        runComposeUiTest {
            show(ViewSettingsDto(weekHidden = true))

            onNodeWithTag(SettingsTags.shown(AppViewDto.WEEK)).performScrollTo().assertIsOff().performClick()

            assertEquals(listOf("shown WEEK true"), taps)
        }

    // AC-35 calendar switch

    @Test
    fun `AC-35 the calendar switch is on by default and has a label`() =
        runComposeUiTest {
            show()

            val calendar = onNodeWithTag(SettingsTags.CALENDAR).performScrollTo()
            calendar.assertIsOn()
            assertTrue(calendar.shownText().isNotBlank())
        }

    @Test
    fun `AC-35 turning the calendar off reports it`() =
        runComposeUiTest {
            show()

            onNodeWithTag(SettingsTags.CALENDAR).performScrollTo().performClick()

            assertEquals(listOf("calendar false"), taps)
        }

    // AC-35 detail switches per view

    @Test
    fun `AC-35 every detail has its own words`() {
        val words = ViewDetail.entries.associateWith { text(it.label()) }

        words.forEach { (detail, shown) -> assertTrue(shown.isNotBlank(), "$detail has no words") }
        assertEquals(words.size, words.values.toSet().size, "two details share the same words: $words")
    }

    @Test
    fun `AC-35 the icons switch is called Vis ikoner`() {
        assertEquals("Vis ikoner", text(ViewDetail.ICONS.label()))
    }

    @Test
    fun `AC-35 tapping Vis ikoner in Today reports it turned on`() =
        runComposeUiTest {
            show(detailsView = AppViewDto.TODAY)

            onNodeWithTag(SettingsTags.detail(AppViewDto.TODAY, ViewDetail.ICONS)).performScrollTo().performClick()

            assertEquals(listOf("detail TODAY ICONS true"), taps)
        }

    @Test
    fun `AC-35 the Vis ikoner switch shows the synced value`() =
        runComposeUiTest {
            show(ViewSettingsDto(next = NextDetailsDto(icons = true)), AppViewDto.NEXT)

            assertSwitch(AppViewDto.NEXT, ViewDetail.ICONS, on = true)
        }

    @Test
    fun `AC-35 the details choice offers each view with the chosen one selected`() =
        runComposeUiTest {
            show(detailsView = AppViewDto.TODAY)

            onNodeWithTag(SettingsTags.detailsOf(AppViewDto.NEXT)).performScrollTo().assertIsNotSelected()
            onNodeWithTag(SettingsTags.detailsOf(AppViewDto.TODAY)).performScrollTo().assertIsSelected()
            onNodeWithTag(SettingsTags.detailsOf(AppViewDto.WEEK)).performScrollTo().assertIsNotSelected()
        }

    @Test
    fun `AC-35 tapping Week in the details choice reports it`() =
        runComposeUiTest {
            show()

            onNodeWithTag(SettingsTags.detailsOf(AppViewDto.WEEK)).performScrollTo().performClick()

            assertEquals(listOf("details of WEEK"), taps)
        }

    @Test
    fun `AC-35 Next lists its switches with the Views defaults and no switch it does not use`() =
        runComposeUiTest {
            show(detailsView = AppViewDto.NEXT)

            val on = setOf(ViewDetail.TIME, ViewDetail.ANCHOR_ICON)
            nextDetails.forEach { assertSwitch(AppViewDto.NEXT, it, it in on) }
            assertNoSwitch(AppViewDto.NEXT, ViewDetail.DAY_LOAD)
            assertNoSwitch(AppViewDto.NEXT, ViewDetail.TASKS_PER_DAY)
            assertNoSwitch(AppViewDto.NEXT, ViewDetail.BUSY_TIME)
        }

    @Test
    fun `AC-35 Today lists its switches with the Views defaults and no switch it does not use`() =
        runComposeUiTest {
            show(detailsView = AppViewDto.TODAY)

            val on = setOf(ViewDetail.TIME, ViewDetail.ANCHOR_ICON, ViewDetail.DONE_COUNT, ViewDetail.BUSY_TIME)
            todayDetails.forEach { assertSwitch(AppViewDto.TODAY, it, it in on) }
            assertNoSwitch(AppViewDto.TODAY, ViewDetail.THEN_LINE)
            assertNoSwitch(AppViewDto.TODAY, ViewDetail.TASKS_PER_DAY)
        }

    @Test
    fun `AC-35 Week lists its switches with the Views defaults and no switch it does not use`() =
        runComposeUiTest {
            show(detailsView = AppViewDto.WEEK)

            val on = setOf(ViewDetail.ANCHOR_ICON, ViewDetail.DAY_LOAD, ViewDetail.TASKS_PER_DAY)
            weekDetails.forEach { assertSwitch(AppViewDto.WEEK, it, it in on) }
            assertNoSwitch(AppViewDto.WEEK, ViewDetail.THEN_LINE)
            assertNoSwitch(AppViewDto.WEEK, ViewDetail.TASK_NOTE)
            assertNoSwitch(AppViewDto.WEEK, ViewDetail.DONE_COUNT)
        }

    @Test
    fun `AC-35 Week has no Done count switch also when the synced settings have it on`() =
        runComposeUiTest {
            show(ViewSettingsDto(week = WeekDetailsDto(doneCount = true)), AppViewDto.WEEK)

            onNodeWithTag(SettingsTags.detail(AppViewDto.WEEK, ViewDetail.BUSY_TIME)).performScrollTo().assertExists()
            assertNoSwitch(AppViewDto.WEEK, ViewDetail.DONE_COUNT)
        }

    @Test
    fun `AC-35 Today keeps its Done count switch on as by default`() =
        runComposeUiTest {
            show(detailsView = AppViewDto.TODAY)

            assertSwitch(AppViewDto.TODAY, ViewDetail.DONE_COUNT, on = true)
        }

    @Test
    fun `AC-35 the details of Week leave Done count out and Next and Today keep it`() {
        assertTrue(ViewDetail.DONE_COUNT !in detailsOf(AppViewDto.WEEK))
        assertTrue(ViewDetail.BUSY_TIME in detailsOf(AppViewDto.WEEK))
        assertTrue(ViewDetail.DONE_COUNT in detailsOf(AppViewDto.NEXT))
        assertTrue(ViewDetail.DONE_COUNT in detailsOf(AppViewDto.TODAY))
    }

    @Test
    fun `AC-35 only the switches of the chosen view are listed`() =
        runComposeUiTest {
            show(detailsView = AppViewDto.WEEK)

            onNodeWithTag(SettingsTags.detail(AppViewDto.WEEK, ViewDetail.ENERGY)).performScrollTo().assertExists()
            assertNoSwitch(AppViewDto.NEXT, ViewDetail.ENERGY)
            assertNoSwitch(AppViewDto.TODAY, ViewDetail.ENERGY)
        }

    @Test
    fun `AC-35 each detail switch shows its own words`() =
        runComposeUiTest {
            show(detailsView = AppViewDto.TODAY)

            todayDetails.forEach { detail ->
                val shown = onNodeWithTag(SettingsTags.detail(AppViewDto.TODAY, detail)).performScrollTo().shownText()
                assertTrue(text(detail.label()) in shown, "switch $detail shows: $shown")
            }
        }

    @Test
    fun `AC-35 the switches show the synced values not the defaults`() =
        runComposeUiTest {
            val synced = ViewSettingsDto(week = WeekDetailsDto(time = true, dayLoad = false))
            show(synced, detailsView = AppViewDto.WEEK)

            assertSwitch(AppViewDto.WEEK, ViewDetail.TIME, on = true)
            assertSwitch(AppViewDto.WEEK, ViewDetail.DAY_LOAD, on = false)
        }

    @Test
    fun `AC-35 tapping a switch that is off reports it turned on`() =
        runComposeUiTest {
            show(detailsView = AppViewDto.NEXT)

            onNodeWithTag(SettingsTags.detail(AppViewDto.NEXT, ViewDetail.ENERGY)).performScrollTo().performClick()

            assertEquals(listOf("detail NEXT ENERGY true"), taps)
        }

    @Test
    fun `AC-35 tapping a switch that is on reports it turned off`() =
        runComposeUiTest {
            show(detailsView = AppViewDto.WEEK)

            val tasksPerDay = SettingsTags.detail(AppViewDto.WEEK, ViewDetail.TASKS_PER_DAY)
            onNodeWithTag(tasksPerDay).performScrollTo().performClick()

            assertEquals(listOf("detail WEEK TASKS_PER_DAY false"), taps)
        }

    // AC-35 live preview

    @Test
    fun `AC-35 the preview shows the Next view while Next is chosen`() =
        runComposeUiTest {
            show(detailsView = AppViewDto.NEXT)

            assertEquals(1, previewCount(hasTestTag(NextTags.TITLE)))
            assertEquals(0, previewCount(tagStartsWith("today-row-")))
        }

    @Test
    fun `AC-35 the preview shows the Today view while Today is chosen`() =
        runComposeUiTest {
            show(detailsView = AppViewDto.TODAY)

            assertTrue(previewCount(tagStartsWith("today-row-")) > 0)
            assertEquals(0, previewCount(hasTestTag(NextTags.TITLE)))
        }

    @Test
    fun `AC-35 the preview shows the Week view while Week is chosen`() =
        runComposeUiTest {
            show(detailsView = AppViewDto.WEEK)

            assertTrue(previewCount(tagStartsWith("week-day-heading-")) > 0)
            assertEquals(0, previewCount(tagStartsWith("today-row-")))
        }

    @Test
    fun `AC-35 the Next preview shows energy while its switch is on`() =
        runComposeUiTest {
            show(ViewSettingsDto(next = NextDetailsDto(energy = true)), AppViewDto.NEXT)

            assertEquals(1, previewCount(hasTestTag(NextTags.ENERGY)))
        }

    @Test
    fun `AC-35 the Next preview leaves energy out while its switch is off`() =
        runComposeUiTest {
            show(detailsView = AppViewDto.NEXT)

            assertEquals(1, previewCount(hasTestTag(NextTags.TITLE)))
            assertEquals(0, previewCount(hasTestTag(NextTags.ENERGY)))
        }

    @Test
    fun `AC-35 the Today preview shows the day load while its switch is on`() =
        runComposeUiTest {
            show(ViewSettingsDto(today = TodayDetailsDto(dayLoad = true)), AppViewDto.TODAY)

            assertEquals(1, previewCount(hasTestTag(TodayTags.LOAD)))
        }

    @Test
    fun `AC-35 the Today preview leaves the day load out while its switch is off`() =
        runComposeUiTest {
            show(detailsView = AppViewDto.TODAY)

            assertTrue(previewCount(tagStartsWith("today-row-")) > 0)
            assertEquals(0, previewCount(hasTestTag(TodayTags.LOAD)))
        }

    @Test
    fun `AC-35 the Week preview shows tasks per day while its switch is on`() =
        runComposeUiTest {
            show(detailsView = AppViewDto.WEEK)

            assertTrue(previewCount(tagStartsWith("week-count-")) > 0)
        }

    @Test
    fun `AC-35 the Week preview leaves tasks per day out while its switch is off`() =
        runComposeUiTest {
            show(ViewSettingsDto(week = WeekDetailsDto(tasksPerDay = false)), AppViewDto.WEEK)

            assertTrue(previewCount(tagStartsWith("week-day-heading-")) > 0)
            assertEquals(0, previewCount(tagStartsWith("week-count-")))
        }

    // AC-35 and AC-49 live: the section over the real state holder and the fake queue

    private lateinit var queue: FakeQueue

    private fun ComposeUiTest.showLive(): ViewSettingsFlow {
        queue = FakeQueue(NextFixtures.copyOf()) { at(12) }
        val flow = ViewSettingsFlow(queue.plan, queue::enqueue)
        val live =
            object : ViewSettingsActions {
                override fun startView(view: AppViewDto) = runBlocking<Unit> { flow.setStartView(view) }

                override fun shown(
                    view: AppViewDto,
                    shown: Boolean,
                ) = runBlocking<Unit> { flow.setShown(view, shown) }

                override fun calendar(on: Boolean) = runBlocking<Unit> { flow.setCalendarOn(on) }

                override fun detailsOf(view: AppViewDto) = flow.showDetailsOf(view)

                override fun subtaskProgress(on: Boolean) = Unit

                override fun detail(
                    view: AppViewDto,
                    detail: ViewDetail,
                    on: Boolean,
                ) = runBlocking<Unit> { flow.setDetail(view, detail, on) }
            }
        setContent {
            val state by flow.state.collectAsState()
            ViewSettingsSection(state, live)
        }
        return flow
    }

    @Test
    fun `AC-35 flipping the energy switch shows energy in the preview at once`() =
        runComposeUiTest {
            showLive()
            assertEquals(0, previewCount(hasTestTag(NextTags.ENERGY)))

            onNodeWithTag(SettingsTags.detail(AppViewDto.NEXT, ViewDetail.ENERGY)).performScrollTo().performClick()
            waitForIdle()

            assertEquals(1, previewCount(hasTestTag(NextTags.ENERGY)))
            assertSwitch(AppViewDto.NEXT, ViewDetail.ENERGY, on = true)
        }

    @Test
    fun `AC-35 choosing Today then flipping Day load shows the load bar in the preview at once`() =
        runComposeUiTest {
            showLive()

            onNodeWithTag(SettingsTags.detailsOf(AppViewDto.TODAY)).performScrollTo().performClick()
            onNodeWithTag(SettingsTags.detail(AppViewDto.TODAY, ViewDetail.DAY_LOAD)).performScrollTo().performClick()
            waitForIdle()

            assertEquals(1, previewCount(hasTestTag(TodayTags.LOAD)))
        }

    @Test
    fun `AC-49 a flipped switch is saved with one UpdateViewSettings`() =
        runComposeUiTest {
            showLive()

            onNodeWithTag(SettingsTags.detail(AppViewDto.NEXT, ViewDetail.ENERGY)).performScrollTo().performClick()
            waitForIdle()

            val expected = ViewSettingsDto(next = NextDetailsDto(energy = true))
            assertEquals(listOf(expected), queue.enqueued.map { (it as Action.UpdateViewSettings).settings })
        }

    @Test
    fun `AC-35 tapping Done in the preview sends nothing`() =
        runComposeUiTest {
            showLive()

            onNode(hasTestTag(NextTags.DONE) and inPreview, useUnmergedTree = true).performScrollTo().performClick()
            waitForIdle()

            assertEquals(emptyList(), queue.enqueued)
        }
}
