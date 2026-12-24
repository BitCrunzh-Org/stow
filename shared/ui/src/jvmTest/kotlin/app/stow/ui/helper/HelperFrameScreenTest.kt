package app.stow.ui.helper

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import app.stow.client.helper.HelperArea
import app.stow.client.helper.HelperPlanState
import app.stow.ui.helper.HelperScreenFixtures.TODAY
import app.stow.ui.helper.HelperScreenFixtures.shown
import app.stow.ui.helper.HelperScreenFixtures.tidy
import app.stow.ui.resources.Res
import app.stow.ui.resources.helper_app_title
import app.stow.ui.resources.helper_area_attention
import app.stow.ui.resources.helper_area_connection
import app.stow.ui.resources.helper_area_plan
import app.stow.ui.resources.helper_area_statistics
import app.stow.ui.resources.helper_area_tasks
import app.stow.ui.resources.helper_area_user_view
import app.stow.ui.resources.helper_checking
import app.stow.ui.resources.helper_coming
import app.stow.ui.resources.helper_signed_in_as
import app.stow.ui.resources.helper_state_not_allowed
import app.stow.ui.resources.helper_state_not_connected
import app.stow.ui.resources.helper_state_paused
import app.stow.ui.resources.helper_state_unreachable
import app.stow.ui.resources.helper_state_waiting
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Slice 005 T-6 (AC-22, AC-21, AC-44, AC-5): the frame around the six areas and the plan's states in words, at
 * phone width (360 dp) and on a wide page (1000 dp). What Plan shows is in [HelperPlanScreenTest].
 *
 * API (names chosen here), package `app.stow.ui.helper`:
 * - `@Composable fun HelperFrame(state: HelperPlanState, now: Now, zone: TimeZone, helperNickname: String,
 *   signOutFailed: Boolean, onSignOut: () -> Unit)`: stateless but for the chosen area, day and open task. `zone`
 *   is that of the time in the "cannot be reached" line. [HelperTags.PROBLEM] shows when `signOutFailed`.
 *   T-9 adds `connectionArea`, what the Connection area holds ([HelperConnectionScreenTest]), and T-21 `sendHandled`
 *   ([HelperAttentionScreenTest]).
 * - [HelperTags] gains `PAGE` (the whole frame), `TITLE`, `USER` (the user's nickname), `HEADING` (the page's
 *   heading), `COMING`, `STATE`, and `area(area: HelperArea)`; `NICKNAME` is who is signed in.
 * - Danish strings, texts for the owner to read: `helper_app_title` ("Stow for hjælpere"), `helper_area_*`,
 *   `helper_coming`, `helper_state_unreachable`, `helper_state_old` (`%1$s` a time), `helper_state_not_connected`,
 *   `helper_state_waiting`, `helper_state_paused` (`%1$s` a day as 18/12), `helper_state_not_allowed`; loading is
 *   the existing `helper_checking`.
 *
 * Readings: without a plan the words show at once and in place of any area. The line about older data shows in
 * every area. On a phone the header may leave out who is signed in, as in the preview, but never Sign out.
 */
@OptIn(ExperimentalTestApi::class)
class HelperFrameScreenTest {
    private val bothWidths = listOf(HelperPage.PHONE, HelperPage.WIDE)
    private val isHeading = SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)
    private val areaNames =
        listOf(
            Res.string.helper_area_attention,
            Res.string.helper_area_plan,
            Res.string.helper_area_tasks,
            Res.string.helper_area_statistics,
            Res.string.helper_area_connection,
            Res.string.helper_area_user_view,
        ).map { words(it) }

    private val withoutPlan =
        mapOf(
            HelperPlanState.Loading to words(Res.string.helper_checking),
            HelperPlanState.Unreachable to words(Res.string.helper_state_unreachable),
            HelperPlanState.NotConnected(waiting = false) to words(Res.string.helper_state_not_connected),
            HelperPlanState.NotConnected(waiting = true) to words(Res.string.helper_state_waiting),
            HelperPlanState.Paused(LocalDate(2026, 12, 18)) to words(Res.string.helper_state_paused, "18/12"),
            HelperPlanState.NotAllowed to words(Res.string.helper_state_not_allowed),
        )

    private fun ComposeUiTest.boundsOf(tag: String): DpRect = onNodeWithTag(tag).getUnclippedBoundsInRoot()

    private fun ComposeUiTest.selectedAreas() =
        HelperArea.entries.filter { area ->
            val node = onNodeWithTag(HelperTags.area(area)).fetchSemanticsNode()
            node.config.getOrNull(SemanticsProperties.Selected) == true
        }

    @Test
    fun `AC-22 the view opens on Attention and each of the six areas can be chosen`() =
        bothWidths.forEach { size ->
            runComposeUiTest {
                HelperPage(this, size).open()

                assertEquals(listOf(HelperArea.ATTENTION), selectedAreas())
                HelperArea.entries.forEachIndexed { i, area ->
                    assertEquals(areaNames[i], says(HelperTags.area(area)).trim())
                    choose(HelperTags.area(area))

                    assertEquals(listOf(area), selectedAreas())
                    onNodeWithTag(HelperTags.HEADING).assert(isHeading)
                    if (area != HelperArea.PLAN) assertEquals(areaNames[i], says(HelperTags.HEADING).trim())
                }
            }
        }

    @Test
    fun `AC-22 a wide page has a side menu`() =
        runComposeUiTest {
            HelperPage(this, HelperPage.WIDE).open()

            val places = HelperArea.entries.map { boundsOf(HelperTags.area(it)) }
            assertTrue(places.zipWithNext().all { (a, b) -> a.bottom <= b.top && a.left == b.left }, "$places")
            val heading = boundsOf(HelperTags.HEADING)
            assertTrue(places.all { it.right <= heading.left }, "the menu is not beside the page")
        }

    @Test
    fun `AC-22 a phone has tabs in one row that can be scrolled to`() =
        runComposeUiTest {
            HelperPage(this, HelperPage.PHONE).open()

            val places = HelperArea.entries.map { boundsOf(HelperTags.area(it)) }
            assertTrue(places.zipWithNext().all { (a, b) -> a.right <= b.left && a.top == b.top }, "$places")
            val page = boundsOf(HelperTags.PAGE)
            HelperArea.entries.forEach { area ->
                onNodeWithTag(HelperTags.area(area)).performScrollTo()
                val place = boundsOf(HelperTags.area(area))
                assertTrue(place.left >= page.left && place.right <= page.right, "$area is outside the page: $place")
                assertTrue(place.bottom - place.top >= 48.dp, "$area is too low to press: $place")
            }
        }

    @Test
    fun `AC-22 an area that is not built yet says so in one line`() =
        runComposeUiTest {
            HelperPage(this).open()

            HelperArea.entries.forEach { area ->
                choose(HelperTags.area(area))
                val lines = onAllNodesWithTag(HelperTags.COMING).fetchSemanticsNodes().map { it.says().trim() }
                val isBuilt = area != HelperArea.USER_VIEW
                val expected = if (isBuilt) emptyList() else listOf(words(Res.string.helper_coming))
                assertEquals(expected, lines, "$area")
            }
        }

    @Test
    fun `AC-22 the header names the web app and who is signed in and the menu the user`() =
        runComposeUiTest {
            HelperPage(this).open()

            assertEquals(words(Res.string.helper_app_title), says(HelperTags.TITLE).trim())
            assertEquals(words(Res.string.helper_signed_in_as, "Mette"), says(HelperTags.NICKNAME).trim())
            assertTrue("Sara" in says(HelperTags.USER))
        }

    @Test
    fun `AC-22 Sign out can be reached in every area and state at both widths`() =
        bothWidths.forEach { size ->
            runComposeUiTest {
                val page = HelperPage(this, size).open()
                HelperArea.entries.forEach { area ->
                    choose(HelperTags.area(area))
                    choose(HelperTags.SIGN_OUT)
                }
                withoutPlan.keys.forEach { state ->
                    page.state = state
                    choose(HelperTags.SIGN_OUT)
                }
                assertEquals(HelperArea.entries.size + withoutPlan.size, page.signOuts)
            }
        }

    @Test
    fun `AC-21 each state without a plan is said in its own words`() {
        assertEquals(withoutPlan.size, withoutPlan.values.toSet().size, "two states share their words")
        withoutPlan.forEach { (state, expected) ->
            runComposeUiTest {
                HelperPage(this, HelperPage.PHONE, state).open()

                assertEquals(expected, says(HelperTags.STATE).trim(), "$state")
                assertFalse(isShown(HelperTags.COMING), "$state")
                val live = onNodeWithTag(HelperTags.STATE).fetchSemanticsNode().config
                assertTrue(SemanticsProperties.LiveRegion in live, "$state is not read out when it appears")
            }
        }
    }

    @Test
    fun `AC-21 older data stays with the time it is from until the server answers`() =
        runComposeUiTest {
            val page = HelperPage(this).open()
            assertFalse(isShown(HelperTags.STATE))

            page.state = shown(unreachable = true)
            HelperArea.entries.forEach { area ->
                choose(HelperTags.area(area))
                assertTrue(Regex("""\b14[.:]05\b""") in says(HelperTags.STATE), says(HelperTags.STATE))
            }
            choose(HelperTags.area(HelperArea.PLAN))
            assertTrue(isShown(HelperTags.task(tidy.id, TODAY)))

            page.state = shown()
            waitForIdle()
            assertFalse(isShown(HelperTags.STATE))
        }

    @Test
    fun `AC-5 nothing of the plan is left on the page when the plan is taken away`() =
        withoutPlan.keys.forEach { state ->
            runComposeUiTest {
                val page = HelperPage(this).open(HelperArea.PLAN)
                choose(HelperTags.task(tidy.id, TODAY))
                assertTrue(isShown(HelperTags.DETAILS))

                page.state = state
                waitForIdle()

                val said = pageSays()
                assertEquals(emptyList(), HelperScreenFixtures.titles.filter { it in said }, "$state")
                assertFalse(isShown(HelperTags.DETAILS), "$state")

                page.state = shown()
                waitForIdle()
                assertFalse(isShown(HelperTags.DETAILS), "the task opened again by itself after $state")
            }
        }

    @Test
    fun `AC-44 every control has words and says when it is chosen`() =
        bothWidths.forEach { size ->
            runComposeUiTest {
                HelperPage(this, size).open(HelperArea.PLAN)

                val controls = onAllNodes(hasClickAction()).fetchSemanticsNodes()
                assertTrue(controls.size > HelperArea.entries.size)
                assertEquals(emptyList(), controls.filter { it.says().isBlank() }.map { it.boundsInRoot })
                onNodeWithTag(HelperTags.area(HelperArea.PLAN)).assertIsSelected()
                onNodeWithTag(HelperTags.day(TODAY)).assertIsSelected()
            }
        }
}
