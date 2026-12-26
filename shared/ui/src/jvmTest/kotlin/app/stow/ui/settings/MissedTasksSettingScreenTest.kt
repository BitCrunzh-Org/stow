package app.stow.ui.settings

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.runComposeUiTest
import app.stow.domain.MissedTasks
import app.stow.ui.A11yFixtures.noActions
import app.stow.ui.settings.PlanSettingsFixtures.SETTINGS
import app.stow.ui.shownText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * T-46 the setting for missed tasks on the planning page (spec 003 AC-41a), for the user. The page is the one of
 * [PlanSettingsScreenTest]; what is sent is in [PlanSettingsFlowTest], and the helper's page in
 * `HelperOtherSettingsScreenTest`.
 *
 * API (names chosen by these tests), package `app.stow.ui.settings`:
 * - in `PlanningActions`: `fun missedTasks(choice: MissedTasks)`
 * - `fun SettingsTags.missedTasks(choice: MissedTasks): String`: the radio row of [choice]
 * - `SettingsTags.MISSED_RULE`: the sentence that gives the rule of the chosen option
 * - `SettingsTags.GRACE` (as before) is the wait, now there only when it counts
 *
 * The heading and the three options are pinned as the spec has them. Of the rule and the wait only what they must
 * tell is pinned, so the owner can change the words.
 */
@OptIn(ExperimentalTestApi::class)
class MissedTasksSettingScreenTest {
    private val actions = RecordingPlanActions()

    private val options =
        mapOf(
            MissedTasks.END_OF_DAY to "Flyt den, når dagen er slut",
            MissedTasks.END_OF_DAY_EXCEPT_DUE_TODAY to
                "Flyt den, når dagen er slut, bortset fra opgaver, som skal færdiggøres samme dag",
            MissedTasks.SAME_DAY to "Flyt den samme dag",
        )

    /** The planning page with [choice] and a wait of [wait] minutes. */
    private fun onPlanning(
        choice: MissedTasks = SETTINGS.missedTasks,
        wait: Int = SETTINGS.gracePeriodMinutes,
        test: ComposeUiTest.() -> Unit,
    ) = runComposeUiTest {
        val settings = SETTINGS.copy(missedTasks = choice, gracePeriodMinutes = wait)
        setContent {
            SettingsScreen(
                views = ViewSettingsState(),
                viewActions = noActions<ViewSettingsActions>(),
                planSettings = PlanSettingsState(settings = settings),
                planActions = actions,
                onClose = {},
                account = AccountState(),
                accountActions = NoAccountActions,
                reminders = ReminderSettingsState(),
                reminderActions = RecordingReminderActions(),
            )
        }
        onNodeWithTag(SettingsTags.page(SettingsPage.PLANNING)).performClick()
        test()
    }

    private fun ComposeUiTest.shown(tag: String): String = onNodeWithTag(tag).performScrollTo().shownText()

    private fun String.tells(minutes: Int) = Regex("""\b$minutes\b""").containsMatchIn(this)

    @Test
    fun `AC-41a the planning page asks about missed tasks with the three choices in order`() =
        onPlanning {
            onNode(hasText("Når en opgave ikke blev nået") and isHeading()).assertExists()
            options.forEach { (choice, words) -> assertEquals(words, shown(SettingsTags.missedTasks(choice))) }
            val tops =
                options.keys.map {
                    onNodeWithTag(SettingsTags.missedTasks(it)).fetchSemanticsNode().positionInRoot.y
                }
            assertEquals(tops.sorted(), tops)
        }

    @Test
    fun `AC-41a the choice at first is the end of the day except for tasks to be finished today`() =
        onPlanning {
            onNodeWithTag(SettingsTags.missedTasks(MissedTasks.END_OF_DAY_EXCEPT_DUE_TODAY)).assertIsSelected()
            assertTrue(shown(SettingsTags.GRACE).tells(30), "the wait is 30 minutes at first")
        }

    @Test
    fun `AC-41a AC-43 a screen reader meets one group of radio buttons with only the chosen one selected`() =
        MissedTasks.entries.forEach { chosen ->
            onPlanning(chosen) {
                val inGroup = hasAnyAncestor(SemanticsMatcher.keyIsDefined(SemanticsProperties.SelectableGroup))
                MissedTasks.entries.forEach { choice ->
                    val row = onNodeWithTag(SettingsTags.missedTasks(choice))
                    row.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
                    row.assert(inGroup)
                    if (choice == chosen) row.assertIsSelected() else row.assertIsNotSelected()
                }
            }
        }

    @Test
    fun `AC-41a tapping a choice reports that choice and nothing else`() =
        MissedTasks.entries.forEach { choice ->
            actions.taps.clear()
            onPlanning(MissedTasks.entries.first { it != choice }) {
                onNodeWithTag(SettingsTags.missedTasks(choice)).performScrollTo().performClick()

                assertEquals(listOf("missed tasks $choice"), actions.taps)
            }
        }

    @Test
    fun `AC-41a the wait is there with the second and third choice and not with the first`() =
        mapOf(
            MissedTasks.END_OF_DAY to false,
            MissedTasks.END_OF_DAY_EXCEPT_DUE_TODAY to true,
            MissedTasks.SAME_DAY to true,
        ).forEach { (choice, isThere) ->
            onPlanning(choice) {
                val grace = SettingsTags.GRACE
                listOf(grace, SettingsTags.less(grace), SettingsTags.more(grace)).forEach { tag ->
                    if (isThere) onNodeWithTag(tag).assertExists() else onNodeWithTag(tag).assertDoesNotExist()
                }
            }
        }

    @Test
    fun `AC-41a the wait is said to count from when the task should have been finished`() =
        onPlanning(MissedTasks.SAME_DAY, wait = 45) {
            val wait = shown(SettingsTags.GRACE)

            assertTrue(wait.tells(45), wait)
            assertTrue("færdig" in wait, wait)
            assertFalse("tidspunkt" in wait, "it no longer counts from the task's time: $wait")
        }

    @Test
    fun `AC-41a no wait is shown as 0 minutes`() =
        onPlanning(MissedTasks.SAME_DAY, wait = 0) {
            assertTrue(shown(SettingsTags.GRACE).tells(0), shown(SettingsTags.GRACE))
        }

    @Test
    fun `AC-41a with the first choice the rule is the end of the day and names no wait`() =
        onPlanning(MissedTasks.END_OF_DAY, wait = 45) {
            val rule = shown(SettingsTags.MISSED_RULE)

            assertTrue("dagen er slut" in rule, rule)
            assertFalse(rule.any { it.isDigit() }, rule)
        }

    @Test
    fun `AC-41a with the second choice the rule has the end of the day and the wait for tasks to be finished today`() =
        onPlanning(MissedTasks.END_OF_DAY_EXCEPT_DUE_TODAY, wait = 45) {
            val rule = shown(SettingsTags.MISSED_RULE)

            listOf("dagen er slut", "samme dag", "færdig").forEach { assertTrue(it in rule, "\"$it\" not in: $rule") }
            assertTrue(rule.tells(45), rule)
        }

    @Test
    fun `AC-41a with the third choice the rule has the wait and that it may be a later day`() =
        onPlanning(MissedTasks.SAME_DAY, wait = 45) {
            val rule = shown(SettingsTags.MISSED_RULE)

            listOf("samme dag", "senere dag", "færdig").forEach { assertTrue(it in rule, "\"$it\" not in: $rule") }
            assertFalse("dagen er slut" in rule, rule)
            assertTrue(rule.tells(45), rule)
        }
}
