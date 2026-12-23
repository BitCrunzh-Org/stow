package app.stow.ui.task

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.runComposeUiTest
import app.stow.client.sync.ShownPlan
import app.stow.client.views.FormScope
import app.stow.client.views.TaskForm
import app.stow.client.views.TaskForms
import app.stow.domain.RemindBefore
import app.stow.domain.TimeMode
import app.stow.ui.A11yFixtures.noActions
import app.stow.ui.next.NextFixtures.TODAY
import app.stow.ui.next.NextFixtures.at
import app.stow.ui.resources.Res
import app.stow.ui.resources.task_form_own_reminder
import app.stow.ui.resources.task_form_own_reminder_add
import app.stow.ui.resources.task_form_own_reminder_clear
import app.stow.ui.resources.task_form_pick_ok
import app.stow.ui.resources.task_form_remind
import app.stow.ui.resources.task_form_remind_at_time
import app.stow.ui.resources.task_form_remind_min_15
import app.stow.ui.resources.task_form_remind_min_30
import app.stow.ui.resources.task_form_remind_min_5
import app.stow.ui.resources.task_form_remind_min_60
import app.stow.ui.screenReaderLabel
import app.stow.ui.shownText
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalTime
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * T-11 the reminder fields of the add and edit sheet (spec 004 AC-2: the task form shows AC-1's fields under
 * "More"; "Only this time" can change the own reminder time for that time; AC-23: Danish texts in Compose
 * resources, plain and blame-free, and a screen reader label on every new control), as Compose UI tests on the
 * JVM target. The sheet stays stateless: it shows a `TaskFormState` and reports the whole form with a field
 * changed through the existing `TaskFormActions.change(form)` (see [TaskFormFlowReminderTest]).
 *
 * API assumed (names chosen here), in `TaskFormTags`:
 * - `REMIND_BEFORE`: the "Påmindelse" choices under More, headed `task_form_remind`, shown only while the form
 *   has a fixed time (`timeMode == FIXED_TIME`) and only in the ADD and SERIES scopes ("Remind before" has no
 *   place in `EditOccurrence`). `fun remindBefore(choice: RemindBefore)` tags each choice: a selectable chip
 *   with its words; tapping another reports `change(form.copy(remindBefore = choice))`.
 * - `OWN_REMINDER`: under More while the form is open for the day (`timeMode == OPEN_FOR_DAY`), in every scope.
 *   It is the button that opens the time picker (the existing 24-hour `TimeDialog`, starting at the own
 *   reminder when there is one); it shows the time as "09:30", or `task_form_own_reminder_add` when there is
 *   none, and its text or screen reader label also says `task_form_own_reminder`, so a screen reader knows what
 *   the time is for. Picking a time reports `change(form.copy(ownReminder = time))`.
 * - `OWN_REMINDER_CLEAR`: an icon button read as `task_form_own_reminder_clear`, shown while there is an own
 *   reminder in ADD and SERIES; it reports `change(form.copy(ownReminder = null))`.
 *
 * Reading chosen for "Only this time": it offers the own reminder's time picker but no Fjern påmindelse, since
 * `EditOccurrence` cannot say "no reminder this time" (an empty field means "same as the series"), so a remove
 * button there would quietly bring back the series' reminder. A task with a fixed time on "Only this time"
 * shows neither field.
 *
 * Danish strings (chosen here): `task_form_remind` ("Påmindelse"), `task_form_remind_at_time` ("På
 * tidspunktet"), `task_form_remind_min_5` ("5 minutter før"), `task_form_remind_min_15` ("15 minutter før"),
 * `task_form_remind_min_30` ("30 minutter før"), `task_form_remind_min_60` ("1 time før"),
 * `task_form_own_reminder` ("Egen påmindelse"), `task_form_own_reminder_add` ("Tilføj påmindelse"),
 * `task_form_own_reminder_clear` ("Fjern påmindelse").
 */
@OptIn(ExperimentalTestApi::class)
class TaskFormReminderScreenTest {
    private val changes = mutableListOf<TaskForm>()

    private val recorder =
        object : TaskFormActions by noActions<TaskFormActions>() {
            override fun change(form: TaskForm) {
                changes += form
            }
        }

    private val halfPastNine = LocalTime(9, 30)

    /** A new form as the plus button opens it: open for the day. */
    private val openForm: TaskForm =
        TaskForms.add(ShownPlan(emptyList(), emptyList(), emptyList(), null), at(15, 0), "task-new-1")

    /** A new form with a time: 10:00. */
    private val fixedForm: TaskForm = openForm.copy(timeMode = TimeMode.FIXED_TIME, time = LocalTime(10, 0))

    /** "Only this time" of a daily walk open for the day, own reminder 09:30. */
    private val onceForm: TaskForm =
        openForm.copy(scope = FormScope.ONCE, repeatDate = TODAY, title = "Gåtur", ownReminder = halfPastNine)

    private val remindWords =
        mapOf(
            RemindBefore.AT_TIME to Res.string.task_form_remind_at_time,
            RemindBefore.MIN_5 to Res.string.task_form_remind_min_5,
            RemindBefore.MIN_15 to Res.string.task_form_remind_min_15,
            RemindBefore.MIN_30 to Res.string.task_form_remind_min_30,
            RemindBefore.MIN_60 to Res.string.task_form_remind_min_60,
        )

    private fun text(resource: StringResource): String = runBlocking { getString(resource) }

    private fun ComposeUiTest.show(
        form: TaskForm,
        moreShown: Boolean = true,
    ) {
        val state = TaskFormState(form = form, timeShown = form.time != null, moreShown = moreShown)
        setContent { TaskFormScreen(state, recorder) }
    }

    /** What a node shows and what the screen reader reads for it. */
    private fun ComposeUiTest.words(tag: String): String {
        val node = onNodeWithTag(tag).performScrollTo()
        return node.shownText() + " " + node.screenReaderLabel()
    }

    // ---- Under More ---------------------------------------------------------------

    @Test
    fun `AC-2 the own reminder waits behind More`() =
        runComposeUiTest {
            show(openForm, moreShown = false)

            onNodeWithTag(TaskFormTags.OWN_REMINDER).assertDoesNotExist()
        }

    @Test
    fun `AC-2 Remind waits behind More`() =
        runComposeUiTest {
            show(fixedForm, moreShown = false)

            onNodeWithTag(TaskFormTags.REMIND_BEFORE).assertDoesNotExist()
        }

    // ---- Remind, for a task with a time ---------------------------------------------

    @Test
    fun `AC-2 a task with a time offers Remind at the time or 5 15 30 or 60 minutes before`() =
        runComposeUiTest {
            show(fixedForm)

            val heading = words(TaskFormTags.REMIND_BEFORE)
            assertTrue(text(Res.string.task_form_remind) in heading, heading)
            assertEquals(RemindBefore.entries.toSet(), remindWords.keys)
            remindWords.forEach { (choice, words) ->
                val shown = words(TaskFormTags.remindBefore(choice))
                assertTrue(text(words) in shown, "$choice: expected \"${text(words)}\" in \"$shown\"")
            }
        }

    @Test
    fun `AC-2 Remind starts at the time`() =
        runComposeUiTest {
            show(fixedForm)

            onNodeWithTag(TaskFormTags.remindBefore(RemindBefore.AT_TIME)).performScrollTo().assertIsSelected()
            onNodeWithTag(TaskFormTags.remindBefore(RemindBefore.MIN_15)).assertIsNotSelected()
        }

    @Test
    fun `AC-2 Remind shows the choice the task has`() =
        runComposeUiTest {
            show(fixedForm.copy(remindBefore = RemindBefore.MIN_30))

            onNodeWithTag(TaskFormTags.remindBefore(RemindBefore.MIN_30)).performScrollTo().assertIsSelected()
            onNodeWithTag(TaskFormTags.remindBefore(RemindBefore.AT_TIME)).assertIsNotSelected()
        }

    @Test
    fun `AC-2 a tapped Remind choice is reported with the form`() =
        runComposeUiTest {
            show(fixedForm)

            onNodeWithTag(TaskFormTags.remindBefore(RemindBefore.MIN_15)).performScrollTo().performClick()

            assertEquals(listOf(fixedForm.copy(remindBefore = RemindBefore.MIN_15)), changes)
        }

    @Test
    fun `AC-2 a task with a time has no own reminder`() =
        runComposeUiTest {
            show(fixedForm)

            onNodeWithTag(TaskFormTags.OWN_REMINDER).assertDoesNotExist()
        }

    // ---- Own reminder, for a task open for the day ------------------------------------

    @Test
    fun `AC-2 a task open for the day offers Tilfoej paamindelse when it has no own reminder`() =
        runComposeUiTest {
            show(openForm)

            val shown = words(TaskFormTags.OWN_REMINDER)
            assertTrue(text(Res.string.task_form_own_reminder_add) in shown, shown)
            onNodeWithTag(TaskFormTags.OWN_REMINDER_CLEAR).assertDoesNotExist()
        }

    @Test
    fun `AC-2 a task open for the day has no Remind choices`() =
        runComposeUiTest {
            show(openForm)

            onNodeWithTag(TaskFormTags.REMIND_BEFORE).assertDoesNotExist()
        }

    @Test
    fun `AC-2 an own reminder shows its time`() =
        runComposeUiTest {
            show(openForm.copy(ownReminder = halfPastNine))

            val shown = words(TaskFormTags.OWN_REMINDER)
            assertTrue("09:30" in shown, shown)
        }

    @Test
    fun `AC-2 a time picked for the own reminder is reported with the form`() =
        runComposeUiTest {
            show(openForm.copy(ownReminder = halfPastNine))

            onNodeWithTag(TaskFormTags.OWN_REMINDER).performScrollTo().performClick()
            onNodeWithText(text(Res.string.task_form_pick_ok)).performClick()

            assertEquals(listOf(openForm.copy(ownReminder = halfPastNine)), changes)
        }

    @Test
    fun `AC-2 Fjern paamindelse reports the form without an own reminder`() =
        runComposeUiTest {
            val form = openForm.copy(ownReminder = halfPastNine)
            show(form)

            onNodeWithTag(TaskFormTags.OWN_REMINDER_CLEAR).performScrollTo().performClick()

            assertEquals(listOf(form.copy(ownReminder = null)), changes)
        }

    @Test
    fun `AC-2 the series form of a task with a time shows its Remind choice`() =
        runComposeUiTest {
            show(fixedForm.copy(scope = FormScope.SERIES, title = "Tandlæge", remindBefore = RemindBefore.MIN_5))

            onNodeWithTag(TaskFormTags.remindBefore(RemindBefore.MIN_5)).performScrollTo().assertIsSelected()
            onNodeWithTag(TaskFormTags.OWN_REMINDER).assertDoesNotExist()
        }

    // ---- Only this time -----------------------------------------------------------------

    @Test
    fun `AC-2 Only this time can change the own reminder time`() =
        runComposeUiTest {
            val once = onceForm
            show(once)

            onNodeWithTag(TaskFormTags.OWN_REMINDER).performScrollTo().performClick()
            onNodeWithText(text(Res.string.task_form_pick_ok)).performClick()

            assertEquals(listOf(once), changes)
        }

    @Test
    fun `AC-2 Only this time offers no Fjern paamindelse`() =
        runComposeUiTest {
            val once = onceForm
            show(once)

            onNodeWithTag(TaskFormTags.OWN_REMINDER).performScrollTo()
            onNodeWithTag(TaskFormTags.OWN_REMINDER_CLEAR).assertDoesNotExist()
        }

    @Test
    fun `AC-2 Only this time does not offer Remind`() =
        runComposeUiTest {
            show(fixedForm.copy(scope = FormScope.ONCE, repeatDate = TODAY, title = "Vitaminer"))

            onNodeWithTag(TaskFormTags.REMIND_BEFORE).assertDoesNotExist()
            onNodeWithTag(TaskFormTags.OWN_REMINDER).assertDoesNotExist()
        }

    // ---- Words and screen reader labels (AC-23) ----------------------------------------------

    @Test
    fun `AC-23 the own reminder button tells a screen reader what the time is for`() =
        runComposeUiTest {
            show(openForm.copy(ownReminder = halfPastNine))

            val shown = words(TaskFormTags.OWN_REMINDER)
            assertTrue(text(Res.string.task_form_own_reminder) in shown, shown)
        }

    @Test
    fun `AC-23 the own reminder button without a time tells a screen reader what it is for`() =
        runComposeUiTest {
            show(openForm)

            val shown = words(TaskFormTags.OWN_REMINDER)
            assertTrue(text(Res.string.task_form_own_reminder) in shown, shown)
        }

    @Test
    fun `AC-23 Fjern paamindelse has a screen reader label`() =
        runComposeUiTest {
            show(openForm.copy(ownReminder = halfPastNine))

            val label = onNodeWithTag(TaskFormTags.OWN_REMINDER_CLEAR).performScrollTo().screenReaderLabel()
            assertEquals(text(Res.string.task_form_own_reminder_clear), label)
        }

    @Test
    fun `AC-23 the reminder words are plain Danish`() {
        val expected =
            mapOf(
                Res.string.task_form_remind to "Påmindelse",
                Res.string.task_form_remind_at_time to "På tidspunktet",
                Res.string.task_form_remind_min_5 to "5 minutter før",
                Res.string.task_form_remind_min_15 to "15 minutter før",
                Res.string.task_form_remind_min_30 to "30 minutter før",
                Res.string.task_form_remind_min_60 to "1 time før",
                Res.string.task_form_own_reminder to "Egen påmindelse",
                Res.string.task_form_own_reminder_add to "Tilføj påmindelse",
                Res.string.task_form_own_reminder_clear to "Fjern påmindelse",
            )

        expected.forEach { (resource, danish) -> assertEquals(danish, text(resource)) }
    }
}
