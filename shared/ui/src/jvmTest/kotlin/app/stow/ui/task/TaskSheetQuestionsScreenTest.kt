package app.stow.ui.task

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import app.stow.api.Action
import app.stow.api.ChangeFeed
import app.stow.api.OccurrenceOverridesDto
import app.stow.api.RepeatRuleDto
import app.stow.api.TaskDto
import app.stow.client.auth.TokenStore
import app.stow.client.net.StowApi
import app.stow.client.store.DriverFactory
import app.stow.client.store.FeedKind
import app.stow.client.store.SqlDelightStore
import app.stow.client.sync.ActionQueue
import app.stow.client.sync.SyncEngine
import app.stow.ui.TaskSheetRoot
import app.stow.ui.helper.choose
import app.stow.ui.helper.isShown
import app.stow.ui.helper.says
import app.stow.ui.next.NextFixtures.TODAY
import app.stow.ui.next.NextFixtures.at
import app.stow.ui.next.NextFixtures.copyOf
import app.stow.ui.next.NextFixtures.occurrenceOf
import app.stow.ui.next.NextFixtures.openTask
import app.stow.ui.next.NextTags
import app.stow.ui.next.StoredSnoozes
import app.stow.ui.theme.StowTheme
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respondError
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * Slice 003 T-40, second part (AC-37a, with AC-37, AC-39, AC-42 and AC-43): Delete, Anchor, Unanchor, Make private and
 * Make shared ask before anything is done; Done, Postpone, Edit and History do not. The whole sheet as the app shows
 * it, [TaskSheetRoot], over the real sync engine on a phone without network. Where the buttons are is in
 * [TaskSheetButtonsScreenTest], the state holder in [TaskSheetQuestionFlowTest], and the question at 200 percent font
 * size in `FontScaleTest`.
 *
 * API: [TaskSheetTags] gains `QUESTION` (the dialog, one at a time), `QUESTION_CONFIRM` and `QUESTION_CANCEL` (the way
 * back). `TaskSheetActions` reports `ask`, `confirmQuestion` and `closeQuestion`.
 *
 * New Danish strings for the owner to read, `task_sheet_ask_*`: the texts of [asking] below. Those of Delete, "Alle
 * gange bliver slettet." and "Nej, gå tilbage" are there already (`checkin_let_go_*`, `helper_delete_all_times`,
 * `helper_question_back`).
 *
 * Readings:
 * - All five change the whole task, so a question names the task and not what this one time of it is called.
 * - While a question is open nothing outside it can be chosen, also not with a screen reader.
 * - Escape on a keyboard is a way back too, as in the helper's app.
 */
@OptIn(ExperimentalTestApi::class)
class TaskSheetQuestionsScreenTest {
    /** A [button] in the sheet of [task] that asks [question], which has [about] below it, and then does [done]. */
    private class Asking(
        val task: TaskDto,
        val button: String,
        val question: String,
        val about: String?,
        val answers: Pair<String, String>,
        val done: Action,
    )

    private val laundry = openTask("laundry", "Vasketøj")
    private val diary = openTask("diary", "Dagbog").copy(anchored = true, private = true)
    private val walk = openTask("walk", "Gåtur", repeat = RepeatRuleDto.Daily)
    private val back = "Nej, gå tilbage"

    private val delete =
        Asking(
            laundry,
            TaskSheetTags.DELETE,
            "Vil du slette Vasketøj?",
            null,
            "Ja, slet den" to "Nej, behold den",
            Action.DeleteTask("", laundry.id),
        )
    private val anchor =
        Asking(
            laundry,
            TaskSheetTags.ANCHOR,
            "Vil du forankre Vasketøj?",
            "Så bliver den på sin dag, og Stow flytter den ikke.",
            "Ja, forankr" to back,
            Action.EditTask("", laundry.copy(anchored = true)),
        )
    private val makePrivate =
        Asking(
            laundry,
            TaskSheetTags.MAKE_PRIVATE,
            "Vil du gøre Vasketøj privat?",
            "Så kan din hjælper ikke se den.",
            "Ja, gør privat" to back,
            Action.EditTask("", laundry.copy(private = true)),
        )
    private val asking =
        listOf(
            delete,
            anchor,
            Asking(
                diary,
                TaskSheetTags.UNANCHOR,
                "Vil du fjerne forankringen af Dagbog?",
                "Så må Stow flytte den.",
                "Ja, fjern forankring" to back,
                Action.Unanchor("", diary.id),
            ),
            makePrivate,
            Asking(
                diary,
                TaskSheetTags.MAKE_SHARED,
                "Vil du dele Dagbog?",
                "Så kan din hjælper se den.",
                "Ja, gør delt" to back,
                Action.EditTask("", diary.copy(private = false)),
            ),
        )

    // ---- The app's task sheet on a phone ------------------------------------------

    private object SignedIn : TokenStore {
        override suspend fun get() = "session"

        override suspend fun set(token: String) = Unit

        override suspend fun clear() = Unit
    }

    /** 15:00 in Copenhagen on [TODAY]. */
    private object Afternoon : Clock {
        override fun now() = Instant.parse("2026-12-15T14:00:00Z")
    }

    /** The phone's copy of the plan, and what the sheet hands over to. */
    private inner class Phone {
        private val store = SqlDelightStore(DriverFactory().createDriver())
        private val server = MockEngine { respondError(HttpStatusCode.ServiceUnavailable) }
        private val api = StowApi("https://stow.example.org", SignedIn, server)
        val engine = SyncEngine(store, ActionQueue(store, Afternoon), api, Afternoon)
        val edits = mutableListOf<String>()
        val histories = mutableListOf<String>()
        val flow =
            TaskSheetFlow(
                engine.plan,
                { at(15, 0) },
                engine::enqueue,
                engine::cancel,
                StoredSnoozes(store, TimeZone.of("Europe/Copenhagen")),
                { edits += it },
                { histories += it },
            )

        /** Everything waiting to be sent, without the ids it got. */
        val queued: List<Action>
            get() = runBlocking { store.pendingActions() }.map { it.action.withoutId() }

        init {
            val walkWithBo = occurrenceOf(walk).copy(overrides = OccurrenceOverridesDto(title = "Gåtur med Bo"))
            val occurrences = listOf(occurrenceOf(laundry), occurrenceOf(diary), walkWithBo)
            val tasks = listOf(laundry, diary, walk)
            val feed = ChangeFeed(1, tasks, occurrences, emptyList(), copyOf().settings, emptyList())
            runBlocking {
                store.applyFeed(feed, FeedKind.SNAPSHOT, Afternoon.now())
                engine.load()
            }
        }
    }

    private fun Action.withoutId(): Action =
        when (this) {
            is Action.DeleteTask -> copy(clientActionId = "")
            is Action.EditTask -> copy(clientActionId = "")
            is Action.Unanchor -> copy(clientActionId = "")
            is Action.MarkDone -> copy(clientActionId = "")
            else -> this
        }

    private fun onSheet(
        task: TaskDto = laundry,
        test: ComposeUiTest.(Phone) -> Unit,
    ) = runComposeUiTest {
        val phone = Phone()
        setContent {
            StowTheme {
                Box(Modifier.size(PHONE_WIDTH.dp, PHONE_HEIGHT.dp).testTag(PAGE)) {
                    TaskSheetRoot(phone.flow, phone.engine)
                }
            }
        }
        open(phone, task)
        test(phone)
    }

    private fun ComposeUiTest.open(
        phone: Phone,
        task: TaskDto,
    ) {
        runOnIdle { assertTrue(phone.flow.openOccurrence("occ-" + task.id.removePrefix("task-"))) }
        waitForIdle()
    }

    /** Runs [test] for each of the buttons that ask, with its question open. */
    private fun onEachQuestion(test: ComposeUiTest.(Phone, Asking) -> Unit) =
        asking.forEach { each ->
            onSheet(each.task) { phone ->
                choose(each.button)
                assertTrue(isShown(TaskSheetTags.QUESTION), "${each.button} did not ask")
                test(phone, each)
            }
        }

    private fun ComposeUiTest.press(
        tag: String,
        key: Key,
    ) {
        onNodeWithTag(tag).performKeyInput { pressKey(key) }
        waitForIdle()
    }

    /** A change that reaches the plan while the sheet is open. */
    private fun ComposeUiTest.arrive(
        phone: Phone,
        change: Action,
    ) {
        runOnIdle { runBlocking { phone.engine.enqueue(change) } }
        waitForIdle()
    }

    // ---- The question -------------------------------------------------------------

    @Test
    fun `AC-37a AC-42 each question names the task and says what will happen and nothing is done yet`() =
        onEachQuestion { phone, each ->
            val said = says(TaskSheetTags.QUESTION)
            listOfNotNull(each.question, each.about).forEach { assertTrue(it in said, "\"$it\" is not in: $said") }
            val answers = says(TaskSheetTags.QUESTION_CONFIRM).trim() to says(TaskSheetTags.QUESTION_CANCEL).trim()
            assertEquals(each.answers, answers)
            assertEquals(emptyList(), phone.queued, each.button)
        }

    @Test
    fun `AC-37a Delete of a repeating task says that all times go and names the whole task`() {
        val allTimes = "Alle gange bliver slettet."
        onSheet(walk) {
            choose(TaskSheetTags.DELETE)
            val said = says(TaskSheetTags.QUESTION)
            assertTrue("Vil du slette Gåtur?" in said && allTimes in said, said)
            choose(TaskSheetTags.QUESTION_CANCEL)

            choose(TaskSheetTags.ANCHOR)
            assertTrue("Vil du forankre Gåtur?" in says(TaskSheetTags.QUESTION), says(TaskSheetTags.QUESTION))
            assertFalse(allTimes in says(TaskSheetTags.QUESTION), "nothing is deleted")
        }
        onSheet(laundry) {
            choose(TaskSheetTags.DELETE)
            assertFalse(allTimes in says(TaskSheetTags.QUESTION), "it is there once")
        }
    }

    @Test
    fun `AC-37a AC-43 nothing outside an open question can be chosen`() =
        onEachQuestion { _, each ->
            val controls = onAllNodes(hasClickAction()).fetchSemanticsNodes()
            val tags = controls.map { it.config.getOrNull(SemanticsProperties.TestTag) }
            val answers = setOf(TaskSheetTags.QUESTION_CONFIRM, TaskSheetTags.QUESTION_CANCEL)
            assertEquals(answers, tags.toSet(), each.button)
        }

    @Test
    fun `AC-37a a yes does it once`() =
        onEachQuestion { phone, each ->
            choose(TaskSheetTags.QUESTION_CONFIRM)

            assertFalse(isShown(TaskSheetTags.QUESTION), each.button)
            assertEquals(listOf(each.done), phone.queued)
            assertEquals(each == delete, isShown(TaskSheetTags.UNDO), "Undo after ${each.button}")
        }

    @Test
    fun `AC-37a AC-39 after a confirmed Delete Undo brings the task back`() =
        onSheet { phone ->
            choose(TaskSheetTags.DELETE)
            choose(TaskSheetTags.QUESTION_CONFIRM)
            assertFalse(isShown(TaskSheetTags.SHEET))

            choose(TaskSheetTags.UNDO)

            assertEquals(emptyList(), phone.queued)
            assertTrue(laundry in assertNotNull(phone.engine.plan.value).tasks)
        }

    // ---- The way back -------------------------------------------------------------

    @Test
    fun `AC-37a the way back has the focus so a second Enter does nothing to the task`() =
        asking.forEach { each ->
            onSheet(each.task) { phone ->
                onNodeWithTag(each.button).performScrollTo().requestFocus()
                press(each.button, Key.Enter)
                onNodeWithTag(TaskSheetTags.QUESTION_CANCEL).assertIsFocused()

                press(TaskSheetTags.QUESTION_CANCEL, Key.Enter)
                assertFalse(isShown(TaskSheetTags.QUESTION), each.button)
                onNodeWithTag(each.button).assertIsFocused()
                assertEquals(emptyList(), phone.queued, each.button)
            }
        }

    @Test
    fun `AC-37a the way back Escape and a press on the dimmed area all lead back to the button`() {
        val waysBack =
            mapOf<String, ComposeUiTest.() -> Unit>(
                "the way back" to { choose(TaskSheetTags.QUESTION_CANCEL) },
                "Escape" to { press(TaskSheetTags.QUESTION, Key.Escape) },
                "a press beside it" to {
                    onNodeWithTag(PAGE).performTouchInput { click(Offset(BESIDE, BESIDE)) }
                    waitForIdle()
                },
            )
        onEachQuestion { phone, each ->
            waysBack.entries.forEachIndexed { index, (name, goBack) ->
                if (index > 0) choose(each.button)
                onNodeWithTag(TaskSheetTags.QUESTION_CANCEL).assertIsFocused()
                goBack()
                val why = "${each.button}, $name"
                assertFalse(isShown(TaskSheetTags.QUESTION), why)
                assertTrue(isShown(TaskSheetTags.SHEET), "$why: the sheet closed too")
                onNodeWithTag(each.button).assertIsFocused().assertIsDisplayed()
                assertEquals(emptyList(), phone.queued, why)
            }
        }
    }

    // ---- The task goes or changes while a question is open ------------------------

    @Test
    fun `AC-37a the question closes when its task is gone and nothing is sent`() =
        onEachQuestion { phone, each ->
            val deleted = Action.DeleteTask("", each.task.id)
            arrive(phone, deleted)

            assertFalse(isShown(TaskSheetTags.QUESTION), each.button)
            assertEquals(listOf<Action>(deleted), phone.queued, each.button)
        }

    @Test
    fun `AC-37a a yes to what has been done meanwhile sends nothing more`() =
        onEachQuestion { phone, each ->
            if (each == delete) return@onEachQuestion
            arrive(phone, each.done)
            choose(TaskSheetTags.QUESTION_CONFIRM)

            assertFalse(isShown(TaskSheetTags.QUESTION), each.button)
            assertEquals(listOf(each.done), phone.queued, each.button)
        }

    @Test
    fun `AC-37a a question does not come back with the next sheet`() =
        onSheet { phone ->
            choose(TaskSheetTags.DELETE)
            open(phone, diary)

            assertFalse(isShown(TaskSheetTags.QUESTION))
            assertTrue("Dagbog" in says(TaskSheetTags.TITLE))
        }

    // ---- The buttons that do not ask ----------------------------------------------

    @Test
    fun `AC-37a Done is done in one press`() =
        onSheet { phone ->
            choose(TaskSheetTags.DONE)

            assertFalse(isShown(TaskSheetTags.QUESTION) || isShown(TaskSheetTags.SHEET))
            assertTrue(isShown(TaskSheetTags.UNDO))
            assertEquals(listOf<Action>(Action.MarkDone("", laundry.id, TODAY)), phone.queued)
        }

    @Test
    fun `AC-37a Postpone Edit and History open their own in one press`() =
        onSheet { phone ->
            choose(TaskSheetTags.POSTPONE)
            assertFalse(isShown(TaskSheetTags.QUESTION))
            assertTrue(isShown(NextTags.SKIP))
            runOnIdle { phone.flow.closePostpone() }

            open(phone, laundry)
            choose(TaskSheetTags.EDIT)
            assertEquals(listOf("occ-laundry"), phone.edits)

            open(phone, laundry)
            choose(TaskSheetTags.HISTORY)
            assertEquals(listOf(laundry.id), phone.histories)
            assertFalse(isShown(TaskSheetTags.QUESTION))
            assertEquals(emptyList(), phone.queued)
        }

    private companion object {
        const val PAGE = "page"
        const val PHONE_WIDTH = 360
        const val PHONE_HEIGHT = 720

        /** From the corner of the page, where no sheet lies. */
        const val BESIDE = 5f
    }
}
