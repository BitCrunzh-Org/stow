package app.stow.ui.helper

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.runSkikoComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import app.stow.api.AppViewDto
import app.stow.api.RepeatRuleDto
import app.stow.api.helper.HelperExpiredDto
import app.stow.api.helper.HelperMoveReasonDto
import app.stow.api.helper.HelperMoveReasonKind
import app.stow.api.helper.HelperProposalDto
import app.stow.api.helper.HelperTaskDto
import app.stow.api.helper.HelperWaitingDto
import app.stow.client.helper.HelperArea
import app.stow.client.helper.HelperPlanState
import app.stow.client.helper.HelperTaskList
import app.stow.client.helpers.SeenByHelperState
import app.stow.domain.Priority
import app.stow.ui.A11yFixtures.noActions
import app.stow.ui.helper.HelperScreenFixtures.COPENHAGEN
import app.stow.ui.helper.HelperScreenFixtures.TODAY
import app.stow.ui.helpers.ALL_PERMISSIONS
import app.stow.ui.helpers.HelpersPageServer
import app.stow.ui.helpers.SEEN_PLAN
import app.stow.ui.helpers.SeenByHelperActions
import app.stow.ui.helpers.SeenByHelperPage
import app.stow.ui.helpers.bo
import app.stow.ui.theme.StowTheme
import app.stow.ui.today.TodayTags
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.time.Instant

/**
 * The helper's areas at 200 percent font size on a phone 360 dp wide (slice 005 T-6 and T-19; AC-43, AC-44; slice 003
 * AC-43), both in the web app and as the user sees them in "Se hvad Bo ser".
 *
 * Stricter than [app.stow.ui.FontScaleTest]: no ellipsis either, no word broken in two, nothing outside the page or on
 * top of something else, and buttons at least 48 dp high.
 *
 * Readings:
 * - A word may be broken only when it is wider than [ROOM_FOR_A_WORD], what a row has beside its picture.
 * - The page is as high as all there is on it, so that nothing is only scrolled away. What scrolls sideways, as the
 *   days and the menu, may go past the edge, but each item in it must fit on the screen.
 * - The time and the numbers of a row are beside the title when its longest word fits there, else below it, at any font
 *   size. So a short title keeps them beside it at 100 percent, and no word is broken there either.
 * - Pictures without a label are not seen by the test.
 * - Today and Week in "Brugerens visning" are the phone's own screens, which break the load of a day in two at this
 *   size ("Plads tilba-ge"), and whose progress bars reach up to the title for screen readers. So there only what
 *   [app.stow.ui.FontScaleTest] asks of them is looked at, and that nothing is outside the page. Next is strict, with
 *   the choice of view and the line above it. A day opened in Week is left out: beside the phone's way back there is no
 *   room for the day's name at this size.
 */
@OptIn(ExperimentalTestApi::class)
class HelperFontScaleTest {
    private val fixtures = HelperScreenFixtures
    private val medicine =
        fixtures.medicine.copy(
            title = "Tage medicin efter morgenmaden",
            repeat = RepeatRuleDto.Daily,
            priority = Priority.HIGH,
        )

    /** All its words fit beside the numbers at 100 percent. */
    private val tidy =
        fixtures.tidy.copy(
            title = "Rydde op i køkkenet og stuen",
            note = "Begynd med bordet",
            subtasks = fixtures.steps,
            repeat = RepeatRuleDto.Daily,
        )
    private val photos = fixtures.call.copy(id = "photos", title = "Sortere fotos fra sommerferien")
    private val form = fixtures.walk.copy(id = "form", title = "Sende skemaet til kommunen", priority = Priority.LOW)
    private val choir = fixtures.shopping.copy(id = "choir", title = "Synge i kor med naboen")

    private val plan =
        SEEN_PLAN.copy(
            tasks =
                SEEN_PLAN.tasks.map { task -> listOf(medicine, tidy).find { it.id == task.id } ?: task } +
                    listOf(photos, form),
            waiting = listOf(HelperWaitingDto(photos.id, TODAY, LocalDateTime(2026, 12, 12, 22, 0), overrides = null)),
            expired = listOf(expired(form)),
            proposals = listOf(HelperProposalDto(1, Instant.parse("2026-12-14T07:00:00Z"), choir)),
            statistics =
                SEEN_PLAN.statistics.orEmpty().flatMap { ended ->
                    listOf(ended) + listOf(medicine, tidy).map { ended.copy(taskId = it.id, moves = 12) }
                },
        )

    private fun expired(task: HelperTaskDto): HelperExpiredDto {
        val day = LocalDate(2026, 12, 11)
        return HelperExpiredDto(task.id, day, day, HelperMoveReasonDto(HelperMoveReasonKind.DONE_BY_PASSED), null)
    }

    private fun ComposeUiTest.openWebApp() {
        val connection = fixtures.connection.copy(permissions = plan.permissions)
        val state = HelperPlanState.Shown(connection, plan, fixtures.FETCHED, unreachable = false)
        HelperPage(this, DpSize(WIDTH.dp, HEIGHT.dp), state).open()
    }

    private fun ComposeUiTest.openOnTheUsersPhone() {
        val helper = checkNotNull(bo(ALL_PERMISSIONS, asks = ALL_PERMISSIONS).helper)
        val state = SeenByHelperState.Shown(plan)
        val now = fixtures.at(hour = 9)
        setContent {
            StowTheme {
                val seen = helper.copy(setupUntil = HelpersPageServer.END)
                SeenByHelperPage(state, seen, "Sara", now, COPENHAGEN, noActions<SeenByHelperActions>())
            }
        }
    }

    /** Runs [test] on the web app and on the user's phone. */
    private fun onBoth(
        fontScale: Float,
        test: ComposeUiTest.(where: String) -> Unit,
    ) {
        val pages =
            mapOf<String, ComposeUiTest.() -> Unit>(
                "web app" to { openWebApp() },
                "user's phone" to { openOnTheUsersPhone() },
            )
        pages.forEach { (where, open) ->
            runSkikoComposeUiTest(Size(WIDTH, HEIGHT), Density(1f, fontScale)) {
                open()
                test(where)
            }
        }
    }

    /** Opens [area], presses each of [steps] in turn and looks at the page then; [within] is the part looked at. */
    private fun assertReadable(
        area: HelperArea,
        vararg steps: String,
        within: String? = null,
        fontScale: Float = LARGEST_FONT_SCALE,
        isPhoneScreen: Boolean = false,
    ) {
        val faults = mutableListOf<String>()
        onBoth(fontScale) { where ->
            choose(HelperTags.area(area))
            steps.forEach { choose(it) }
            waitForIdle()
            faults += faultsIn(within, isPhoneScreen).map { "$where: $it" }
        }
        assertTrue(faults.isEmpty(), "at font scale $fontScale:\n${faults.joinToString("\n")}")
    }

    /** Also what screen readers get in other words, as the days of the chart. */
    private fun ComposeUiTest.nodes(
        key: SemanticsMatcher,
        within: String?,
    ): List<SemanticsNode> {
        val matcher = if (within == null) key else key and hasAnyAncestor(hasTestTag(within))
        return onAllNodes(matcher, useUnmergedTree = true).fetchSemanticsNodes()
    }

    private fun ComposeUiTest.faultsIn(
        within: String?,
        isPhoneScreen: Boolean,
    ): List<String> {
        val texts = nodes(SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult), within)
        val labelled = nodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.ContentDescription), within)
        val buttons = nodes(SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick), within)
        assertTrue(texts.isNotEmpty() && buttons.isNotEmpty(), "the page is empty, so the check proves nothing")
        val all = (texts + labelled + buttons).distinctBy { it.id }
        // The name of the web app is above every area and has a test of its own.
        val read = texts.filter { it.config.getOrNull(SemanticsProperties.TestTag) != HelperTags.TITLE }
        return read.flatMap { it.textFaults(mayBreakWords = isPhoneScreen) } +
            buttons.filter { it.room() < LEAST_HEIGHT }.map { "${it.name()} has only ${it.room()} dp to press" } +
            all.filter { it.isCutOff() }.map { "${it.name()} is partly outside: ${it.size}, seen ${it.boundsInRoot}" } +
            if (isPhoneScreen) emptyList() else overlaps(all)
    }

    /** The height kept free for the control: a chip or an icon button is drawn lower than that. */
    private fun SemanticsNode.room() = layoutInfo.height

    private fun SemanticsNode.name() = "\"${says().trim()}\""

    private fun SemanticsNode.textFaults(mayBreakWords: Boolean = false): List<String> {
        val results = mutableListOf<TextLayoutResult>()
        config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(results)
        val layout = results.first()
        val text = layout.layoutInput.text.text
        val lines = 0 until layout.lineCount
        val widest = lines.maxOf { layout.getLineRight(it) - layout.getLineLeft(it) }
        val lineHeight = layout.multiParagraph.height / layout.lineCount
        val isShortened = layout.multiParagraph.didExceedMaxLines || lines.any { layout.isLineEllipsized(it) }
        val isClipped =
            (widest > layout.size.width + ROUNDING && layout.size.width < layout.widthOf(text)) ||
                layout.multiParagraph.height - layout.size.height > lineHeight * PART_OF_A_LINE
        val broken = if (mayBreakWords) emptyList() else layout.brokenWords()
        val box = "${name()} in ${layout.size}"
        return listOfNotNull(
            "$box is shortened".takeIf { isShortened },
            "$box is clipped".takeIf { isClipped },
            "$box breaks $broken".takeIf { broken.isNotEmpty() },
        )
    }

    /** The words that go on on the next line though they would fit on one. */
    private fun TextLayoutResult.brokenWords(): List<String> {
        val text = layoutInput.text.text
        return (0 until lineCount - 1)
            .map { getLineEnd(it) }
            .filter { it in 1 until text.length && !text[it - 1].endsAWord() && !text[it].isWhitespace() }
            .map { end ->
                val before = text.take(end).takeLastWhile { !it.endsAWord() }
                before + text.drop(end).takeWhile { !it.endsAWord() }
            }.distinct()
            .filter { widthOf(it) <= ROOM_FOR_A_WORD }
    }

    /** How wide [words] in the style of this text are on one line; a line alone can say 2 px more on the JVM. */
    private fun TextLayoutResult.widthOf(words: String): Int {
        val measurer = TextMeasurer(layoutInput.fontFamilyResolver, layoutInput.density, layoutInput.layoutDirection)
        return measurer.measure(words, layoutInput.style).size.width
    }

    private fun Char.endsAWord() = isWhitespace() || this in "-–"

    private fun SemanticsNode.sidewaysScroller(): SemanticsNode? =
        generateSequence(parent) { it.parent }
            .firstOrNull { SemanticsProperties.HorizontalScrollAxisRange in it.config }

    private fun SemanticsNode.isCutOff(): Boolean {
        val scroller = sidewaysScroller()
        if (scroller != null) return size.width > scroller.size.width + ROUNDING
        return size.width - boundsInRoot.width > ROUNDING || size.height - boundsInRoot.height > ROUNDING
    }

    private fun SemanticsNode.isIn(whole: SemanticsNode): Boolean {
        val around = generateSequence(parent) { it.parent }
        return around.any { it.id == whole.id }
    }

    private fun overlaps(nodes: List<SemanticsNode>): List<String> =
        nodes.flatMapIndexed { index, one ->
            nodes
                .drop(index + 1)
                .filter { !it.isIn(one) && !one.isIn(it) }
                .filter { other ->
                    val both = one.boundsInRoot.intersect(other.boundsInRoot)
                    both.width > ROUNDING && both.height > ROUNDING
                }.map { "${one.name()} and ${it.name()} are on top of each other" }
        }

    @Test
    fun `AC-43 the name of the web app can be read at 200 percent`() =
        runSkikoComposeUiTest(Size(WIDTH, HEIGHT), Density(1f, LARGEST_FONT_SCALE)) {
            openWebApp()
            val name = nodes(hasTestTag(HelperTags.TITLE), within = null).single()
            assertTrue(name.textFaults().isEmpty(), "${name.textFaults()}")
        }

    @Test
    fun `AC-43 AC-44 Attention can be read at 200 percent`() = assertReadable(HelperArea.ATTENTION)

    @Test
    fun `AC-43 AC-44 Plan with its days and tasks can be read at 200 percent`() = assertReadable(HelperArea.PLAN)

    @Test
    fun `AC-43 AC-44 all tasks can be read at 200 percent`() = assertReadable(HelperArea.TASKS)

    @Test
    fun `AC-43 AC-44 the waiting list can be read at 200 percent`() =
        assertReadable(HelperArea.TASKS, HelperTags.taskList(HelperTaskList.WAITING))

    @Test
    fun `AC-43 AC-44 the expired tasks can be read at 200 percent`() =
        assertReadable(HelperArea.TASKS, HelperTags.taskList(HelperTaskList.EXPIRED))

    @Test
    fun `AC-43 AC-44 an open task can be read at 200 percent`() =
        listOf(medicine, tidy).forEach {
            val row = HelperTags.task(it.id, TODAY)
            assertReadable(HelperArea.PLAN, row, within = HelperTags.DETAILS)
        }

    /** Only in the web app, as the buttons are turned off on the user's phone. */
    @Test
    fun `AC-43 AC-44 AC-48 the questions of an open task can be read at 200 percent`() =
        mapOf(
            HelperTags.TASK_SKIP to HelperTags.SKIP_DIALOG,
            HelperTags.undoMove(2) to HelperTags.UNDO_MOVE_DIALOG,
            HelperTags.TASK_DELETE to HelperTags.DELETE_DIALOG,
        ).forEach { (button, dialog) ->
            runSkikoComposeUiTest(Size(WIDTH, HEIGHT), Density(1f, LARGEST_FONT_SCALE)) {
                openWebApp()
                listOf(HelperTags.area(HelperArea.PLAN), HelperTags.task(tidy.id, TODAY), button).forEach { choose(it) }
                val faults = faultsIn(within = dialog, isPhoneScreen = false)
                assertTrue(faults.isEmpty(), "$dialog:\n${faults.joinToString("\n")}")
            }
        }

    @Test
    fun `AC-43 AC-44 Statistics can be read at 200 percent`() = assertReadable(HelperArea.STATISTICS)

    @Test
    fun `AC-43 AC-44 Connection can be read at 200 percent`() = assertReadable(HelperArea.CONNECTION)

    @Test
    fun `AC-25 AC-43 AC-44 the user's Next can be read at 200 percent`() = assertReadable(HelperArea.USER_VIEW)

    @Test
    fun `AC-25 AC-43 AC-44 the user's Today can be read at 200 percent`() =
        assertReadable(
            HelperArea.USER_VIEW,
            HelperTags.view(AppViewDto.TODAY),
            TodayTags.GROUP_DONE,
            isPhoneScreen = true,
        )

    @Test
    fun `AC-25 AC-43 AC-44 the user's Week can be read at 200 percent`() =
        assertReadable(HelperArea.USER_VIEW, HelperTags.view(AppViewDto.WEEK), isPhoneScreen = true)

    @Test
    fun `AC-43 no word is broken in the lists of tasks at 100 percent`() {
        assertReadable(HelperArea.TASKS, fontScale = 1f)
        listOf(HelperTaskList.WAITING, HelperTaskList.EXPIRED).forEach {
            assertReadable(HelperArea.TASKS, HelperTags.taskList(it), fontScale = 1f)
        }
    }

    @Test
    fun `AC-43 no word is broken in Statistics at 100 percent`() = assertReadable(HelperArea.STATISTICS, fontScale = 1f)

    /** Where the title and the numbers of [task] are in Plan, Tasks and Statistics, and what its row says. */
    private fun onRowsOf(
        task: HelperTaskDto,
        fontScale: Float,
        test: (where: String, title: Rect, numbers: Rect, says: String) -> Unit,
    ) {
        val rows =
            mapOf(
                HelperArea.PLAN to (HelperTags.task(task.id, TODAY) to "point"),
                HelperArea.TASKS to (HelperTags.listed(task.id) to "point"),
                HelperArea.STATISTICS to (HelperTags.statsTask(task.id) to "udført"),
            )
        onBoth(fontScale) { where ->
            rows.forEach { (area, row) ->
                val (tag, words) = row
                choose(HelperTags.area(area))
                val texts = nodes(SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult), tag)
                val title = texts.single { task.title in it.says() }.boundsInRoot
                val numbers = texts.single { words in it.says() }.boundsInRoot
                test("$where, $area", title, numbers, says(tag))
            }
        }
    }

    @Test
    fun `AC-43 the numbers stay beside a title whose words fit there at 100 percent`() =
        onRowsOf(tidy, fontScale = 1f) { where, title, numbers, _ ->
            val isBeside = numbers.left >= title.right && numbers.top < title.bottom + title.height
            assertTrue(isBeside, "$where: the title is at $title and the numbers at $numbers")
        }

    @Test
    fun `AC-43 AC-44 a screen reader meets the title before the numbers also when they are below it`() =
        onRowsOf(medicine, LARGEST_FONT_SCALE) { where, title, numbers, says ->
            assertTrue(numbers.top >= title.bottom, "$where: the title is at $title and the numbers at $numbers")
            val isFirst = medicine.title in says && says.substringBefore(medicine.title).none { it.isDigit() }
            assertTrue(isFirst, "$where says \"$says\"")
        }

    private companion object {
        const val LARGEST_FONT_SCALE = 2f
        const val WIDTH = 360f
        const val HEIGHT = 12000f
        const val LEAST_HEIGHT = 48

        /** A panel is 288 dp wide inside; a picture and the gap after it take 38 of them. */
        const val ROOM_FOR_A_WORD = 250
        const val ROUNDING = 2f
        const val PART_OF_A_LINE = 0.25f
    }
}
