package app.stow.ui.task

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.runComposeUiTest
import app.stow.client.sync.ShownPlan
import app.stow.client.views.FormHelper
import app.stow.client.views.FormScope
import app.stow.client.views.TaskForm
import app.stow.client.views.TaskForms
import app.stow.domain.IfNotDone
import app.stow.domain.TaskType
import app.stow.ui.A11yFixtures.noActions
import app.stow.ui.helper.choose
import app.stow.ui.helper.isShown
import app.stow.ui.helper.says
import app.stow.ui.helper.words
import app.stow.ui.next.NextFixtures.TODAY
import app.stow.ui.next.NextFixtures.at
import app.stow.ui.resources.Res
import app.stow.ui.resources.task_form_alert_helper
import app.stow.ui.resources.task_form_alert_off
import app.stow.ui.resources.task_form_alert_suggested
import app.stow.ui.resources.task_form_helper_no_alerts
import app.stow.ui.resources.task_form_helper_no_alerts_self
import app.stow.ui.resources.task_form_helper_private
import app.stow.ui.resources.task_form_if_not_done
import app.stow.ui.resources.task_form_if_not_done_follow_up
import app.stow.ui.resources.task_form_if_not_done_nothing
import app.stow.ui.resources.task_form_if_not_done_tell_helper
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Slice 005 T-25 (AC-42, with AC-19, AC-43 and AC-44): the two helper fields on the task form's sheet. When they show
 * and what is saved is in `shared/client` `TaskFormHelperFieldsTest`, the phone's helper in
 * `app.stow.ui.helpers.TaskFormHelperAppTest` and the helper's own form in `HelperTaskFormScreenTest`.
 *
 * API: [TaskFormLook] gains `helper: FormHelper = FormHelper.NONE` and `noAlerts: StringResource =
 * Res.string.task_form_helper_no_alerts`, the line for a helper who may not get alerts. [TaskFormTags] gains
 * `ALERT_HELPER` and `IF_NOT_DONE` (the groups, each read with its heading as `REMIND_BEFORE` is), `ALERT_SUGGESTED`,
 * `HELPER_PRIVATE` and `HELPER_NO_ALERTS` (three lines) and,
 * as internal extension functions beside the fields, `alertAfter(minutes: Int?)`, null for off, and `ifNotDone(choice:
 * IfNotDone)`: selectable chips that report the form through `change`.
 *
 * Danish strings for the owner to read: `task_form_alert_helper` ("Besked til hjælperen, hvis opgaven ikke er
 * markeret"), `task_form_alert_off` ("Nej"), the plurals `task_form_alert_minutes` ("Efter 15 minutter") and
 * `task_form_alert_hours` ("Efter 1 time", "Efter 2 timer"; for whole hours), `task_form_alert_suggested` ("Et forslag,
 * fordi det er medicin."), `task_form_if_not_done` ("Hvis det ikke bliver til noget"), `task_form_if_not_done_nothing`
 * ("Der sker ikke noget"), `task_form_if_not_done_follow_up` ("Foreslå at finde en ny tid"),
 * `task_form_if_not_done_tell_helper` ("Fortæl hjælperen") and `task_form_helper_private` ("Hjælperen får ingen besked
 * om private opgaver."). They say "hjælperen", so the helper's own form has the same words. Only
 * `task_form_helper_no_alerts` ("Din hjælper må ikke få beskeder. Det kan du ændre under Hjælpere.") speaks to the
 * user, so the helper's form has `task_form_helper_no_alerts_self` ("Du må ikke få beskeder lige nu.") instead.
 *
 * Reading: both fields are under More. While the alert is suggested it is instead below the time, with a line that says
 * why, so that it is seen without opening More; it is there once only, also when More is open. The line about a helper
 * who may not get alerts shows once, with the first of the fields that is seen, so not while both wait behind More.
 */
@OptIn(ExperimentalTestApi::class)
class TaskFormHelperFieldsScreenTest {
    private var state by mutableStateOf(TaskFormState())

    /** Shows each change, as the real form does. */
    private val actions =
        object : TaskFormActions by noActions<TaskFormActions>() {
            override fun change(form: TaskForm) {
                state = state.copy(form = form)
            }
        }

    private val dentist =
        TaskForms
            .add(ShownPlan(emptyList(), emptyList(), emptyList(), null), at(15, 0), "task-new-1")
            .withType(TaskType.APPOINTMENT)
            .copy(title = "Tandlæge", time = LocalTime(10, 0))
    private val medicine = dentist.withType(TaskType.DAILY_CARE).copy(title = "Medicin")

    private fun onForm(
        form: TaskForm,
        helper: FormHelper = FormHelper.ALERTED,
        moreShown: Boolean = true,
        test: ComposeUiTest.() -> Unit,
    ) = runComposeUiTest {
        state = TaskFormState(form = form, timeShown = true, moreShown = moreShown)
        setContent { TaskFormScreen(state, actions, TaskFormLook(helper = helper)) }
        test()
    }

    private fun ComposeUiTest.assertChosen(
        chosen: String,
        vararg others: String,
    ) {
        onNodeWithTag(chosen).assertIsSelected()
        others.forEach { onNodeWithTag(it).assertIsNotSelected() }
    }

    @Test
    fun `AC-42 AC-43 AC-44 the alert says what it is and how long to wait and starts off`() =
        onForm(dentist) {
            assertTrue("Besked til hjælperen, hvis opgaven ikke er markeret" in says(TaskFormTags.ALERT_HELPER))
            assertEquals("Nej", says(TaskFormTags.alertAfter(null)).trim())
            assertEquals("Efter 15 minutter", says(TaskFormTags.alertAfter(15)).trim())
            assertEquals("Efter 30 minutter", says(TaskFormTags.alertAfter(30)).trim())
            assertEquals("Efter 1 time", says(TaskFormTags.alertAfter(60)).trim())
            assertEquals("Efter 2 timer", says(TaskFormTags.alertAfter(120)).trim())
            assertChosen(TaskFormTags.alertAfter(null), TaskFormTags.alertAfter(15), TaskFormTags.alertAfter(120))
        }

    @Test
    fun `AC-42 a chosen wait is in the form and can be turned off again`() =
        onForm(dentist) {
            choose(TaskFormTags.alertAfter(120))
            assertEquals(dentist.copy(alertHelperAfterMinutes = 120), state.form)
            assertChosen(TaskFormTags.alertAfter(120), TaskFormTags.alertAfter(null))

            choose(TaskFormTags.alertAfter(null))
            assertEquals(dentist, state.form)
        }

    @Test
    fun `AC-42 another wait that is already set shows as it is`() =
        onForm(dentist.copy(alertHelperAfterMinutes = 90), helper = FormHelper.NONE) {
            assertEquals("Efter 90 minutter", says(TaskFormTags.alertAfter(90)).trim())
            assertChosen(TaskFormTags.alertAfter(90), TaskFormTags.alertAfter(null), TaskFormTags.alertAfter(60))
        }

    @Test
    fun `AC-42 AC-43 AC-44 If not done can be to tell the helper`() =
        onForm(dentist) {
            assertTrue("Hvis det ikke bliver til noget" in says(TaskFormTags.IF_NOT_DONE))
            val expected =
                mapOf(
                    IfNotDone.NOTHING to "Der sker ikke noget",
                    IfNotDone.SUGGEST_FOLLOW_UP to "Foreslå at finde en ny tid",
                    IfNotDone.TELL_HELPER to "Fortæl hjælperen",
                )
            assertEquals(expected, expected.mapValues { (choice, _) -> says(TaskFormTags.ifNotDone(choice)).trim() })
            onNodeWithTag(TaskFormTags.ifNotDone(IfNotDone.SUGGEST_FOLLOW_UP)).assertIsSelected()

            choose(TaskFormTags.ifNotDone(IfNotDone.TELL_HELPER))

            assertEquals(dentist.copy(ifNotDone = IfNotDone.TELL_HELPER), state.form)
            onNodeWithTag(TaskFormTags.ifNotDone(IfNotDone.TELL_HELPER)).assertIsSelected()
        }

    @Test
    fun `AC-42 without a helper the form offers neither`() =
        onForm(dentist, helper = FormHelper.NONE) {
            assertFalse(isShown(TaskFormTags.ALERT_HELPER))
            assertTrue(isShown(TaskFormTags.IF_NOT_DONE))
            assertFalse(isShown(TaskFormTags.ifNotDone(IfNotDone.TELL_HELPER)))
        }

    @Test
    fun `AC-42 both wait behind More and Only this time has neither`() {
        val both = listOf(TaskFormTags.ALERT_HELPER, TaskFormTags.IF_NOT_DONE)
        onForm(dentist, moreShown = false) { assertEquals(emptyList(), both.filter { isShown(it) }) }
        val once = medicine.copy(scope = FormScope.ONCE, repeatDate = TODAY, alertHelperAfterMinutes = 60)
        onForm(once) { assertEquals(emptyList(), both.filter { isShown(it) }) }
    }

    @Test
    fun `AC-19 AC-42 a private task says that the helper is not told and gets its choices back when shared`() {
        val set = dentist.copy(alertHelperAfterMinutes = 60)
        onForm(dentist) {
            assertFalse(isShown(TaskFormTags.HELPER_PRIVATE))
            choose(TaskFormTags.PRIVATE)
            assertEquals("Hjælperen får ingen besked om private opgaver.", says(TaskFormTags.HELPER_PRIVATE).trim())
            assertFalse(isShown(TaskFormTags.ALERT_HELPER))
            assertFalse(isShown(TaskFormTags.ifNotDone(IfNotDone.TELL_HELPER)))
        }
        onForm(set) {
            repeat(2) { choose(TaskFormTags.PRIVATE) }
            assertEquals(set, state.form)
            onNodeWithTag(TaskFormTags.alertAfter(60)).assertIsSelected()
        }
    }

    @Test
    fun `AC-42 the alert is suggested for medicine without opening More and nothing is chosen for the user`() =
        onForm(medicine, moreShown = false) {
            assertEquals("Et forslag, fordi det er medicin.", says(TaskFormTags.ALERT_SUGGESTED).trim())
            onNodeWithTag(TaskFormTags.alertAfter(null)).assertIsSelected()

            choose(TaskFormTags.alertAfter(120))
            assertEquals(medicine.copy(alertHelperAfterMinutes = 120), state.form)
            onNodeWithTag(TaskFormTags.alertAfter(120)).assertIsSelected()

            state = state.copy(moreShown = true)
            waitForIdle()
            // Fails when the field is there twice.
            onNodeWithTag(TaskFormTags.ALERT_HELPER).assertExists()
        }

    @Test
    fun `AC-42 AC-43 a helper who may not get alerts gives one plain line beside the same fields`() {
        val line = "Din hjælper må ikke få beskeder. Det kan du ændre under Hjælpere."
        onForm(dentist, FormHelper.NO_ALERTS) {
            assertEquals(line, says(TaskFormTags.HELPER_NO_ALERTS).trim())
            assertTrue(isShown(TaskFormTags.ALERT_HELPER))
            choose(TaskFormTags.ifNotDone(IfNotDone.TELL_HELPER))
            assertEquals(dentist.copy(ifNotDone = IfNotDone.TELL_HELPER), state.form)

            choose(TaskFormTags.PRIVATE)
            assertTrue(isShown(TaskFormTags.HELPER_PRIVATE))
            assertFalse(isShown(TaskFormTags.HELPER_NO_ALERTS))
        }
        listOf(FormHelper.NONE, FormHelper.ALERTED).forEach { helper ->
            onForm(dentist, helper) { assertFalse(isShown(TaskFormTags.HELPER_NO_ALERTS), "$helper") }
        }
    }

    @Test
    fun `AC-42 the line about alerts is seen once and with the suggestion also before More is opened`() {
        val both = medicine.withType(TaskType.APPOINTMENT)
        onForm(both, FormHelper.NO_ALERTS, moreShown = false) {
            assertTrue(isShown(TaskFormTags.ALERT_HELPER))
            // Fails when the line is there twice.
            onNodeWithTag(TaskFormTags.HELPER_NO_ALERTS).assertExists()
            state = state.copy(moreShown = true)
            waitForIdle()
            assertTrue(isShown(TaskFormTags.IF_NOT_DONE))
            onNodeWithTag(TaskFormTags.HELPER_NO_ALERTS).assertExists()
        }
        onForm(dentist, FormHelper.NO_ALERTS, moreShown = false) {
            assertFalse(isShown(TaskFormTags.HELPER_NO_ALERTS), "both fields wait behind More")
        }
    }

    @Test
    fun `AC-42 nothing is suggested for another title`() =
        onForm(medicine.copy(title = "Tandbørstning")) {
            assertTrue(isShown(TaskFormTags.ALERT_HELPER))
            assertFalse(isShown(TaskFormTags.ALERT_SUGGESTED))
        }

    @Test
    fun `AC-43 the words are plain Danish from the resources`() {
        val expected =
            mapOf(
                Res.string.task_form_alert_helper to "Besked til hjælperen, hvis opgaven ikke er markeret",
                Res.string.task_form_alert_off to "Nej",
                Res.string.task_form_alert_suggested to "Et forslag, fordi det er medicin.",
                Res.string.task_form_if_not_done to "Hvis det ikke bliver til noget",
                Res.string.task_form_if_not_done_nothing to "Der sker ikke noget",
                Res.string.task_form_if_not_done_follow_up to "Foreslå at finde en ny tid",
                Res.string.task_form_if_not_done_tell_helper to "Fortæl hjælperen",
                Res.string.task_form_helper_no_alerts to
                    "Din hjælper må ikke få beskeder. Det kan du ændre under Hjælpere.",
                Res.string.task_form_helper_no_alerts_self to "Du må ikke få beskeder lige nu.",
                Res.string.task_form_helper_private to "Hjælperen får ingen besked om private opgaver.",
            )
        assertEquals(expected, expected.mapValues { (resource, _) -> words(resource) })
    }
}
