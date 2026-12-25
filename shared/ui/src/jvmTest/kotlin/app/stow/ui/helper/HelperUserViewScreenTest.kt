package app.stow.ui.helper

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.test.swipeLeft
import app.stow.api.ActorDto
import app.stow.api.AppViewDto
import app.stow.api.ViewSettingsDto
import app.stow.api.helper.HelperExpiredDto
import app.stow.api.helper.HelperMoveReasonDto
import app.stow.api.helper.HelperMoveReasonKind
import app.stow.api.helper.HelperPlan
import app.stow.api.helper.HelperTaskDto
import app.stow.api.helper.HelperWaitingDto
import app.stow.client.helper.HelperArea
import app.stow.client.helper.formOccurrenceId
import app.stow.planner.LoadLevel
import app.stow.ui.CardChecks.assertOnCards
import app.stow.ui.CardChecks.node
import app.stow.ui.helper.HelperScreenFixtures.THURSDAY
import app.stow.ui.helper.HelperScreenFixtures.TODAY
import app.stow.ui.helper.HelperScreenFixtures.TUESDAY
import app.stow.ui.helper.HelperScreenFixtures.at
import app.stow.ui.helper.HelperScreenFixtures.call
import app.stow.ui.helper.HelperScreenFixtures.dentist
import app.stow.ui.helper.HelperScreenFixtures.evening
import app.stow.ui.helper.HelperScreenFixtures.laundry
import app.stow.ui.helper.HelperScreenFixtures.medicine
import app.stow.ui.helper.HelperScreenFixtures.shopping
import app.stow.ui.helper.HelperScreenFixtures.shown
import app.stow.ui.helper.HelperScreenFixtures.tidy
import app.stow.ui.helper.HelperScreenFixtures.walk
import app.stow.ui.helper.HelperScreenFixtures.withSteps
import app.stow.ui.next.NextTags
import app.stow.ui.resources.Res
import app.stow.ui.resources.moved_mark
import app.stow.ui.resources.subtask_progress
import app.stow.ui.resources.subtask_state_done
import app.stow.ui.resources.subtask_state_not_done
import app.stow.ui.resources.today_folded
import app.stow.ui.resources.today_unfolded
import app.stow.ui.resources.view_next
import app.stow.ui.resources.view_today
import app.stow.ui.resources.view_week
import app.stow.ui.settings.PlanSettingsFixtures.SETTINGS
import app.stow.ui.task.SubtaskTags
import app.stow.ui.text.plainWords
import app.stow.ui.today.TodayTags
import app.stow.ui.week.WeekTags
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.plus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Slice 005 T-17 (AC-25, with AC-12, AC-19, AC-43, AC-44 and AC-47): "Brugerens visning", the user's own Next, Today
 * and Week read only. What they are made from is in `HelperUserViewTest` (`shared/client`), and the phone's screens
 * have tests of their own. Half past nine on Monday 14 December 2026.
 *
 * API (names chosen here): [HelperTags] gains `view(view: AppViewDto)`, the choice of each view, and `VIEW_ABOUT`, the
 * line about private tasks, and loses `COMING`. Everything in the views keeps the phone's tags ([NextTags],
 * [TodayTags], [WeekTags]), with [formOccurrenceId] for the occurrences. How the phone's screens get to know that they
 * are only looked at is the implementer's choice. No new strings: the line is `helper_tasks_about`, and the views have
 * the names of the phone's bottom bar. `helper_coming` goes.
 *
 * Readings:
 * - The choice has the views the user has not hidden, in the order of the phone, and the start view is chosen. There
 *   is no choice when only Next is left, as the phone then has no bottom bar.
 * - What does something is not there, rather than turned off: Done, Udsæt, the round ticks in Today, the empty times of
 *   the calendar and the push. Otherwise the helper would see buttons that never work, next to areas where they do.
 *   A subtask is said with its state, as for a helper who may not tick.
 * - Tasks, moved marks, "Venter (n)" and "Udløbet (n)" are shown but open nothing; Plan and Tasks have the details.
 * - The choice of view, a day in Week and the way back, list or calendar, and the folded Done do work. So does that of
 *   phone or tablet (AC-25a), which is in [HelperUserViewLayoutScreenTest].
 */
@OptIn(ExperimentalTestApi::class)
class HelperUserViewScreenTest {
    private val medicineId = formOccurrenceId(medicine.id, TODAY)
    private val tidyId = formOccurrenceId(tidy.id, TODAY)
    private val eveningId = formOccurrenceId(evening.id, TODAY)
    private val shoppingId = formOccurrenceId(shopping.id, TODAY)
    private val laundryId = formOccurrenceId(laundry.id, TODAY)
    private val dentistId = formOccurrenceId(dentist.id, TODAY)
    private val week = (0..6).map { TODAY.plus(it, DateTimeUnit.DAY) }

    /** The details that are off at first and show something here. */
    private val details =
        with(ViewSettingsDto()) {
            copy(
                next = next.copy(thenLine = true, movedMark = true),
                today = today.copy(dayLoad = true, movedMark = true),
                week = week.copy(busyTime = true, movedMark = true),
            )
        }

    /** Something of everything: Stow has moved "Ryd op", which has subtasks, and one task waits and one is over. */
    private val everything =
        with(HelperScreenFixtures.plan.withSteps(done = listOf("s1"))) {
            val over = HelperMoveReasonDto(HelperMoveReasonKind.DONE_BY_PASSED)
            copy(
                viewSettings = details,
                planSettings = SETTINGS,
                moves = moves.orEmpty().map { it.copy(actor = ActorDto.PLANNER) },
                waiting = listOf(HelperWaitingDto(call.id, TODAY, waitingSince = null, overrides = null)),
                expired = listOf(HelperExpiredDto(walk.id, TODAY, TODAY, over, overrides = null)),
            )
        }

    private fun onUserView(
        plan: HelperPlan = everything,
        view: AppViewDto? = null,
        phone: Boolean = false,
        test: ComposeUiTest.(HelperPage) -> Unit,
    ) = runComposeUiTest {
        val page = HelperPage(this, if (phone) HelperPage.PHONE else HelperPage.WIDE, shown(plan))
        page.now = at(hour = 9, minute = 30)
        page.open(HelperArea.USER_VIEW)
        view?.let { choose(HelperTags.view(it)) }
        test(page)
    }

    private fun HelperPlan.with(change: ViewSettingsDto.() -> ViewSettingsDto): HelperPlan {
        val changed = viewSettings.change()
        return copy(viewSettings = changed)
    }

    private fun ComposeUiTest.assertSays(
        tag: String,
        vararg parts: String,
    ) {
        val said = says(tag)
        parts.forEach { assertTrue(it in said, "$tag says \"$said\" and not \"$it\"") }
    }

    private fun ComposeUiTest.choices() = AppViewDto.entries.filter { isShown(HelperTags.view(it)) }

    // ---- The three views ---------------------------------------------------------

    @Test
    fun `AC-25 the area has the user's three views and opens on their start view`() =
        AppViewDto.entries.forEach { start ->
            onUserView(everything.with { copy(startView = start) }) {
                val names = listOf(Res.string.view_next, Res.string.view_today, Res.string.view_week).map { words(it) }
                assertEquals(names, AppViewDto.entries.map { says(HelperTags.view(it)).trim() })
                onNodeWithTag(HelperTags.view(start)).assertIsSelected()

                val shows = listOf(NextTags.TITLE, TodayTags.GROUP_ANY_TIME, WeekTags.dayHeading(TODAY))
                assertEquals(listOf(shows[start.ordinal]), shows.filter { isShown(it) }, "$start")
            }
        }

    @Test
    fun `AC-25 a view the user has hidden is not there and leaves when the user hides it`() =
        onUserView(everything.with { copy(startView = AppViewDto.TODAY) }, AppViewDto.WEEK) { page ->
            page.state = shown(everything.with { copy(startView = AppViewDto.TODAY, weekHidden = true) })
            waitForIdle()
            assertEquals(listOf(AppViewDto.NEXT, AppViewDto.TODAY), choices())
            onNodeWithTag(HelperTags.view(AppViewDto.TODAY)).assertIsSelected()
            assertTrue(isShown(TodayTags.row(tidyId)))

            page.state = shown(everything.with { copy(todayHidden = true, weekHidden = true) })
            waitForIdle()
            assertEquals(emptyList(), choices(), "there is nothing to choose between")
            assertTrue(isShown(NextTags.TITLE))
        }

    @Test
    fun `AC-25 AC-43 one line says in every view that private tasks are not shown`() =
        onUserView {
            AppViewDto.entries.forEach {
                choose(HelperTags.view(it))
                assertEquals("Private opgaver er ikke med her.", says(HelperTags.VIEW_ABOUT).trim(), "$it")
            }
            choose(WeekTags.dayHeading(TUESDAY))
            assertTrue(isShown(HelperTags.VIEW_ABOUT))
        }

    // ---- What they show ----------------------------------------------------------

    @Test
    fun `AC-25 Next shows the task with the user's details and follows the user's time`() =
        onUserView { page ->
            assertEquals(tidy.title, says(NextTags.TITLE).trim())
            assertSays(NextTags.THEN, shopping.title)
            assertTrue(isShown(NextTags.MOVED_MARK))

            page.now = at(hour = 10, minute = 30)
            waitForIdle()
            assertEquals(shopping.title, says(NextTags.TITLE).trim())

            page.state = shown(everything.copy(viewSettings = ViewSettingsDto()))
            waitForIdle()
            assertFalse(isShown(NextTags.THEN))

            page.now = at(hour = 23)
            page.state = shown(everything.copy(occurrences = emptyList()))
            waitForIdle()
            assertTrue(isShown(NextTags.NOTHING_LEFT))
        }

    @Test
    fun `AC-25 Today shows the groups with the server's load and Done can be unfolded`() =
        onUserView(view = AppViewDto.TODAY) {
            assertSays(TodayTags.row(eveningId), evening.title, "18:00")
            assertSays(TodayTags.row(tidyId), tidy.title, words(Res.string.moved_mark))
            assertSays(TodayTags.LOAD, words(LoadLevel.ROOM_LEFT.plainWords()))
            assertTrue(isShown(TodayTags.BUSY_ROW))

            assertSays(TodayTags.GROUP_DONE, words(Res.string.today_folded))
            assertFalse(isShown(TodayTags.row(laundryId)))
            choose(TodayTags.GROUP_DONE)
            assertSays(TodayTags.GROUP_DONE, words(Res.string.today_unfolded))
            assertSays(TodayTags.row(laundryId), laundry.title)
        }

    @Test
    fun `AC-25 slice 003 AC-25a the tasks whose time is over are in Tidligere which can be unfolded`() =
        onUserView(view = AppViewDto.TODAY) {
            assertSays(TodayTags.GROUP_EARLIER, "Tidligere (1)", words(Res.string.today_folded))
            assertFalse(isShown(TodayTags.row(medicineId)))
            choose(TodayTags.GROUP_EARLIER)
            assertSays(TodayTags.row(medicineId), medicine.title, "08:00")
        }

    @Test
    fun `AC-25 slice 003 AC-40 the user's view has no arrows to other days`() {
        val arrows = listOf(TodayTags.DAY_BEFORE, TodayTags.DAY_AFTER, TodayTags.BACK_TO_TODAY)
        onUserView(view = AppViewDto.TODAY) {
            assertTrue(isShown(TodayTags.GROUP_ANY_TIME))
            assertEquals(emptyList(), arrows.filter { isShown(it) })

            choose(HelperTags.view(AppViewDto.WEEK))
            choose(WeekTags.dayHeading(TUESDAY))
            assertEquals(emptyList(), arrows.filter { isShown(it) })
        }
    }

    @Test
    fun `AC-25 the calendar can be chosen when the user has it on`() =
        onUserView(view = AppViewDto.TODAY) { page ->
            choose(TodayTags.SHOW_CALENDAR)
            assertSays(TodayTags.calendarTask(eveningId), evening.title)
            assertSays(TodayTags.OPEN_STRIP, tidy.title)
            choose(TodayTags.SHOW_LIST)
            assertFalse(isShown(TodayTags.CALENDAR))

            choose(TodayTags.SHOW_CALENDAR)
            page.state = shown(everything.with { copy(calendarOn = false) })
            waitForIdle()
            assertFalse(isShown(TodayTags.SHOW_CALENDAR))
            assertTrue(isShown(TodayTags.row(tidyId)), "the list is there instead")
        }

    @Test
    fun `AC-25 Week shows seven days with the server's load and a day can be opened and closed`() =
        onUserView(view = AppViewDto.WEEK) {
            assertEquals(week, week.filter { isShown(WeekTags.dayHeading(it)) })
            assertSays(WeekTags.dayHeading(TUESDAY), words(LoadLevel.FULL.plainWords()))
            assertSays(WeekTags.dayHeading(THURSDAY), words(LoadLevel.OVER.plainWords()))
            assertSays(WeekTags.task(tidyId), tidy.title, words(Res.string.moved_mark))
            assertSays(WeekTags.task(dentistId), dentist.title)
            assertSays(WeekTags.WAITING_LINE, "1")
            assertSays(WeekTags.EXPIRED_LINE, "1")

            choose(WeekTags.dayHeading(TUESDAY))
            assertSays(WeekTags.DAY_TITLE, "Tirsdag")
            assertSays(TodayTags.LOAD, words(LoadLevel.FULL.plainWords()))
            assertSays(TodayTags.row(dentistId), dentist.title)
            assertFalse(isShown(TodayTags.row(tidyId)))

            choose(WeekTags.DAY_BACK)
            assertTrue(isShown(WeekTags.dayHeading(THURSDAY)))
        }

    @Test
    fun `AC-25 AC-47 the subtasks are shown with their ticks in Next and their number in Today and Week`() =
        onUserView {
            assertSays(SubtaskTags.tick("s1"), "Samle tøj", words(Res.string.subtask_state_done))
            assertSays(SubtaskTags.tick("s2"), "Tømme skraldespand", words(Res.string.subtask_state_not_done))
            listOf(AppViewDto.TODAY to TodayTags.row(tidyId), AppViewDto.WEEK to WeekTags.task(tidyId)).forEach {
                choose(HelperTags.view(it.first))
                assertSays(it.second, words(Res.string.subtask_progress, 1, 3))
            }
        }

    @Test
    fun `AC-19 AC-25 a task made private leaves every view at once also while its day is open`() {
        fun HelperPlan.without(task: HelperTaskDto) =
            copy(
                tasks = tasks - task,
                occurrences = occurrences.filter { it.taskId != task.id },
                moves = moves.orEmpty().filter { it.taskId != task.id },
            )
        val withDentist = HelperScreenFixtures.plan
        onUserView(withDentist, AppViewDto.WEEK) { page ->
            choose(WeekTags.dayHeading(TUESDAY))
            assertTrue(dentist.title in pageSays())
            page.state = shown(withDentist.without(dentist))
            waitForIdle()
            assertFalse(dentist.title in pageSays())
            AppViewDto.entries.forEach {
                choose(HelperTags.view(it))
                assertFalse(dentist.title in pageSays(), "$it")
            }
        }
    }

    // ---- Read only ---------------------------------------------------------------

    /** What can be pressed in the area, without the frame around it. */
    private fun ComposeUiTest.pressable(): Set<String?> {
        val frame = HelperArea.entries.map { HelperTags.area(it) } + HelperTags.SIGN_OUT
        val nodes = onAllNodes(hasClickAction()).fetchSemanticsNodes()
        return nodes.map { it.config.getOrNull(SemanticsProperties.TestTag) }.toSet() - frame.toSet()
    }

    @Test
    fun `AC-25 only what shows something else can be pressed`() {
        val views =
            AppViewDto.entries.map { HelperTags.view(it) } + ViewLayout.entries.map { HelperTags.layout(it) }
        val listOrCalendar = listOf(TodayTags.SHOW_LIST, TodayTags.SHOW_CALENDAR)
        // The medicine at 8:00 is in "Tidligere" (slice 003 AC-25a).
        val today = listOrCalendar + TodayTags.GROUP_EARLIER + TodayTags.GROUP_DONE
        val looks =
            mapOf(
                listOf(HelperTags.view(AppViewDto.NEXT)) to emptyList(),
                listOf(HelperTags.view(AppViewDto.TODAY)) to today,
                listOf(HelperTags.view(AppViewDto.TODAY), TodayTags.GROUP_DONE) to today,
                listOf(HelperTags.view(AppViewDto.TODAY), TodayTags.SHOW_CALENDAR) to listOrCalendar,
                listOf(HelperTags.view(AppViewDto.WEEK)) to week.map { WeekTags.dayHeading(it) },
                listOf(HelperTags.view(AppViewDto.WEEK), WeekTags.dayHeading(TUESDAY)) to
                    listOrCalendar + WeekTags.DAY_BACK,
            )
        looks.forEach { (steps, expected) ->
            onUserView {
                steps.forEach { choose(it) }
                assertEquals((views + expected).toSet(), pressable(), "after $steps")

                // Such as "Udsæt" on a row of Today and "Flyt til …" on one of Week.
                val withActions = SemanticsMatcher.keyIsDefined(SemanticsActions.CustomActions)
                assertEquals(0, onAllNodes(withActions, useUnmergedTree = true).fetchSemanticsNodes().size, "$steps")
            }
        }
    }

    @Test
    fun `AC-25 AC-49 the tasks of Today and Week are on cards without a tick or Move`() =
        onUserView(view = AppViewDto.TODAY, phone = true) {
            fun assertOnlyLooksLikeCards(
                cards: List<String>,
                buttons: List<String>,
            ) {
                onNodeWithTag(cards.last()).performScrollTo()
                // Within the edge of the frame around the user's screen (AC-25a).
                assertOnCards(cards) { Offset(node(HelperTags.VIEW_FRAME).boundsInRoot.left + 4f, it.center.y) }
                val shown = buttons.filter { onAllNodes(hasTestTag(it), true).fetchSemanticsNodes().isNotEmpty() }
                assertEquals(emptyList(), shown)
            }
            val today = listOf(shoppingId, eveningId)
            assertOnlyLooksLikeCards(
                today.map { TodayTags.row(it) },
                (today + tidyId).flatMap { listOf(TodayTags.tick(it), TodayTags.moveButton(it)) },
            )

            choose(HelperTags.view(AppViewDto.WEEK))
            assertOnlyLooksLikeCards(
                today.map { WeekTags.task(it) },
                (today + tidyId).flatMap { listOf(WeekTags.tick(it), WeekTags.moveButton(it)) },
            )
        }

    @Test
    fun `AC-25 a swipe or a drag of a task does nothing`() =
        onUserView(view = AppViewDto.TODAY) { page ->
            fun assertNothingComesOf(gesture: () -> Unit) {
                val before = pageSays()
                gesture()
                waitForIdle()
                assertEquals(before, pageSays())
            }
            onNodeWithTag(TodayTags.row(tidyId)).performScrollTo()
            assertNothingComesOf { onNodeWithTag(TodayTags.row(tidyId)).performTouchInput { swipeLeft() } }

            choose(HelperTags.view(AppViewDto.WEEK))
            val task = onNodeWithTag(WeekTags.task(tidyId)).performScrollTo()
            assertNothingComesOf { task.performTouchInput { longClick() } }
            assertNothingComesOf {
                task.performTouchInput {
                    down(center)
                    advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100)
                    repeat(10) { moveBy(Offset(0f, 20f)) }
                    up()
                }
            }
            assertEquals(emptyList(), page.sent)
        }

    @Test
    fun `AC-25 AC-44 on a phone the whole of each view can be scrolled to`() =
        onUserView(phone = true) {
            val lowest =
                listOf(
                    HelperTags.view(AppViewDto.NEXT) to NextTags.THEN,
                    HelperTags.view(AppViewDto.TODAY) to TodayTags.GROUP_DONE,
                    TodayTags.SHOW_CALENDAR to TodayTags.calendarTask(eveningId),
                    HelperTags.view(AppViewDto.WEEK) to WeekTags.EXPIRED_LINE,
                )
            lowest.forEach { (step, last) ->
                choose(step)
                onNodeWithTag(last).performScrollTo().assertIsDisplayed()
            }
        }
}
