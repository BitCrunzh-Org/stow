package app.stow.ui.helper

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteractionCollection
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.test.runSkikoComposeUiTest
import androidx.compose.ui.unit.Density
import app.stow.api.AppViewDto
import app.stow.api.RepeatRuleDto
import app.stow.api.helper.EndedConnectionDto
import app.stow.api.helper.HelperPushPreview
import app.stow.api.helper.HelperPushTaskDto
import app.stow.api.helper.HelperSlidingDto
import app.stow.api.helper.HelperSlidingQuestionDto
import app.stow.api.helper.PermissionsChanged
import app.stow.client.helper.HelperArea
import app.stow.client.helper.HelperPreviewResult
import app.stow.domain.CheckInAnswer
import app.stow.domain.helper.Permission
import app.stow.ui.helper.HelperScreenFixtures.TODAY
import app.stow.ui.helpers.SEEN_PLAN
import app.stow.ui.settings.PlanSettingsFixtures.SETTINGS
import app.stow.ui.settings.SettingsPage
import app.stow.ui.settings.SettingsTags
import app.stow.ui.settings.page
import app.stow.ui.signin.SignInTags
import app.stow.ui.task.TaskFormTags
import app.stow.ui.today.TodayTags
import app.stow.ui.week.WeekTags
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Slice 005 T-26 (AC-44): every control of the helper's page, whatever lies over it, has a name of its own for a
 * screen reader, is 48 dp high, and is reached with Tab in the order it is read, on a phone and a wide page.
 *
 * `HelperFontScaleTest` has the areas at 200 percent, and the tests of each screen have what Tab and Enter do there.
 * This goes through all of them, also the forms and questions, with a plan where all buttons show and rows repeat.
 *
 * Reading: two answers may be called the same when they are under different headings, as the views are under both
 * "Appen åbner på" and "Detaljer i visningen"; two buttons may not. The date and time pickers are not looked at.
 */
@OptIn(ExperimentalTestApi::class)
class HelperControlsTest {
    private val fixtures = HelperScreenFixtures
    private val tidy = fixtures.tidy.copy(energy = 3, subtasks = fixtures.steps, repeat = RepeatRuleDto.Daily)
    private val laundry = fixtures.laundry
    private val tidyRow = HelperTags.attentionSliding(tidy.id, TODAY)

    /** Two tasks slide and have a question each, so that the same buttons are there twice. */
    private val plan =
        SEEN_PLAN.copy(
            tasks = SEEN_PLAN.tasks.map { if (it.id == tidy.id) tidy else it },
            planSettings = SETTINGS.copy(busy = SETTINGS.busy.filterNot { it.private }),
            sliding = listOf(tidy, laundry).map { HelperSlidingDto(it.id, TODAY, 3) },
            slidingQuestions = listOf(tidy, laundry).map { HelperSlidingQuestionDto(it.id, TODAY, TODAY) },
        )

    private val state =
        fixtures.shown(plan).copy(connection = fixtures.connection.copy(permissions = plan.permissions))

    private val push =
        HelperPushPreview(listOf(HelperPushTaskDto(tidy.id, TODAY, tidy.title, null)), 1, emptyList())

    private val today = HelperTags.view(AppViewDto.TODAY)
    private val week = HelperTags.view(AppViewDto.WEEK)

    /** What there is to see: the area, and what to press there. */
    private val views =
        HelperArea.entries.associate { "$it" to (it to listOf<String>()) } +
            mapOf(
                "an open task" to (HelperArea.PLAN to listOf(HelperTags.task(tidy.id, TODAY))),
                "moving a task" to
                    (HelperArea.PLAN to listOf(HelperTags.task(tidy.id, TODAY), HelperTags.TASK_MOVE)),
                "skipping a task" to
                    (HelperArea.PLAN to listOf(HelperTags.task(tidy.id, TODAY), HelperTags.TASK_SKIP)),
                "undoing a move" to
                    (HelperArea.PLAN to listOf(HelperTags.task(tidy.id, TODAY), HelperTags.undoMove(2))),
                "a push" to (HelperArea.PLAN to listOf(HelperTags.PUSH)),
                "a new task" to (HelperArea.TASKS to listOf(HelperTags.TASK_ADD, TaskFormTags.MORE)),
                "a filter" to (HelperArea.TASKS to listOf(HelperTags.filterType(tidy.type))),
                "the user's Today" to (HelperArea.USER_VIEW to listOf(today, TodayTags.GROUP_DONE)),
                "the user's calendar" to (HelperArea.USER_VIEW to listOf(today, TodayTags.SHOW_CALENDAR)),
                "the user's Week" to (HelperArea.USER_VIEW to listOf(week)),
                "a day of the user's Week" to (HelperArea.USER_VIEW to listOf(week, WeekTags.dayHeading(TODAY))),
                "deleting a task" to
                    (HelperArea.TASKS to listOf(HelperTags.listed(tidy.id), HelperTags.TASK_DELETE)),
                "a smaller task" to
                    (HelperArea.ATTENTION to listOf(HelperTags.answer(tidyRow, CheckInAnswer.SMALLER))),
            ) +
            listOf(
                SettingsPage.DAYS,
                SettingsPage.BUSY,
                SettingsPage.PLANNING,
                SettingsPage.VIEWS,
                SettingsPage.REMINDERS,
                SettingsPage.FOLLOW_UP,
            ).associate {
                "settings $it" to (HelperArea.PLAN to listOf(HelperTags.SETTINGS_OPEN, SettingsTags.page(it)))
            }

    /** The pages about signing in, an invitation and the connection, which need a server. */
    private val connecting =
        mapOf<String, ConnectingPage.() -> Unit>(
            "signing in" to {
                server.signedIn = false
                open()
                await(SignInTags.EMAIL_FIELD)
            },
            "the code" to { openCode() },
            "an offer" to { openOffer() },
            "asking for something else" to {
                openOffer()
                ui.choose(HelperTags.INVITE_OTHERS)
                await(HelperTags.ASK_SEND)
            },
            "the connection" to { openConnection() },
            "leaving" to {
                openConnection()
                ui.choose(HelperTags.LEAVE)
            },
            "ended connections" to {
                val ended = listOf(EndedConnectionDto(31, "Sara"), EndedConnectionDto(32, "Bo"))
                server.connection = ConnectingServer.NOBODY.copy(ended = ended)
                open()
                await(HelperTags.endedOk(32))
            },
        )

    private fun ConnectingPage.openCode() {
        openInvitation()
        open()
        await(HelperTags.INVITE_CODE)
    }

    private fun ConnectingPage.openOffer() {
        openCode()
        ui.onNodeWithTag(HelperTags.INVITE_CODE).performTextReplacement(ConnectingServer.CODE)
        ui.choose(HelperTags.INVITE_SEND)
        await(HelperTags.INVITE_ACCEPT)
    }

    private fun ConnectingPage.openConnection() {
        val support = ConnectingServer.SUPPORT
        val changed = PermissionsChanged(listOf(Permission.ADD_TASKS), emptyList())
        server.connection = support.copy(asked = Permission.entries, changed = changed, setupUntil = fixtures.FETCHED)
        open()
        await(HelperTags.CHANGED_OK)
        ui.choose(HelperTags.area(HelperArea.CONNECTION))
        await(HelperTags.LEAVE)
    }

    /** Runs [faults] on every view at both widths, and fails with all it finds. */
    private fun inEveryView(faults: ComposeUiTest.() -> List<String>) {
        val found = mutableListOf<String>()

        fun ComposeUiTest.look(where: String) {
            assertTrue(controls().size > 1, "$where shows no controls, so the check proves nothing")
            found += faults().map { "$where: $it" }
        }
        listOf(HelperPage.PHONE, HelperPage.WIDE).forEach { size ->
            views.forEach { (name, way) ->
                runComposeUiTest {
                    val (area, steps) = way
                    val page = HelperPage(this, size, state)
                    page.preview = { HelperPreviewResult.Preview(push) }
                    page.open(area)
                    steps.forEach { choose(it) }
                    look("$name, ${size.width}")
                }
            }
            connecting.forEach { (name, reach) ->
                runSkikoComposeUiTest(Size(size.width.value, size.height.value), Density(1f)) {
                    ConnectingPage(this).reach()
                    look("$name, ${size.width}")
                }
            }
        }
        assertTrue(found.isEmpty(), found.joinToString("\n"))
    }

    private val isControl = hasClickAction() or hasSetTextAction()

    /** Those of an open dialog, else those of the page, in the order a screen reader reads them. */
    private fun ComposeUiTest.controls(): List<SemanticsNode> = here(isControl).fetchSemanticsNodes()

    private fun ComposeUiTest.here(matcher: SemanticsMatcher): SemanticsNodeInteractionCollection {
        val hasDialog = onAllNodes(isDialog()).fetchSemanticsNodes().isNotEmpty()
        return onAllNodes(if (hasDialog) matcher and hasAnyAncestor(isDialog()) else matcher)
    }

    private fun SemanticsNode.name() = says().trim()

    private fun SemanticsNode.role(): Role? = config.getOrNull(SemanticsProperties.Role)

    private fun SemanticsNode.tag() = config.getOrNull(SemanticsProperties.TestTag)

    private fun SemanticsNode.describe() = "\"${name()}\" (${tag()}, ${role() ?: "no role"})"

    /**
     * Whether it is chosen or on; such a control needs its role, as without one Compose tells a browser that it is a
     * button (`getRoleId` in Compose 1.13) and that it can be on is lost.
     */
    private fun SemanticsNode.isChoice() = isChosenOrOn.any { it in config }

    private val isChosenOrOn = listOf(SemanticsProperties.Selected, SemanticsProperties.ToggleableState)

    /** Each control with the heading it is under, when it is one of several answers; a button is said without it. */
    private fun ComposeUiTest.withHeadings(): List<Pair<SemanticsNode, String?>> {
        var heading: String? = null
        return here(isControl or SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
            .fetchSemanticsNodes()
            .map { node ->
                if (SemanticsProperties.Heading in node.config) heading = node.name()
                node to heading.takeIf { node.isChoice() }
            }.filter { (node, _) -> isControl.matches(node) }
    }

    @Test
    fun `AC-44 every control has a name of its own and says whether it is a choice`() =
        inEveryView {
            val controls = withHeadings()
            val alike = controls.groupBy { (node, heading) -> Triple(node.name(), node.role(), heading) }.values
            controls.filter { (node, _) -> node.name().isEmpty() }.map { "no name: ${it.first.describe()}" } +
                controls.filter { (node, _) -> node.isChoice() && node.role() == null }.map {
                    "no role: ${it.first.describe()}"
                } +
                alike.filter { it.size > 1 }.map { same -> "the same name: ${same.map { it.first.describe() }}" }
        }

    @Test
    fun `AC-44 every control is at least 48 dp high`() =
        inEveryView {
            val low = controls().filter { it.layoutInfo.height < LEAST_HEIGHT }
            low.map { "${it.layoutInfo.height}: ${it.describe()}" }
        }

    @Test
    fun `AC-44 Tab goes to every control in the order it is read and never back up`() =
        inEveryView {
            // One that cannot be used now, as the button for an empty field, has no focus.
            val controls = controls().filter { SemanticsProperties.Disabled !in it.config }
            val order = controls.map { it.describe() }
            val back =
                controls.zipWithNext().filter { (one, next) -> next.isAbove(one) }.map { (one, next) ->
                    "${next.describe()} is above ${one.describe()} and comes after it"
                }

            here(isControl)[0].requestFocus()
            waitForIdle()
            val stops = List(controls.size) { focusedThenTab()?.describe() ?: "nothing" }
            back + listOfNotNull("Tab goes to $stops\n  and not to $order".takeIf { stops != order })
        }

    /** The control with the focus, which Tab then leaves. */
    private fun ComposeUiTest.focusedThenTab(): SemanticsNode? {
        val focused = here(isFocused()).fetchSemanticsNodes().firstOrNull() ?: return null
        here(isFocused())[0].performKeyInput { pressKey(Key.Tab) }
        waitForIdle()
        return focused
    }

    /** Above it in what scrolls with it, and not in a column to the right of it. */
    private fun SemanticsNode.isAbove(other: SemanticsNode): Boolean =
        scroller()?.id == other.scroller()?.id &&
            positionInRoot.y + size.height <= other.positionInRoot.y &&
            positionInRoot.x < other.positionInRoot.x + other.size.width

    private fun SemanticsNode.scroller(): SemanticsNode? =
        generateSequence(parent) { it.parent }.firstOrNull { SemanticsProperties.VerticalScrollAxisRange in it.config }

    private companion object {
        const val LEAST_HEIGHT = 48
    }
}
