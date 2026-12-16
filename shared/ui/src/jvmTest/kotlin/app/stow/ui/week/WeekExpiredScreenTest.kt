package app.stow.ui.week

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import app.stow.api.Action
import app.stow.client.views.ExpiredEntry
import app.stow.client.views.ExpiredFilter
import app.stow.client.views.ExpiredReason
import app.stow.client.views.ExpiredReasonKind
import app.stow.client.views.MoveReasonKey
import app.stow.client.views.MoveWhy
import app.stow.client.views.MovedMark
import app.stow.client.views.TodayRow
import app.stow.client.views.Week
import app.stow.client.views.WeekDay
import app.stow.domain.Priority
import app.stow.domain.TaskType
import app.stow.planner.LoadLevel
import app.stow.ui.next.NextFixtures.TODAY
import app.stow.ui.resources.Res
import app.stow.ui.resources.expired_close
import app.stow.ui.resources.expired_date
import app.stow.ui.resources.expired_done_by_passed
import app.stow.ui.resources.expired_filter_done_by_passed
import app.stow.ui.resources.expired_filter_last_week
import app.stow.ui.resources.expired_filter_near_next_repeat
import app.stow.ui.resources.expired_filter_next_repeat_arrived
import app.stow.ui.resources.expired_near_next_repeat
import app.stow.ui.resources.expired_next_repeat_arrived
import app.stow.ui.resources.expired_none_match
import app.stow.ui.resources.expired_replan
import app.stow.ui.resources.move_automatic
import app.stow.ui.resources.move_made_room_for
import app.stow.ui.resources.moved_close
import app.stow.ui.resources.moved_from
import app.stow.ui.resources.moved_mark
import app.stow.ui.resources.priority_high
import app.stow.ui.resources.priority_low
import app.stow.ui.resources.priority_normal
import app.stow.ui.resources.task_type_appointment
import app.stow.ui.resources.task_type_birthday
import app.stow.ui.resources.task_type_daily_care
import app.stow.ui.resources.task_type_household
import app.stow.ui.resources.task_type_other
import app.stow.ui.resources.undo
import app.stow.ui.resources.waiting_let_go
import app.stow.ui.resources.week_expired
import app.stow.ui.screenReaderLabel
import app.stow.ui.shownText
import app.stow.ui.week.WeekUiFixtures.FRIDAY
import app.stow.ui.week.WeekUiFixtures.WEDNESDAY
import app.stow.ui.week.WeekUiFixtures.day
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getPluralString
import org.jetbrains.compose.resources.getString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * T-24 the Week view's Expired line and list with filters, and the moved mark (spec 003 AC-33, AC-34), as
 * Compose UI tests on the JVM target (CI only). The screen is stateless: it shows a `WeekState` (see
 * [WeekExpiredFlowTest]) and reports taps to `WeekActions`.
 *
 * The week is Tuesday 15 to Monday 21 December 2026. On the expired list: the tax return (Household, High)
 * expired on Sunday 13 December; hoovering (Household, Normal) cancelled on Thursday 10 December as the next
 * one, on Monday 14 December, was near; watering plants (Daily care, Low) cancelled on Sunday 6 December
 * because the next repeat arrived. Windows was moved by the planner from Wednesday to Friday.
 *
 * API added (names chosen here), package `app.stow.ui.week`:
 * - `WeekActions` also extends `ExpiredActions { fun openExpired(); fun closeExpired();
 *    fun filterExpired(filter: ExpiredFilter); fun replan(entry: ExpiredEntry) }` and
 *   `MarkActions { fun openMark(occurrenceId: String); fun closeMark(); fun undoMove() }`.
 * - `WeekTags`: `EXPIRED_LINE`, `EXPIRED_LIST`, `EXPIRED_CLOSE`, `EXPIRED_NONE` (the words shown when no entry
 *   matches the filter), `fun expired(occurrenceId)` (an entry's title, reason and date, one merged node),
 *   `fun replan(occurrenceId)`, `fun filterType(type: TaskType)`, `fun filterPriority(priority: Priority)`,
 *   `fun filterReason(kind: ExpiredReasonKind)`, `FILTER_LAST_WEEK`, `fun movedMark(occurrenceId)` (the
 *   mark on a task in its day's row, an icon with a screen reader label), `MARK_SHEET` (from where and why),
 *   `MARK_UNDO`, `MARK_CLOSE`.
 * - A filter chip reports the whole new filter: the current one with its value added, or taken out when it
 *   was already in. "Sidste 7 dage" sets `from` to today minus 6 days (today and the 6 days before; today
 *   is the week's first day) and `to` to null, and takes it out again when it is on.
 *
 * Danish strings (chosen here unless they exist): plurals `week_expired` ("Udløbet (%1$d)"); the reasons
 * `expired_done_by_passed`, `expired_near_next_repeat`, `expired_next_repeat_arrived` (exist; the next date as
 * day/month such as "14/12"); `expired_date` ("Den %1$s", the entry's date as day/month); `expired_replan`
 * ("Planlæg igen"); `expired_close` ("Luk"); `expired_none_match` ("Ingen opgaver passer til det valgte.");
 * type chips `task_type_daily_care` ("Daglig omsorg"), `task_type_appointment` ("Aftale"),
 * `task_type_household` ("Husarbejde"), `task_type_birthday` ("Fødselsdag"), `task_type_other` ("Andet");
 * priority chips `priority_low` ("Lav"), `priority_normal` ("Normal"), `priority_high` ("Høj"); reason chips
 * `expired_filter_done_by_passed` ("Senest-dato passeret"), `expired_filter_near_next_repeat` ("Aflyst, næste
 * gang var tæt på"), `expired_filter_next_repeat_arrived` ("Aflyst, næste gang kom"); the date chip
 * `expired_filter_last_week` ("Sidste 7 dage"); the mark's label `moved_mark` ("Flyttet af Stow"); in the
 * mark's sheet `moved_from` ("Flyttet hertil fra %1$s", the day as day/month), the reason with
 * `MoveReasonKey.plainWords()` (exists; the task room was made for as `%1$s`, the next date as `%2$s`),
 * `undo` (exists) and `moved_close` ("Luk").
 *
 * Not pinned here (spec question): whether a cancelled entry offers "Planlæg igen", as the server refuses
 * `ReplanExpired` for anything but an Expired occurrence.
 */
@OptIn(ExperimentalTestApi::class)
class WeekExpiredScreenTest {
    private val recorder = RecordingWeekActions()
    private val taps: List<String> get() = recorder.taps

    private fun text(
        resource: StringResource,
        vararg args: Any,
    ): String = runBlocking { getString(resource, *args) }

    private fun daysAgo(days: Int): LocalDate = TODAY.minus(days, DateTimeUnit.DAY)

    @Suppress("LongParameterList") // one parameter per entry field the tests vary
    private fun entry(
        name: String,
        title: String,
        type: TaskType,
        priority: Priority,
        reason: ExpiredReason,
        date: LocalDate,
    ) = ExpiredEntry("occ-$name", "task-$name", date, title, type, priority, reason, date)

    private val tax =
        entry("tax", "Selvangivelse", TaskType.HOUSEHOLD, Priority.HIGH, ExpiredReason.DoneByPassed, daysAgo(2))
    private val hoover =
        entry(
            "hoover",
            "Støvsug",
            TaskType.HOUSEHOLD,
            Priority.NORMAL,
            ExpiredReason.NearNextRepeat(daysAgo(1)),
            daysAgo(5),
        )
    private val plants =
        entry(
            "plants",
            "Vand planter",
            TaskType.DAILY_CARE,
            Priority.LOW,
            ExpiredReason.NextRepeatArrived,
            daysAgo(9),
        )
    private val expiredList = listOf(tax, hoover, plants)

    private fun row(
        name: String,
        title: String,
        repeatDate: LocalDate,
        date: LocalDate,
    ) = TodayRow("occ-$name", "task-$name", repeatDate, date, null, title, 2, 30, null, Priority.NORMAL, false)

    private val windows = row("windows", "Pudse vinduer", WEDNESDAY, FRIDAY)
    private val laundry = row("laundry", "Vasketøj", TODAY, TODAY)

    private val windowsMark =
        MovedMark(7, WEDNESDAY, null, MoveWhy(MoveReasonKey.AUTOMATIC), Action.UndoMoves("", listOf(7L)))

    private fun week(
        waitingCount: Int = 2,
        expiredCount: Int = 3,
    ): Week {
        val days =
            (0..6).map { offset ->
                val date = day(offset)
                val rows =
                    when (date) {
                        TODAY -> listOf(laundry)
                        FRIDAY -> listOf(windows)
                        else -> emptyList()
                    }
                WeekDay(date, date.dayOfWeek, rows.size, LoadLevel.ROOM_LEFT, emptyList(), rows)
            }
        return Week(days, waitingCount, expiredCount)
    }

    private fun openList(filter: ExpiredFilter = ExpiredFilter()): WeekState =
        WeekState(week(), expiredOpen = true, expired = expiredList, expiredFilter = filter)

    private fun ComposeUiTest.show(state: WeekState = WeekState(week())) {
        setContent { WeekScreen(state, recorder) }
    }

    // AC-33 the Expired line

    @Test
    fun `AC-33 the Expired line shows the count and opens the list`() =
        runComposeUiTest {
            show()

            val line = runBlocking { getPluralString(Res.plurals.week_expired, 3, 3) }
            assertEquals(line, onNodeWithTag(WeekTags.EXPIRED_LINE).shownText())
            onNodeWithTag(WeekTags.EXPIRED_LINE).performClick()

            assertEquals(listOf("open expired"), taps)
        }

    @Test
    fun `AC-33 the Expired line is hidden when the list is empty`() =
        runComposeUiTest {
            show(WeekState(week(expiredCount = 0)))

            onNodeWithTag(WeekTags.EXPIRED_LINE).assertDoesNotExist()
        }

    @Test
    fun `AC-33 the Expired line sits below the Waiting line`() =
        runComposeUiTest {
            show()

            val waiting = onNodeWithTag(WeekTags.WAITING_LINE).fetchSemanticsNode().boundsInRoot
            val expired = onNodeWithTag(WeekTags.EXPIRED_LINE).fetchSemanticsNode().boundsInRoot
            assertTrue(expired.top >= waiting.bottom, "the Expired line ($expired) is below Waiting ($waiting)")
        }

    @Test
    fun `AC-33 the Expired line shows also when nothing waits`() =
        runComposeUiTest {
            show(WeekState(week(waitingCount = 0)))

            onNodeWithTag(WeekTags.WAITING_LINE).assertDoesNotExist()
            onNodeWithTag(WeekTags.EXPIRED_LINE).assertExists()
        }

    @Test
    fun `AC-33 the Expired line sits below the days when nothing waits`() =
        runComposeUiTest {
            show(WeekState(week(waitingCount = 0)))

            val lastDay = onNodeWithTag(WeekTags.day(day(6))).fetchSemanticsNode().boundsInRoot
            val line = onNodeWithTag(WeekTags.EXPIRED_LINE).fetchSemanticsNode().boundsInRoot
            assertTrue(line.top >= lastDay.bottom, "the line ($line) is below the last day ($lastDay)")
        }

    // AC-33 the expired list

    @Test
    fun `AC-33 the expired list is closed until it is opened`() =
        runComposeUiTest {
            show(WeekState(week(), expired = expiredList))

            onNodeWithTag(WeekTags.EXPIRED_LIST).assertDoesNotExist()
        }

    @Test
    fun `AC-33 an entry shows Done by passed and its date`() =
        runComposeUiTest {
            show(openList())

            val shown = onNodeWithTag(WeekTags.expired(tax.occurrenceId)).shownText()
            assertTrue("Selvangivelse" in shown, shown)
            assertTrue(text(Res.string.expired_done_by_passed) in shown, shown)
            assertTrue(text(Res.string.expired_date, "13/12") in shown, shown)
        }

    @Test
    fun `AC-33 an entry cancelled as the next one was near says the day of the next one`() =
        runComposeUiTest {
            show(openList())

            val shown = onNodeWithTag(WeekTags.expired(hoover.occurrenceId)).shownText()
            assertTrue("Støvsug" in shown, shown)
            assertTrue(text(Res.string.expired_near_next_repeat, "14/12") in shown, shown)
            assertTrue(text(Res.string.expired_date, "10/12") in shown, shown)
        }

    @Test
    fun `AC-33 an entry cancelled because the next repeat arrived says so`() =
        runComposeUiTest {
            show(openList())

            val shown = onNodeWithTag(WeekTags.expired(plants.occurrenceId)).shownText()
            assertTrue(text(Res.string.expired_next_repeat_arrived) in shown, shown)
            assertTrue(text(Res.string.expired_date, "6/12") in shown, shown)
        }

    @Test
    fun `AC-33 the entries show in the order given newest first`() =
        runComposeUiTest {
            show(openList())

            val tops = expiredList.map { onNodeWithTag(WeekTags.expired(it.occurrenceId)).fetchSemanticsNode() }
            val order = tops.map { it.boundsInRoot.top }
            assertEquals(order.sorted(), order)
        }

    @Test
    fun `AC-33 the re-plan button re-plans an expired task by hand`() =
        runComposeUiTest {
            show(openList())

            val button = onNodeWithTag(WeekTags.replan(tax.occurrenceId))
            assertEquals(text(Res.string.expired_replan), button.shownText())
            onNodeWithTag(WeekTags.replan(tax.occurrenceId)).performClick()

            assertEquals(listOf("replan ${tax.occurrenceId}"), taps)
        }

    @Test
    fun `AC-33 the expired list has no Let it go`() =
        runComposeUiTest {
            show(openList())

            onNodeWithText(text(Res.string.waiting_let_go)).assertDoesNotExist()
            expiredList.forEach { onNodeWithTag(WeekTags.letGo(it.occurrenceId)).assertDoesNotExist() }
        }

    @Test
    fun `AC-33 the expired list can be closed`() =
        runComposeUiTest {
            show(openList())

            assertEquals(text(Res.string.expired_close), onNodeWithTag(WeekTags.EXPIRED_CLOSE).shownText())
            onNodeWithTag(WeekTags.EXPIRED_CLOSE).performClick()

            assertEquals(listOf("close expired"), taps)
        }

    @Test
    fun `AC-33 says so when no entry matches the filter`() =
        runComposeUiTest {
            val filter = ExpiredFilter(types = setOf(TaskType.BIRTHDAY))
            show(WeekState(week(), expiredOpen = true, expired = emptyList(), expiredFilter = filter))

            assertEquals(text(Res.string.expired_none_match), onNodeWithTag(WeekTags.EXPIRED_NONE).shownText())
        }

    @Test
    fun `AC-33 the no-match words do not show while entries match`() =
        runComposeUiTest {
            show(openList())

            onNodeWithTag(WeekTags.EXPIRED_NONE).assertDoesNotExist()
        }

    // AC-33 filters

    @Test
    fun `AC-33 there is a type filter for every task type in plain words`() =
        runComposeUiTest {
            show(openList())

            val words =
                mapOf(
                    TaskType.DAILY_CARE to Res.string.task_type_daily_care,
                    TaskType.APPOINTMENT to Res.string.task_type_appointment,
                    TaskType.HOUSEHOLD to Res.string.task_type_household,
                    TaskType.BIRTHDAY to Res.string.task_type_birthday,
                    TaskType.OTHER to Res.string.task_type_other,
                )
            assertEquals(TaskType.entries.toSet(), words.keys)
            words.forEach { (type, resource) ->
                assertEquals(text(resource), onNodeWithTag(WeekTags.filterType(type)).shownText())
            }
        }

    @Test
    fun `AC-33 there is a priority filter for every priority in plain words`() =
        runComposeUiTest {
            show(openList())

            val words =
                mapOf(
                    Priority.LOW to Res.string.priority_low,
                    Priority.NORMAL to Res.string.priority_normal,
                    Priority.HIGH to Res.string.priority_high,
                )
            words.forEach { (priority, resource) ->
                assertEquals(text(resource), onNodeWithTag(WeekTags.filterPriority(priority)).shownText())
            }
        }

    @Test
    fun `AC-33 there is a reason filter for every reason in plain words`() =
        runComposeUiTest {
            show(openList())

            val words =
                mapOf(
                    ExpiredReasonKind.DONE_BY_PASSED to Res.string.expired_filter_done_by_passed,
                    ExpiredReasonKind.NEAR_NEXT_REPEAT to Res.string.expired_filter_near_next_repeat,
                    ExpiredReasonKind.NEXT_REPEAT_ARRIVED to Res.string.expired_filter_next_repeat_arrived,
                )
            words.forEach { (kind, resource) ->
                assertEquals(text(resource), onNodeWithTag(WeekTags.filterReason(kind)).shownText())
            }
        }

    @Test
    fun `AC-33 tapping a type adds it to the filter`() =
        runComposeUiTest {
            show(openList())

            onNodeWithTag(WeekTags.filterType(TaskType.DAILY_CARE)).performClick()

            assertEquals(listOf(ExpiredFilter(types = setOf(TaskType.DAILY_CARE))), recorder.filters)
        }

    @Test
    fun `AC-33 tapping a chosen type takes it out of the filter`() =
        runComposeUiTest {
            val chosen = ExpiredFilter(types = setOf(TaskType.DAILY_CARE, TaskType.HOUSEHOLD))
            show(openList(chosen))

            onNodeWithTag(WeekTags.filterType(TaskType.DAILY_CARE)).performClick()

            assertEquals(listOf(ExpiredFilter(types = setOf(TaskType.HOUSEHOLD))), recorder.filters)
        }

    @Test
    fun `AC-33 tapping a priority adds it and keeps the rest of the filter`() =
        runComposeUiTest {
            show(openList(ExpiredFilter(types = setOf(TaskType.HOUSEHOLD))))

            onNodeWithTag(WeekTags.filterPriority(Priority.HIGH)).performClick()

            val expected = ExpiredFilter(types = setOf(TaskType.HOUSEHOLD), priorities = setOf(Priority.HIGH))
            assertEquals(listOf(expected), recorder.filters)
        }

    @Test
    fun `AC-33 tapping a reason adds it to the filter`() =
        runComposeUiTest {
            show(openList())

            onNodeWithTag(WeekTags.filterReason(ExpiredReasonKind.NEAR_NEXT_REPEAT)).performClick()

            assertEquals(listOf(ExpiredFilter(reasons = setOf(ExpiredReasonKind.NEAR_NEXT_REPEAT))), recorder.filters)
        }

    @Test
    fun `AC-33 the date filter keeps today and the 6 days before`() =
        runComposeUiTest {
            show(openList())

            val chip = onNodeWithTag(WeekTags.FILTER_LAST_WEEK)
            assertEquals(text(Res.string.expired_filter_last_week), chip.shownText())
            onNodeWithTag(WeekTags.FILTER_LAST_WEEK).performClick()

            assertEquals(listOf(ExpiredFilter(from = daysAgo(6))), recorder.filters)
        }

    @Test
    fun `AC-33 tapping the date filter again takes it out`() =
        runComposeUiTest {
            show(openList(ExpiredFilter(priorities = setOf(Priority.LOW), from = daysAgo(6))))

            onNodeWithTag(WeekTags.FILTER_LAST_WEEK).performClick()

            assertEquals(listOf(ExpiredFilter(priorities = setOf(Priority.LOW))), recorder.filters)
        }

    // AC-34 the moved mark

    @Test
    fun `AC-34 a task the planner moved carries a mark with a screen reader label`() =
        runComposeUiTest {
            show(WeekState(week(), marks = mapOf(windows.occurrenceId to windowsMark)))

            val mark = onNodeWithTag(WeekTags.movedMark(windows.occurrenceId), useUnmergedTree = true)
            assertEquals(text(Res.string.moved_mark), mark.screenReaderLabel())
        }

    @Test
    fun `AC-34 a task without a mark carries none`() =
        runComposeUiTest {
            show(WeekState(week(), marks = mapOf(windows.occurrenceId to windowsMark)))

            onNodeWithTag(WeekTags.movedMark(laundry.occurrenceId), useUnmergedTree = true).assertDoesNotExist()
        }

    @Test
    fun `AC-34 no mark shows while the state has no marks`() =
        runComposeUiTest {
            show(WeekState(week()))

            onNodeWithTag(WeekTags.movedMark(windows.occurrenceId), useUnmergedTree = true).assertDoesNotExist()
        }

    @Test
    fun `AC-34 tapping the mark reports it`() =
        runComposeUiTest {
            show(WeekState(week(), marks = mapOf(windows.occurrenceId to windowsMark)))

            onNodeWithTag(WeekTags.movedMark(windows.occurrenceId), useUnmergedTree = true).performClick()

            assertEquals(listOf("open mark ${windows.occurrenceId}"), taps)
        }

    @Test
    fun `AC-34 the open mark shows where the task came from and why`() =
        runComposeUiTest {
            show(WeekState(week(), marks = mapOf(windows.occurrenceId to windowsMark), openMark = windowsMark))

            val shown = onNodeWithTag(WeekTags.MARK_SHEET).shownText()
            assertTrue(text(Res.string.moved_from, "16/12") in shown, shown)
            assertTrue(text(Res.string.move_automatic) in shown, shown)
        }

    @Test
    fun `AC-34 the open mark names the task room was made for`() =
        runComposeUiTest {
            val why = MoveWhy(MoveReasonKey.MADE_ROOM_FOR, madeRoomFor = "Tandlæge")
            show(WeekState(week(), openMark = windowsMark.copy(why = why)))

            val shown = onNodeWithTag(WeekTags.MARK_SHEET).shownText()
            assertTrue(text(Res.string.move_made_room_for, "Tandlæge", "") in shown, shown)
        }

    @Test
    fun `AC-34 the open mark offers Undo`() =
        runComposeUiTest {
            show(WeekState(week(), openMark = windowsMark))

            assertEquals(text(Res.string.undo), onNodeWithTag(WeekTags.MARK_UNDO).shownText())
            onNodeWithTag(WeekTags.MARK_UNDO).performClick()

            assertEquals(listOf("undo move"), taps)
        }

    @Test
    fun `AC-34 the open mark can be closed without Undo`() =
        runComposeUiTest {
            show(WeekState(week(), openMark = windowsMark))

            assertEquals(text(Res.string.moved_close), onNodeWithTag(WeekTags.MARK_CLOSE).shownText())
            onNodeWithTag(WeekTags.MARK_CLOSE).performClick()

            assertEquals(listOf("close mark"), taps)
        }

    @Test
    fun `AC-34 no mark sheet shows until a mark is tapped`() =
        runComposeUiTest {
            show(WeekState(week(), marks = mapOf(windows.occurrenceId to windowsMark)))

            onNodeWithTag(WeekTags.MARK_SHEET).assertDoesNotExist()
        }
}
