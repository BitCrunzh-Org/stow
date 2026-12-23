package app.stow.ui.task

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.runComposeUiTest
import app.stow.api.Action
import app.stow.api.RepeatRuleDto
import app.stow.client.sync.ShownPlan
import app.stow.client.views.DayChip
import app.stow.client.views.FormProblem
import app.stow.client.views.FormSave
import app.stow.client.views.FormScope
import app.stow.client.views.TaskForm
import app.stow.client.views.TaskForms
import app.stow.domain.Priority
import app.stow.domain.TaskType
import app.stow.domain.TimeMode
import app.stow.ui.A11yFixtures.noActions
import app.stow.ui.next.NextFixtures.TODAY
import app.stow.ui.next.NextFixtures.at
import app.stow.ui.resources.Res
import app.stow.ui.resources.priority_high
import app.stow.ui.resources.priority_low
import app.stow.ui.resources.priority_normal
import app.stow.ui.resources.task_form_add_time
import app.stow.ui.resources.task_form_all_later_times
import app.stow.ui.resources.task_form_day_missing
import app.stow.ui.resources.task_form_day_pick
import app.stow.ui.resources.task_form_day_today
import app.stow.ui.resources.task_form_day_tomorrow
import app.stow.ui.resources.task_form_edit
import app.stow.ui.resources.task_form_edit_once
import app.stow.ui.resources.task_form_energy_heavy
import app.stow.ui.resources.task_form_energy_light
import app.stow.ui.resources.task_form_energy_medium
import app.stow.ui.resources.task_form_more
import app.stow.ui.resources.task_form_new
import app.stow.ui.resources.task_form_note_too_long
import app.stow.ui.resources.task_form_only_this_time
import app.stow.ui.resources.task_form_repeat_daily
import app.stow.ui.resources.task_form_repeat_every_n_days
import app.stow.ui.resources.task_form_repeat_monthly
import app.stow.ui.resources.task_form_repeat_none
import app.stow.ui.resources.task_form_repeat_weekdays
import app.stow.ui.resources.task_form_repeat_yearly
import app.stow.ui.resources.task_form_save
import app.stow.ui.resources.task_form_scope_question
import app.stow.ui.resources.task_form_title_missing
import app.stow.ui.resources.task_form_title_too_long
import app.stow.ui.resources.task_type_appointment
import app.stow.ui.resources.task_type_birthday
import app.stow.ui.resources.task_type_daily_care
import app.stow.ui.resources.task_type_household
import app.stow.ui.resources.task_type_other
import app.stow.ui.resources.week_ask_unanchor
import app.stow.ui.resources.week_unanchor_no
import app.stow.ui.resources.week_unanchor_yes
import app.stow.ui.screenReaderLabel
import app.stow.ui.shownText
import app.stow.ui.week.WeekUiFixtures.FRIDAY
import app.stow.ui.week.WeekUiFixtures.WEDNESDAY
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * T-25 the add and edit sheet (spec 003 AC-36, AC-37 Edit with AC-48) as Compose UI tests on the JVM target
 * (CI only). The screen is stateless: it shows a `TaskFormState` (see [TaskFormFlowAddTest]) and reports taps.
 * Today is Tuesday 15 December 2026.
 *
 * API (names chosen here), package `app.stow.ui.task`:
 * - `interface TaskFormActions { fun title(text: String); fun pickTitle(title: String);
 *    fun dayChip(chip: DayChip); fun pickDay(date: LocalDate); fun type(type: TaskType); fun showTime();
 *    fun time(time: LocalTime?); fun showMore(); fun change(form: TaskForm); fun chooseScope(scope: FormScope);
 *    fun save(); fun answerUnanchor(yes: Boolean); fun close() }`. A field under More reports the whole form
 *   with that field changed through `change`.
 * - `enum class RepeatKind { NONE, DAILY, WEEKDAYS, EVERY_N_DAYS, MONTHLY, YEARLY }`: the Repeats choices
 *   (Tasks "Task fields": none, daily, chosen weekdays, every N days, monthly, yearly). DAILY reports
 *   `RepeatRuleDto.Daily`, YEARLY `RepeatRuleDto.Yearly`, NONE `RepeatRuleDto.None`; the others ask for
 *   their days (not pinned here).
 * - `@Composable fun TaskFormScreen(state: TaskFormState, actions: TaskFormActions)`: nothing while no sheet
 *   is open; the Edit question while `askScopeFor` is set; else the form, with the unanchor question over it
 *   while `askUnanchor` is set. On the add sheet the title field has the focus (the keyboard is ready).
 * - `object TaskFormTags`: `HEADING`, `TITLE` (the text field), `fun recent(title: String)`,
 *   `fun day(chip: DayChip)`, `fun type(type: TaskType)` (selectable, the five in one row, each with its
 *   type's name as text or screen reader label), `ADD_TIME`, `TIME` (shows the time as "09:30"),
 *   `CLEAR_TIME`, `MORE`; under More: `PREFERRED_TIME`, `DURATION` (a text field of minutes), `ANCHORED`,
 *   `PRIORITY` with `fun priority(priority: Priority)`, `ENERGY` with `fun energy(points: Int)`,
 *   `REST_AFTER`, `REPEAT` with `fun repeat(kind: RepeatKind)`, `CANCEL_NEAR_NEXT_REPEAT`, `DONE_BY`,
 *   `AUTO_MOVE`, `PRIVATE` (`ANCHORED`, `AUTO_MOVE` and `PRIVATE` are switches; `AUTO_MOVE` on means
 *   auto-move is off for this task), `NOTE` (a text field); `SAVE`, `CLOSE`, `PROBLEM`; `SCOPE_QUESTION`,
 *   `ONLY_THIS_TIME`, `ALL_LATER_TIMES`; `UNANCHOR_QUESTION`, `UNANCHOR_YES`, `UNANCHOR_NO`.
 *   The two helper fields ("Alert helper if late", "If not done") are not shown (spec 003 Out of scope).
 *
 * Danish strings (chosen here unless they exist): `task_form_new` ("Ny opgave"), `task_form_edit`
 * ("Ret opgave"), `task_form_edit_once` ("Ret kun denne gang"), `task_form_day_today` ("I dag"),
 * `task_form_day_tomorrow` ("I morgen"), `task_form_day_pick` ("Vælg dag"), `task_form_add_time`
 * ("Tilføj tidspunkt"), `task_form_more` ("Mere"), `task_form_save` ("Gem"), `task_form_title_missing`
 * ("Skriv, hvad opgaven hedder."), `task_form_title_too_long` ("Titlen er for lang."), `task_form_day_missing`
 * ("Vælg en dag."), `task_form_note_too_long` ("Noten er for lang."), `task_form_energy_light` ("Let"),
 * `task_form_energy_medium` ("Middel"), `task_form_energy_heavy` ("Tung"), `task_form_repeat_none`
 * ("Gentages ikke"), `task_form_repeat_daily` ("Hver dag"), `task_form_repeat_weekdays` ("Bestemte ugedage"),
 * `task_form_repeat_every_n_days` ("Med et antal dages mellemrum"), `task_form_repeat_monthly`
 * ("Hver måned"), `task_form_repeat_yearly` ("Hvert år"), `task_form_scope_question` ("Vil du ændre kun denne
 * gang eller også alle senere gange?"), `task_form_only_this_time` ("Kun denne gang"),
 * `task_form_all_later_times` ("Denne og alle senere gange"). Existing: `task_type_*`, `priority_*`,
 * `week_ask_unanchor`, `week_unanchor_yes`, `week_unanchor_no`. The labels of the other fields, Close and
 * Take the time away are the implementer's, in resources.
 */
@OptIn(ExperimentalTestApi::class)
class TaskFormScreenTest {
    private val taps = mutableListOf<String>()
    private val changes = mutableListOf<TaskForm>()

    private val recorder =
        object : TaskFormActions by noActions<TaskFormActions>() {
            override fun title(text: String) {
                taps += "title $text"
            }

            override fun pickTitle(title: String) {
                taps += "pick title $title"
            }

            override fun dayChip(chip: DayChip) {
                taps += "chip $chip"
            }

            override fun pickDay(date: LocalDate) {
                taps += "day $date"
            }

            override fun type(type: TaskType) {
                taps += "type $type"
            }

            override fun showTime() {
                taps += "show time"
            }

            override fun time(time: LocalTime?) {
                taps += "time $time"
            }

            override fun showMore() {
                taps += "show more"
            }

            override fun change(form: TaskForm) {
                taps += "change"
                changes += form
            }

            override fun chooseScope(scope: FormScope) {
                taps += "scope $scope"
            }

            override fun save() {
                taps += "save"
            }

            override fun answerUnanchor(yes: Boolean) {
                taps += "unanchor $yes"
            }

            override fun close() {
                taps += "close"
            }
        }

    private fun text(
        resource: StringResource,
        vararg args: Any,
    ): String = runBlocking { getString(resource, *args) }

    private val noPlan = ShownPlan(emptyList(), emptyList(), emptyList(), null)

    /** A new form as the plus button opens it. */
    private val newForm: TaskForm = TaskForms.add(noPlan, at(15, 0), "task-new-1")

    private fun adding(form: TaskForm = newForm): TaskFormState = TaskFormState(form = form)

    private fun ComposeUiTest.show(state: TaskFormState) {
        setContent { TaskFormScreen(state, recorder) }
    }

    /** What a node offers in words: its text and its screen reader label. */
    private fun ComposeUiTest.words(tag: String): String {
        val node = onNodeWithTag(tag)
        return node.shownText() + " " + node.screenReaderLabel()
    }

    private val typeWords =
        mapOf(
            TaskType.DAILY_CARE to Res.string.task_type_daily_care,
            TaskType.APPOINTMENT to Res.string.task_type_appointment,
            TaskType.HOUSEHOLD to Res.string.task_type_household,
            TaskType.BIRTHDAY to Res.string.task_type_birthday,
            TaskType.OTHER to Res.string.task_type_other,
        )

    private val moreFields =
        listOf(
            TaskFormTags.PREFERRED_TIME,
            TaskFormTags.DURATION,
            TaskFormTags.ANCHORED,
            TaskFormTags.PRIORITY,
            TaskFormTags.ENERGY,
            TaskFormTags.REST_AFTER,
            TaskFormTags.REPEAT,
            TaskFormTags.CANCEL_NEAR_NEXT_REPEAT,
            TaskFormTags.DONE_BY,
            TaskFormTags.AUTO_MOVE,
            TaskFormTags.PRIVATE,
            TaskFormTags.NOTE,
        )

    /** A new repeating form with More open, so every field under More can show. */
    private val moreForm: TaskForm = newForm.copy(repeat = RepeatRuleDto.Daily)
    private val moreOpen: TaskFormState = TaskFormState(form = moreForm, moreShown = true)

    @Test
    fun `AC-36 nothing shows while no sheet is open`() =
        runComposeUiTest {
            show(TaskFormState())

            onNodeWithTag(TaskFormTags.TITLE).assertDoesNotExist()
            onNodeWithTag(TaskFormTags.SCOPE_QUESTION).assertDoesNotExist()
        }

    @Test
    fun `AC-36 the add sheet is headed New task`() =
        runComposeUiTest {
            show(adding())

            assertEquals(text(Res.string.task_form_new), onNodeWithTag(TaskFormTags.HEADING).shownText())
        }

    @Test
    fun `AC-36 the keyboard is ready for the title`() =
        runComposeUiTest {
            show(adding())

            waitForIdle()
            onNodeWithTag(TaskFormTags.TITLE).assertIsFocused()
        }

    @Test
    fun `AC-36 typing a title reports it`() =
        runComposeUiTest {
            show(adding())

            onNodeWithTag(TaskFormTags.TITLE).performTextInput("Vask")

            assertEquals(listOf("title Vask"), taps)
        }

    @Test
    fun `AC-36 the title field shows the title`() =
        runComposeUiTest {
            show(adding(newForm.copy(title = "Vasketøj")))

            onNodeWithTag(TaskFormTags.TITLE).assertTextContains("Vasketøj")
        }

    @Test
    fun `AC-36 titles used before are offered and a tapped one is picked`() =
        runComposeUiTest {
            show(TaskFormState(form = newForm.copy(title = "Va"), recentTitles = listOf("Vande blomster", "Vasketøj")))

            assertTrue("Vande blomster" in onNodeWithTag(TaskFormTags.recent("Vande blomster")).shownText())
            onNodeWithTag(TaskFormTags.recent("Vasketøj")).performClick()

            assertEquals(listOf("pick title Vasketøj"), taps)
        }

    @Test
    fun `AC-36 the day chips are Today Tomorrow and Pick a day with Today preselected`() =
        runComposeUiTest {
            show(adding())

            val today = onNodeWithTag(TaskFormTags.day(DayChip.TODAY)).shownText()
            assertEquals(text(Res.string.task_form_day_today), today)
            val tomorrow = onNodeWithTag(TaskFormTags.day(DayChip.TOMORROW)).shownText()
            assertEquals(text(Res.string.task_form_day_tomorrow), tomorrow)
            assertTrue(text(Res.string.task_form_day_pick) in onNodeWithTag(TaskFormTags.day(DayChip.PICK)).shownText())
            onNodeWithTag(TaskFormTags.day(DayChip.TODAY)).assertIsSelected()
            onNodeWithTag(TaskFormTags.day(DayChip.TOMORROW)).assertIsNotSelected()
            onNodeWithTag(TaskFormTags.day(DayChip.PICK)).assertIsNotSelected()
        }

    @Test
    fun `AC-36 tapping a day chip reports it`() =
        runComposeUiTest {
            show(adding())

            onNodeWithTag(TaskFormTags.day(DayChip.TOMORROW)).performClick()

            assertEquals(listOf("chip TOMORROW"), taps)
        }

    @Test
    fun `AC-36 a picked day shows on the Pick a day chip`() =
        runComposeUiTest {
            show(TaskFormState(form = newForm.copy(day = FRIDAY), dayChip = DayChip.PICK))

            onNodeWithTag(TaskFormTags.day(DayChip.PICK)).assertIsSelected()
            onNodeWithTag(TaskFormTags.day(DayChip.TODAY)).assertIsNotSelected()
            assertTrue("18/12" in onNodeWithTag(TaskFormTags.day(DayChip.PICK)).shownText())
        }

    @Test
    fun `AC-36 the five type icons each carry their type's name`() =
        runComposeUiTest {
            show(adding())

            typeWords.forEach { (type, words) ->
                val shown = words(TaskFormTags.type(type))
                assertTrue(text(words) in shown, "$type: expected \"${text(words)}\" in \"$shown\"")
            }
        }

    @Test
    fun `AC-36 the five type icons sit in one row`() =
        runComposeUiTest {
            show(adding())

            val nodes = TaskType.entries.map { onNodeWithTag(TaskFormTags.type(it)).fetchSemanticsNode() }
            val tops = nodes.map { it.boundsInRoot.top }
            assertEquals(1, tops.toSet().size, "tops: $tops")
        }

    @Test
    fun `AC-36 the chosen type shows as chosen`() =
        runComposeUiTest {
            show(adding(newForm.withType(TaskType.HOUSEHOLD)))

            onNodeWithTag(TaskFormTags.type(TaskType.HOUSEHOLD)).assertIsSelected()
            onNodeWithTag(TaskFormTags.type(TaskType.OTHER)).assertIsNotSelected()
        }

    @Test
    fun `AC-36 tapping a type icon reports it`() =
        runComposeUiTest {
            show(adding())

            onNodeWithTag(TaskFormTags.type(TaskType.APPOINTMENT)).performClick()

            assertEquals(listOf("type APPOINTMENT"), taps)
        }

    @Test
    fun `AC-36 Add time and More show and the other fields wait behind them`() =
        runComposeUiTest {
            show(adding(newForm.copy(repeat = RepeatRuleDto.Daily)))

            assertTrue(text(Res.string.task_form_add_time) in words(TaskFormTags.ADD_TIME))
            assertTrue(text(Res.string.task_form_more) in words(TaskFormTags.MORE))
            onNodeWithTag(TaskFormTags.TIME).assertDoesNotExist()
            moreFields.forEach { onNodeWithTag(it).assertDoesNotExist() }
        }

    @Test
    fun `AC-36 tapping Add time reports it`() =
        runComposeUiTest {
            show(adding())

            onNodeWithTag(TaskFormTags.ADD_TIME).performClick()

            assertEquals(listOf("show time"), taps)
        }

    @Test
    fun `AC-36 the revealed time shows the task's time`() =
        runComposeUiTest {
            val fixed = newForm.copy(timeMode = TimeMode.FIXED_TIME, time = LocalTime(9, 30))
            show(TaskFormState(form = fixed, timeShown = true))

            assertTrue("09:30" in onNodeWithTag(TaskFormTags.TIME).shownText())
        }

    @Test
    fun `AC-36 the time can be taken away again`() =
        runComposeUiTest {
            val fixed = newForm.copy(timeMode = TimeMode.FIXED_TIME, time = LocalTime(9, 30))
            show(TaskFormState(form = fixed, timeShown = true))

            onNodeWithTag(TaskFormTags.CLEAR_TIME).performClick()

            assertEquals(listOf("time null"), taps)
        }

    @Test
    fun `AC-36 tapping More reports it`() =
        runComposeUiTest {
            show(adding())

            onNodeWithTag(TaskFormTags.MORE).performClick()

            assertEquals(listOf("show more"), taps)
        }

    @Test
    fun `AC-36 More shows every other field of a task`() =
        runComposeUiTest {
            show(moreOpen)

            moreFields.forEach { onNodeWithTag(it, useUnmergedTree = true).assertExists() }
        }

    @Test
    fun `AC-36 the two helper fields are not shown`() =
        runComposeUiTest {
            show(moreOpen.copy(timeShown = true))

            onAllNodes(hasText("hjælper", substring = true, ignoreCase = true)).assertCountEquals(0)
        }

    @Test
    fun `AC-36 the priority choices are Low Normal and High and a tapped one is reported`() =
        runComposeUiTest {
            show(moreOpen)

            assertEquals(text(Res.string.priority_low), onNodeWithTag(TaskFormTags.priority(Priority.LOW)).shownText())
            val normal = onNodeWithTag(TaskFormTags.priority(Priority.NORMAL)).shownText()
            assertEquals(text(Res.string.priority_normal), normal)
            onNodeWithTag(TaskFormTags.priority(Priority.NORMAL)).assertIsSelected()
            onNodeWithTag(TaskFormTags.priority(Priority.HIGH)).performScrollTo().performClick()

            val high = onNodeWithTag(TaskFormTags.priority(Priority.HIGH)).shownText()
            assertEquals(text(Res.string.priority_high), high)
            assertEquals(listOf(moreForm.copy(priority = Priority.HIGH)), changes)
        }

    @Test
    fun `AC-36 the energy choices are light medium and heavy and a tapped one is reported`() =
        runComposeUiTest {
            show(moreOpen)

            assertEquals(text(Res.string.task_form_energy_light), onNodeWithTag(TaskFormTags.energy(1)).shownText())
            assertEquals(text(Res.string.task_form_energy_medium), onNodeWithTag(TaskFormTags.energy(2)).shownText())
            assertEquals(text(Res.string.task_form_energy_heavy), onNodeWithTag(TaskFormTags.energy(3)).shownText())
            onNodeWithTag(TaskFormTags.energy(1)).assertIsSelected()
            onNodeWithTag(TaskFormTags.energy(3)).performScrollTo().performClick()

            assertEquals(listOf(moreForm.copy(energy = 3)), changes)
        }

    @Test
    fun `AC-36 the repeat choices are offered and Daily is reported`() =
        runComposeUiTest {
            show(adding().copy(moreShown = true))
            val expected =
                mapOf(
                    RepeatKind.NONE to Res.string.task_form_repeat_none,
                    RepeatKind.DAILY to Res.string.task_form_repeat_daily,
                    RepeatKind.WEEKDAYS to Res.string.task_form_repeat_weekdays,
                    RepeatKind.EVERY_N_DAYS to Res.string.task_form_repeat_every_n_days,
                    RepeatKind.MONTHLY to Res.string.task_form_repeat_monthly,
                    RepeatKind.YEARLY to Res.string.task_form_repeat_yearly,
                )
            assertEquals(RepeatKind.entries.toSet(), expected.keys)

            expected.forEach { (kind, words) ->
                assertTrue(text(words) in onNodeWithTag(TaskFormTags.repeat(kind)).shownText(), "$kind")
            }
            onNodeWithTag(TaskFormTags.repeat(RepeatKind.NONE)).assertIsSelected()
            onNodeWithTag(TaskFormTags.repeat(RepeatKind.DAILY)).performScrollTo().performClick()

            assertEquals(listOf(newForm.copy(repeat = RepeatRuleDto.Daily)), changes)
        }

    @Test
    fun `AC-36 Yearly is reported as a yearly repeat`() =
        runComposeUiTest {
            show(adding().copy(moreShown = true))

            onNodeWithTag(TaskFormTags.repeat(RepeatKind.YEARLY)).performScrollTo().performClick()

            assertEquals(listOf(newForm.copy(repeat = RepeatRuleDto.Yearly)), changes)
        }

    @Test
    fun `AC-36 the Anchored switch is reported`() =
        runComposeUiTest {
            show(moreOpen)

            onNodeWithTag(TaskFormTags.ANCHORED).performScrollTo().performClick()

            assertEquals(listOf(moreForm.copy(anchored = true)), changes)
        }

    @Test
    fun `AC-36 the Private switch is reported`() =
        runComposeUiTest {
            show(moreOpen)

            onNodeWithTag(TaskFormTags.PRIVATE).performScrollTo().performClick()

            assertEquals(listOf(moreForm.copy(private = true)), changes)
        }

    @Test
    fun `AC-36 the auto-move switch turns auto-move off for this task`() =
        runComposeUiTest {
            show(moreOpen)

            onNodeWithTag(TaskFormTags.AUTO_MOVE).performScrollTo().performClick()

            assertEquals(listOf(moreForm.copy(autoMoveOff = true)), changes)
        }

    @Test
    fun `AC-36 a typed note is reported`() =
        runComposeUiTest {
            show(moreOpen)

            onNodeWithTag(TaskFormTags.NOTE).performScrollTo().performTextInput("Husk poser")

            assertEquals(listOf(moreForm.copy(note = "Husk poser")), changes)
        }

    @Test
    fun `AC-36 a typed duration is reported in minutes`() =
        runComposeUiTest {
            show(moreOpen)

            onNodeWithTag(TaskFormTags.DURATION).performScrollTo().performTextReplacement("45")

            assertEquals(listOf(moreForm.copy(durationMinutes = 45)), changes)
        }

    @Test
    fun `AC-36 Save shows and is reported`() =
        runComposeUiTest {
            show(adding(newForm.copy(title = "Støvsuge")))

            assertTrue(text(Res.string.task_form_save) in words(TaskFormTags.SAVE))
            onNodeWithTag(TaskFormTags.SAVE).performClick()

            assertEquals(listOf("save"), taps)
        }

    @Test
    fun `AC-36 says why a form cannot be saved`() =
        runComposeUiTest {
            val problems = FormProblem.entries.toSet()
            show(TaskFormState(form = newForm.copy(day = null), dayChip = DayChip.PICK, problems = problems))

            val shown = onNodeWithTag(TaskFormTags.PROBLEM).shownText()
            listOf(
                Res.string.task_form_title_missing,
                Res.string.task_form_title_too_long,
                Res.string.task_form_day_missing,
                Res.string.task_form_note_too_long,
            ).forEach { assertTrue(text(it) in shown, "expected \"${text(it)}\" in \"$shown\"") }
        }

    @Test
    fun `AC-36 no reason shows while there is none`() =
        runComposeUiTest {
            show(adding())

            onNodeWithTag(TaskFormTags.PROBLEM).assertDoesNotExist()
        }

    @Test
    fun `AC-36 the sheet can be closed`() =
        runComposeUiTest {
            show(adding())

            onNodeWithTag(TaskFormTags.CLOSE).performClick()

            assertEquals(listOf("close"), taps)
        }

    @Test
    fun `AC-37 the edit sheet is headed Edit task`() =
        runComposeUiTest {
            show(adding(newForm.copy(scope = FormScope.SERIES, title = "Vasketøj")))

            assertEquals(text(Res.string.task_form_edit), onNodeWithTag(TaskFormTags.HEADING).shownText())
        }

    @Test
    fun `AC-48 the Only this time sheet says it changes only this time`() =
        runComposeUiTest {
            show(adding(newForm.copy(scope = FormScope.ONCE, repeatDate = TODAY, title = "Gåtur")))

            assertEquals(text(Res.string.task_form_edit_once), onNodeWithTag(TaskFormTags.HEADING).shownText())
        }

    @Test
    fun `AC-37 Edit on a repeating task asks Only this time or This and all later times`() =
        runComposeUiTest {
            show(TaskFormState(askScopeFor = "occ-walk"))

            val question = onNodeWithTag(TaskFormTags.SCOPE_QUESTION).shownText()
            assertTrue(text(Res.string.task_form_scope_question) in question, question)
            assertTrue(text(Res.string.task_form_only_this_time) in words(TaskFormTags.ONLY_THIS_TIME))
            assertTrue(text(Res.string.task_form_all_later_times) in words(TaskFormTags.ALL_LATER_TIMES))
            onNodeWithTag(TaskFormTags.TITLE).assertDoesNotExist()
        }

    @Test
    fun `AC-37 the answers to the Edit question are reported`() =
        runComposeUiTest {
            show(TaskFormState(askScopeFor = "occ-walk"))

            onNodeWithTag(TaskFormTags.ONLY_THIS_TIME).performClick()
            onNodeWithTag(TaskFormTags.ALL_LATER_TIMES).performClick()

            assertEquals(listOf("scope ONCE", "scope SERIES"), taps)
        }

    @Test
    fun `AC-37 moving an Anchored task only this time asks to unanchor it`() =
        runComposeUiTest {
            val move = Action.MoveByHand("", "task-medicine", TODAY, FRIDAY, LocalTime(20, 0))
            val ask = FormSave.AskUnanchor("task-medicine", "Medicin", null, move)
            val form = newForm.copy(scope = FormScope.ONCE, repeatDate = TODAY, title = "Medicin", day = FRIDAY)
            show(TaskFormState(form = form, dayChip = DayChip.PICK, askUnanchor = ask))

            val question = onNodeWithTag(TaskFormTags.UNANCHOR_QUESTION).shownText()
            assertTrue(text(Res.string.week_ask_unanchor, "Medicin") in question, question)
            assertTrue(text(Res.string.week_unanchor_yes) in words(TaskFormTags.UNANCHOR_YES))
            assertTrue(text(Res.string.week_unanchor_no) in words(TaskFormTags.UNANCHOR_NO))
            onNodeWithTag(TaskFormTags.UNANCHOR_YES).performClick()
            onNodeWithTag(TaskFormTags.UNANCHOR_NO).performClick()

            assertEquals(listOf("unanchor true", "unanchor false"), taps)
        }

    @Test
    fun `AC-37 an edit form for another day shows that day`() =
        runComposeUiTest {
            val form = newForm.copy(scope = FormScope.SERIES, day = WEDNESDAY)
            show(TaskFormState(form = form, dayChip = DayChip.TOMORROW))

            onNodeWithTag(TaskFormTags.day(DayChip.TOMORROW)).assertIsSelected()
        }
}
