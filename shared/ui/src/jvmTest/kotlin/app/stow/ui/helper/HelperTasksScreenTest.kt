package app.stow.ui.helper

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.runComposeUiTest
import app.stow.api.RepeatRuleDto
import app.stow.api.helper.HelperExpiredDto
import app.stow.api.helper.HelperMoveReasonDto
import app.stow.api.helper.HelperMoveReasonKind
import app.stow.api.helper.HelperOccurrenceDto
import app.stow.api.helper.HelperPlan
import app.stow.api.helper.HelperTaskDto
import app.stow.api.helper.HelperWaitingDto
import app.stow.client.helper.HelperArea
import app.stow.client.helper.HelperTaskList
import app.stow.domain.OccurrenceStatus
import app.stow.domain.Priority
import app.stow.domain.TaskType
import app.stow.ui.helper.HelperScreenFixtures.THURSDAY
import app.stow.ui.helper.HelperScreenFixtures.TODAY
import app.stow.ui.helper.HelperScreenFixtures.TUESDAY
import app.stow.ui.helper.HelperScreenFixtures.shown
import app.stow.ui.resources.Res
import app.stow.ui.resources.day_thursday
import app.stow.ui.resources.expired_done_by_passed
import app.stow.ui.resources.expired_near_next_repeat
import app.stow.ui.resources.expired_none_match
import app.stow.ui.resources.helper_filter_clear
import app.stow.ui.resources.helper_points
import app.stow.ui.resources.helper_status_planned
import app.stow.ui.resources.helper_tasks_all
import app.stow.ui.resources.helper_tasks_expired
import app.stow.ui.resources.helper_tasks_waiting
import app.stow.ui.resources.helper_waits
import app.stow.ui.resources.next_anchored
import app.stow.ui.resources.priority_high
import app.stow.ui.resources.task_form_repeat_daily
import app.stow.ui.resources.task_type_appointment
import app.stow.ui.resources.waiting_since
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Slice 005 T-13, first part: the lists of the Tasks area, at 09:00 on Monday 14 December. What is in them is in
 * `HelperTasksViewTest`; adding, editing and deleting are in [HelperTaskFormScreenTest].
 *
 * API: `enum HelperTaskList { ALL, WAITING, EXPIRED }` in `app.stow.client.helper`. [HelperTags] gains
 * `taskList(list)`, `filterType(type)`, `filterPriority(priority)`, `FILTER_CLEAR`, `TASKS_NONE` (the line of an
 * empty list), and the rows `listed(taskId)`, `waiting(taskId, repeatDate)` and `expired(taskId, repeatDate)`.
 *
 * Danish strings for the owner to read: `helper_tasks_all` ("Alle"), `helper_tasks_waiting` ("Venteliste (%1$d)"),
 * `helper_tasks_expired` ("Udløbne (%1$d)"), `helper_waits` ("Venter på plads"), `helper_filter_clear` ("Vis alle
 * igen"). Other tested words are the phone's or Plan's. An empty list without a filter needs its own line.
 *
 * Readings: one list shows at a time, as in the preview, with the number of all in it. The filter is the phone's,
 * several choices at once, and holds in all lists; its clear button is there only while it is on.
 */
@OptIn(ExperimentalTestApi::class)
class HelperTasksScreenTest {
    private val fixtures = HelperScreenFixtures
    private val medicine = fixtures.medicine.copy(repeat = RepeatRuleDto.Daily)
    private val laundry = fixtures.laundry.copy(repeat = RepeatRuleDto.Weekdays(listOf(THURSDAY.dayOfWeek)))
    private val dentist = fixtures.dentist.copy(anchored = true, priority = Priority.HIGH)
    private val photos = fixtures.call.copy(id = "photos", title = "Sortér fotos", note = "Kassen i skabet")
    private val form = fixtures.tidy.copy(id = "form", title = "Boligskema", priority = Priority.LOW)
    private val yearly = fixtures.walk.copy(id = "yearly", title = "Synstjek", repeat = RepeatRuleDto.Yearly)
    private val expiredOn = LocalDate(2026, 12, 11)

    private val plan =
        fixtures.plan.copy(
            tasks = listOf(medicine, laundry, dentist, photos, form, yearly),
            occurrences = listOf(on(TODAY, medicine), on(THURSDAY, laundry), on(TUESDAY, dentist)),
            waiting = listOf(HelperWaitingDto("photos", TODAY, LocalDateTime(2026, 12, 12, 22, 0), null)),
            moves = emptyList(),
            expired =
                listOf(
                    form to HelperMoveReasonDto(HelperMoveReasonKind.DONE_BY_PASSED),
                    yearly to HelperMoveReasonDto(HelperMoveReasonKind.NEAR_NEXT_REPEAT, LocalDate(2026, 12, 30)),
                ).map { (task, reason) -> HelperExpiredDto(task.id, expiredOn, expiredOn, reason, null) },
        )

    private fun on(
        date: LocalDate,
        task: HelperTaskDto,
        repeatDate: LocalDate = date,
    ) = HelperOccurrenceDto(task.id, repeatDate, date, task.time, OccurrenceStatus.PLANNED, false, false, null)

    private fun onTasks(
        plan: HelperPlan = this.plan,
        test: ComposeUiTest.(HelperPage) -> Unit,
    ) = listOf(HelperPage.PHONE, HelperPage.WIDE).forEach { size ->
        runComposeUiTest { test(HelperPage(this, size, shown(plan)).open(HelperArea.TASKS)) }
    }

    private fun ComposeUiTest.assertSays(
        tag: String,
        vararg expected: String,
    ) = says(tag).let { said -> expected.forEach { assertTrue(it in said, "\"$it\" is not in: $said") } }

    private fun ComposeUiTest.show(list: HelperTaskList) = choose(HelperTags.taskList(list))

    private fun ComposeUiTest.press(
        tag: String,
        key: Key,
    ) {
        onNodeWithTag(tag).performKeyInput { pressKey(key) }
        waitForIdle()
    }

    @Test
    fun `AC-27 all shared tasks are listed with repeat day type priority and energy in words`() =
        onTasks {
            onNodeWithTag(HelperTags.taskList(HelperTaskList.ALL)).assertIsSelected()
            assertSays(HelperTags.taskList(HelperTaskList.ALL), words(Res.string.helper_tasks_all))

            val anchored = words(Res.string.next_anchored)
            assertSays(HelperTags.listed("medicine"), "Medicin", words(Res.string.task_form_repeat_daily), anchored)
            assertSays(HelperTags.listed("laundry"), words(Res.string.day_thursday), "17/12")
            assertFalse(anchored in says(HelperTags.listed("laundry")))
            val dentistSays =
                arrayOf(
                    words(Res.string.task_type_appointment),
                    words(Res.string.priority_high),
                    words(Res.string.helper_points, dentist.energy),
                )
            assertSays(HelperTags.listed("dentist"), "Tandlæge", "15/12", anchored, *dentistSays)
            assertSays(HelperTags.listed("photos"), words(Res.string.helper_waits))
            assertFalse(isShown(HelperTags.listed("form")), "an expired task is only on its own list")
        }

    @Test
    fun `AC-27 the waiting and expired lists say since when and why`() =
        onTasks {
            assertSays(HelperTags.taskList(HelperTaskList.WAITING), words(Res.string.helper_tasks_waiting, 1))
            assertSays(HelperTags.taskList(HelperTaskList.EXPIRED), words(Res.string.helper_tasks_expired, 2))

            show(HelperTaskList.WAITING)
            val photosRow = HelperTags.waiting("photos", TODAY)
            assertSays(photosRow, "Sortér fotos", words(Res.string.waiting_since, "12/12"))
            assertFalse(isShown(HelperTags.listed("medicine")))

            show(HelperTaskList.EXPIRED)
            val formRow = HelperTags.expired("form", expiredOn)
            assertSays(formRow, "Boligskema", words(Res.string.expired_done_by_passed), "11/12")
            val nearNext = words(Res.string.expired_near_next_repeat, "30/12")
            assertSays(HelperTags.expired("yearly", expiredOn), nearNext)
        }

    @Test
    fun `AC-20 without the permission there is no waiting list and losing it leads back to all tasks`() =
        onTasks { page ->
            show(HelperTaskList.WAITING)
            page.state = shown(plan.copy(waiting = null, moves = null))
            waitForIdle()

            onNodeWithTag(HelperTags.taskList(HelperTaskList.ALL)).assertIsSelected()
            assertFalse(isShown(HelperTags.taskList(HelperTaskList.WAITING)))
            assertFalse("Sortér fotos" in pageSays())
            show(HelperTaskList.EXPIRED)
            assertTrue(isShown(HelperTags.expired("form", expiredOn)))
        }

    @Test
    fun `AC-27 a filter without a match says so calmly and can be cleared with the keyboard`() =
        onTasks {
            assertFalse(isShown(HelperTags.FILTER_CLEAR))
            val appointment = HelperTags.filterType(TaskType.APPOINTMENT)
            choose(appointment)
            onNodeWithTag(appointment).assertIsSelected()
            assertTrue(isShown(HelperTags.listed("dentist")))
            assertFalse(isShown(HelperTags.listed("medicine")))

            val low = HelperTags.filterPriority(Priority.LOW)
            onNodeWithTag(low).performScrollTo().requestFocus()
            press(low, Key.Enter)
            assertEquals(words(Res.string.expired_none_match), says(HelperTags.TASKS_NONE).trim())
            show(HelperTaskList.EXPIRED)
            assertTrue(isShown(HelperTags.TASKS_NONE), "the filter holds in the other lists too")
            assertSays(HelperTags.taskList(HelperTaskList.EXPIRED), words(Res.string.helper_tasks_expired, 2))

            assertSays(HelperTags.FILTER_CLEAR, words(Res.string.helper_filter_clear))
            onNodeWithTag(HelperTags.FILTER_CLEAR).performScrollTo().requestFocus()
            press(HelperTags.FILTER_CLEAR, Key.Enter)
            listOf(appointment, low).forEach { onNodeWithTag(it).assertIsNotSelected() }
            assertTrue(isShown(HelperTags.expired("form", expiredOn)))
            assertFalse(isShown(HelperTags.FILTER_CLEAR))
        }

    @Test
    fun `AC-24 a task opens from every list in the details of Plan and the focus comes back`() =
        onTasks {
            val rows =
                listOf(
                    Triple(HelperTaskList.ALL, HelperTags.listed("dentist"), listOf("Tandlæge", "15/12")),
                    Triple(HelperTaskList.ALL, HelperTags.listed("yearly"), listOf("Synstjek")),
                    Triple(HelperTaskList.WAITING, HelperTags.waiting("photos", TODAY), listOf("Kassen i skabet")),
                    Triple(HelperTaskList.EXPIRED, HelperTags.expired("form", expiredOn), listOf("11/12")),
                )
            rows.forEach { (list, row, expected) ->
                show(list)
                onNodeWithTag(row).performScrollTo().requestFocus()
                press(row, Key.Enter)
                assertSays(HelperTags.DETAILS, *expected.toTypedArray())
                val isPlanned = words(Res.string.helper_status_planned) in says(HelperTags.DETAILS)
                assertEquals(row == HelperTags.listed("dentist"), isPlanned, "only the dentist has a planned time")

                press(HelperTags.DETAILS, Key.Escape)
                assertFalse(isShown(HelperTags.DETAILS))
                onNodeWithTag(row).assertIsFocused()
            }
        }

    @Test
    fun `AC-21 a new plan keeps the list the filter the scroll and the open task`() {
        val many = (10..50).map { dentist.copy(id = "t$it", title = "Aftale $it") }
        val long = plan.copy(tasks = plan.tasks + many, occurrences = plan.occurrences + many.map { on(TUESDAY, it) })
        val appointment = HelperTags.filterType(TaskType.APPOINTMENT)
        onTasks(long) { page ->
            choose(appointment)
            val last = HelperTags.listed("t50")
            onNodeWithTag(last).performScrollTo()

            fun place() = onNodeWithTag(last).fetchSemanticsNode().positionInRoot.y
            val before = place()
            page.state = shown(long.copy(tasks = long.tasks.map { it.copy(note = "Ny note") }))
            waitForIdle()
            assertEquals(before, place(), "the page scrolled")

            choose(last)
            page.state = shown(long.copy(tasks = long.tasks.map { it.copy(note = "Nyeste note") }))
            waitForIdle()
            assertSays(HelperTags.DETAILS, "Nyeste note")
            choose(HelperTags.DETAILS_CLOSE)
            onNodeWithTag(appointment).assertIsSelected()
        }
    }

    @Test
    fun `AC-21 an open waiting task that gets a place stays open with its day`() =
        onTasks { page ->
            show(HelperTaskList.WAITING)
            choose(HelperTags.waiting("photos", TODAY))
            page.state = shown(plan.copy(waiting = emptyList(), occurrences = listOf(on(THURSDAY, photos, TODAY))))
            waitForIdle()
            assertSays(HelperTags.DETAILS, "17/12", words(Res.string.helper_status_planned))
        }

    @Test
    fun `AC-19 an open task closes when it is made private or deleted and does not open again`() =
        onTasks { page ->
            show(HelperTaskList.EXPIRED)
            choose(HelperTags.expired("form", expiredOn))
            assertTrue(isShown(HelperTags.DETAILS))

            page.state = shown(plan.copy(tasks = plan.tasks - form, expired = plan.expired.drop(1)))
            waitForIdle()
            assertFalse(isShown(HelperTags.DETAILS))
            assertFalse("Boligskema" in pageSays())
            assertTrue(isShown(HelperTags.expired("yearly", expiredOn)), "the page stays where it was")

            page.state = shown(plan)
            waitForIdle()
            assertFalse(isShown(HelperTags.DETAILS))
        }

    /** The helper may do everything here, so a button for an action that is not built yet would show. */
    @Test
    fun `AC-44 every control has words fits the page and is one that is built`() =
        onTasks {
            choose(HelperTags.filterType(TaskType.APPOINTMENT))
            choose(HelperTags.filterType(TaskType.HOUSEHOLD))
            val known =
                HelperArea.entries.map { HelperTags.area(it) } +
                    HelperTaskList.entries.map { HelperTags.taskList(it) } +
                    TaskType.entries.map { HelperTags.filterType(it) } +
                    Priority.entries.map { HelperTags.filterPriority(it) } +
                    listOf("laundry", "dentist", "photos", "yearly").map { HelperTags.listed(it) } +
                    listOf(HelperTags.SIGN_OUT, HelperTags.FILTER_CLEAR, HelperTags.TASK_ADD)
            val controls = onAllNodes(hasClickAction()).fetchSemanticsNodes()
            assertEquals(known.toSet(), controls.map { it.config.getOrNull(SemanticsProperties.TestTag) }.toSet())
            assertEquals(emptyList(), controls.filter { it.says().isBlank() }.map { it.boundsInRoot })

            val page = onNodeWithTag(HelperTags.PAGE).fetchSemanticsNode().boundsInRoot
            (known - HelperTags.SIGN_OUT).forEach { tag ->
                val control = onNodeWithTag(tag).performScrollTo().fetchSemanticsNode()
                val left = control.positionInRoot.x
                assertTrue(left >= page.left && left + control.size.width <= page.right, "$tag is outside the page")
            }
        }
}
