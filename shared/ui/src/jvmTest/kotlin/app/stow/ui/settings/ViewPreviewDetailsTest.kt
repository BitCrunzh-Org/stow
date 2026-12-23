package app.stow.ui.settings

import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.runComposeUiTest
import app.stow.api.AppViewDto
import app.stow.api.NextDetailsDto
import app.stow.api.TodayDetailsDto
import app.stow.api.ViewSettingsDto
import app.stow.api.WeekDetailsDto
import app.stow.ui.PictureChecks
import app.stow.ui.next.FakeQueue
import app.stow.ui.next.NextFixtures
import app.stow.ui.next.NextFixtures.at
import app.stow.ui.next.NextTags
import app.stow.ui.resources.Res
import app.stow.ui.resources.next_anchored
import app.stow.ui.resources.next_energy
import app.stow.ui.resources.priority_mark_high
import app.stow.ui.resources.today_busy
import app.stow.ui.today.TodayTags
import app.stow.ui.week.WeekTags
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * T-27 part 2: the live preview follows the switches that the views ignored before part 2 (spec 003 AC-35;
 * Views "Detail settings"). Part 1 ([ViewSettingsSectionTest]) pinned the switches that already worked (Next
 * energy, Today day load, Week tasks per day). Compose UI tests on the JVM target (CI only).
 *
 * The preview's sample tasks (part 1): medicine at 08:00 (Anchored, shown in Next and as Now in Today), the
 * doctor at 10:00, laundry (High priority) and shopping; in Week the first day holds the first three.
 *
 * No API beyond the views' own (see [app.stow.ui.next.NextDetailsScreenTest],
 * [app.stow.ui.today.TodayDetailsScreenTest], [app.stow.ui.week.WeekDetailsScreenTest]): the preview passes the
 * shown settings into the view models it draws (`Next.details`, `Today.details`, `Week.details`).
 *
 * T-27c: with "Vis ikoner" on, the preview's sample tasks show a picture (their pictogram, or their type icon),
 * found by the views' tags `NextTags.PICTURE`, `TodayTags.picture(occurrenceId)` and
 * `WeekTags.picture(occurrenceId)` (the tests match the prefix `TodayTags.picture("")`, so a tag must be that
 * prefix followed by the occurrence id).
 */
@OptIn(ExperimentalTestApi::class)
class ViewPreviewDetailsTest {
    private val noActions =
        object : ViewSettingsActions {
            override fun startView(view: AppViewDto) = Unit

            override fun shown(
                view: AppViewDto,
                shown: Boolean,
            ) = Unit

            override fun calendar(on: Boolean) = Unit

            override fun detailsOf(view: AppViewDto) = Unit

            override fun subtaskProgress(on: Boolean) = Unit

            override fun detail(
                view: AppViewDto,
                detail: ViewDetail,
                on: Boolean,
            ) = Unit
        }

    private fun text(resource: StringResource): String = runBlocking { getString(resource) }

    private fun ComposeUiTest.show(
        settings: ViewSettingsDto,
        detailsView: AppViewDto,
    ) = setContent { ViewSettingsSection(ViewSettingsState(settings, detailsView), noActions) }

    private val inPreview = hasAnyAncestor(hasTestTag(SettingsTags.PREVIEW))

    private fun ComposeUiTest.previewCount(matcher: SemanticsMatcher): Int =
        onAllNodes(matcher and inPreview, useUnmergedTree = true).fetchSemanticsNodes().size

    private val anchored get() = hasContentDescription(text(Res.string.next_anchored))
    private val eightOClock = hasText("08:00", substring = true)

    // Next

    @Test
    fun `AC-35 the Next preview shows the anchor icon while its switch is on as by default`() =
        runComposeUiTest {
            show(ViewSettingsDto(), AppViewDto.NEXT)

            assertEquals(1, previewCount(anchored))
        }

    @Test
    fun `AC-35 the Next preview leaves the anchor icon out while its switch is off`() =
        runComposeUiTest {
            show(ViewSettingsDto(next = NextDetailsDto(anchorIcon = false)), AppViewDto.NEXT)

            assertEquals(1, previewCount(hasTestTag(NextTags.TITLE)))
            assertEquals(0, previewCount(anchored))
        }

    @Test
    fun `AC-35 the Next preview leaves the time out while its switch is off`() =
        runComposeUiTest {
            show(ViewSettingsDto(next = NextDetailsDto(time = false)), AppViewDto.NEXT)

            assertEquals(1, previewCount(hasTestTag(NextTags.TITLE)))
            assertEquals(0, previewCount(eightOClock))
        }

    // Today

    @Test
    fun `AC-35 the Today preview shows the times while its switch is on as by default`() =
        runComposeUiTest {
            show(ViewSettingsDto(), AppViewDto.TODAY)

            assertEquals(1, previewCount(eightOClock))
        }

    @Test
    fun `AC-35 the Today preview leaves the times out while its switch is off`() =
        runComposeUiTest {
            show(ViewSettingsDto(today = TodayDetailsDto(time = false)), AppViewDto.TODAY)

            assertEquals(0, previewCount(eightOClock))
        }

    @Test
    fun `AC-35 the Today preview shows energy while its switch is on`() =
        runComposeUiTest {
            show(ViewSettingsDto(today = TodayDetailsDto(energy = true)), AppViewDto.TODAY)

            val energy = runBlocking { getString(Res.string.next_energy, 1) }
            assertTrue(previewCount(hasText(energy, substring = true)) > 0)
        }

    // Week

    @Test
    fun `AC-35 the Week preview leaves the times out while its switch is off as by default`() =
        runComposeUiTest {
            show(ViewSettingsDto(), AppViewDto.WEEK)

            assertEquals(0, previewCount(eightOClock))
        }

    @Test
    fun `AC-35 the Week preview shows the times while its switch is on`() =
        runComposeUiTest {
            show(ViewSettingsDto(week = WeekDetailsDto(time = true)), AppViewDto.WEEK)

            assertEquals(1, previewCount(eightOClock))
        }

    @Test
    fun `AC-35 the Week preview marks the High priority task while its switch is on`() =
        runComposeUiTest {
            show(ViewSettingsDto(week = WeekDetailsDto(priorityMark = true)), AppViewDto.WEEK)

            assertEquals(1, previewCount(hasContentDescription(text(Res.string.priority_mark_high))))
        }

    @Test
    fun `AC-35 the Week preview leaves the priority mark out while its switch is off as by default`() =
        runComposeUiTest {
            show(ViewSettingsDto(), AppViewDto.WEEK)

            assertEquals(0, previewCount(hasContentDescription(text(Res.string.priority_mark_high))))
        }

    // Busy time (T-27a; AC-35 as updated for OQ-18): the preview's sample day has at least one busy block

    private val busyRow = hasTestTag(TodayTags.BUSY_ROW)
    private val optaget get() = hasText(text(Res.string.today_busy), substring = true)

    @Test
    fun `AC-35 the Today preview shows busy rows while Busy time is on as by default`() =
        runComposeUiTest {
            show(ViewSettingsDto(), AppViewDto.TODAY)

            assertTrue(previewCount(busyRow) > 0)
        }

    @Test
    fun `AC-35 the Today preview shows no busy rows while Busy time is off`() =
        runComposeUiTest {
            show(ViewSettingsDto(today = TodayDetailsDto(busyTime = false)), AppViewDto.TODAY)

            assertEquals(1, previewCount(eightOClock))
            assertEquals(0, previewCount(busyRow))
        }

    @Test
    fun `AC-35 the Week preview shows no busy time while Busy time is off as by default`() =
        runComposeUiTest {
            show(ViewSettingsDto(), AppViewDto.WEEK)

            assertEquals(0, previewCount(optaget))
        }

    @Test
    fun `AC-35 the Week preview shows busy time ranges while Busy time is on`() =
        runComposeUiTest {
            show(ViewSettingsDto(week = WeekDetailsDto(busyTime = true)), AppViewDto.WEEK)

            assertTrue(previewCount(optaget) > 0)
        }

    @Test
    fun `AC-35 flipping the Week Busy time switch on shows busy time in the preview at once`() =
        runComposeUiTest {
            val queue = FakeQueue(NextFixtures.copyOf()) { at(12) }
            val flow = ViewSettingsFlow(queue.plan, queue::enqueue)
            val live =
                object : ViewSettingsActions by noActions {
                    override fun detailsOf(view: AppViewDto) = flow.showDetailsOf(view)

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
            onNodeWithTag(SettingsTags.detailsOf(AppViewDto.WEEK)).performScrollTo().performClick()
            waitForIdle()
            assertEquals(0, previewCount(optaget))

            onNodeWithTag(SettingsTags.detail(AppViewDto.WEEK, ViewDetail.BUSY_TIME)).performScrollTo().performClick()
            waitForIdle()

            assertTrue(previewCount(optaget) > 0)
        }

    // Vis ikoner (T-27c; AC-35 "Icons"): the preview's sample tasks show their picture while the switch is on

    private fun tagStartsWith(prefix: String): SemanticsMatcher =
        SemanticsMatcher("test tag starts with $prefix") { node ->
            node.config.getOrNull(SemanticsProperties.TestTag)?.startsWith(prefix) == true
        }

    private val nextPicture = hasTestTag(NextTags.PICTURE)
    private val todayPicture = tagStartsWith(TodayTags.picture(""))
    private val weekPicture = tagStartsWith(WeekTags.picture(""))

    private fun ComposeUiTest.waitForPreview(matcher: SemanticsMatcher) {
        waitUntil(timeoutMillis = PictureChecks.WAIT_MILLIS) { previewCount(matcher) > 0 }
    }

    @Test
    fun `AC-35 the Next preview shows no picture while Vis ikoner is off as by default`() =
        runComposeUiTest {
            show(ViewSettingsDto(), AppViewDto.NEXT)
            waitForIdle()

            assertEquals(1, previewCount(hasTestTag(NextTags.TITLE)))
            assertEquals(0, previewCount(nextPicture))
        }

    @Test
    fun `AC-35 the Next preview shows the task's picture while Vis ikoner is on`() =
        runComposeUiTest {
            show(ViewSettingsDto(next = NextDetailsDto(icons = true)), AppViewDto.NEXT)

            waitForPreview(nextPicture)
            assertEquals(1, previewCount(nextPicture))
        }

    @Test
    fun `AC-35 the Today preview shows no pictures while Vis ikoner is off as by default`() =
        runComposeUiTest {
            show(ViewSettingsDto(), AppViewDto.TODAY)
            waitForIdle()

            assertEquals(1, previewCount(eightOClock))
            assertEquals(0, previewCount(todayPicture))
        }

    @Test
    fun `AC-35 the Today preview shows the tasks' pictures while Vis ikoner is on`() =
        runComposeUiTest {
            show(ViewSettingsDto(today = TodayDetailsDto(icons = true)), AppViewDto.TODAY)

            waitForPreview(todayPicture)
        }

    @Test
    fun `AC-35 the Week preview shows no pictures while Vis ikoner is off as by default`() =
        runComposeUiTest {
            show(ViewSettingsDto(), AppViewDto.WEEK)
            waitForIdle()

            assertEquals(0, previewCount(weekPicture))
        }

    @Test
    fun `AC-35 the Week preview shows the tasks' pictures while Vis ikoner is on`() =
        runComposeUiTest {
            show(ViewSettingsDto(week = WeekDetailsDto(icons = true)), AppViewDto.WEEK)

            waitForPreview(weekPicture)
        }

    @Test
    fun `AC-35 flipping Vis ikoner on in Today shows pictures in the preview at once`() =
        runComposeUiTest {
            val queue = FakeQueue(NextFixtures.copyOf()) { at(12) }
            val flow = ViewSettingsFlow(queue.plan, queue::enqueue)
            val live =
                object : ViewSettingsActions by noActions {
                    override fun detailsOf(view: AppViewDto) = flow.showDetailsOf(view)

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
            onNodeWithTag(SettingsTags.detailsOf(AppViewDto.TODAY)).performScrollTo().performClick()
            waitForIdle()
            assertEquals(0, previewCount(todayPicture))

            onNodeWithTag(SettingsTags.detail(AppViewDto.TODAY, ViewDetail.ICONS)).performScrollTo().performClick()

            waitForPreview(todayPicture)
        }

    // Live: the section over the real state holder and the fake queue

    @Test
    fun `AC-35 flipping the Next anchor icon switch off hides the anchor in the preview at once`() =
        runComposeUiTest {
            val queue = FakeQueue(NextFixtures.copyOf()) { at(12) }
            val flow = ViewSettingsFlow(queue.plan, queue::enqueue)
            val live =
                object : ViewSettingsActions by noActions {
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
            assertEquals(1, previewCount(anchored))

            onNodeWithTag(SettingsTags.detail(AppViewDto.NEXT, ViewDetail.ANCHOR_ICON)).performScrollTo().performClick()
            waitForIdle()

            assertEquals(0, previewCount(anchored))
        }
}
