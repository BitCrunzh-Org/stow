package app.stow.ui.helper

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.runComposeUiTest
import app.stow.api.RejectReason
import app.stow.api.helper.HandledRequest
import app.stow.api.helper.HandledTaskDto
import app.stow.api.helper.HelperAlertDto
import app.stow.api.helper.HelperOccurrenceDto
import app.stow.api.helper.HelperPlan
import app.stow.api.helper.HelperSlidingDto
import app.stow.api.helper.HelperTaskDto
import app.stow.api.helper.HelperWaitingDto
import app.stow.client.helper.HelperArea
import app.stow.client.helper.HelperPlanState
import app.stow.client.helper.HelperSendResult
import app.stow.domain.OccurrenceStatus
import app.stow.domain.helper.AlertEnd
import app.stow.domain.helper.AlertKind
import app.stow.ui.helper.HelperScreenFixtures.TODAY
import app.stow.ui.helper.HelperScreenFixtures.TUESDAY
import app.stow.ui.helper.HelperScreenFixtures.shown
import app.stow.ui.resources.Res
import app.stow.ui.resources.helper_alert_done
import app.stow.ui.resources.helper_alert_done_by_at_risk
import app.stow.ui.resources.helper_alert_done_day
import app.stow.ui.resources.helper_alert_late
import app.stow.ui.resources.helper_alert_late_day
import app.stow.ui.resources.helper_alert_not_done
import app.stow.ui.resources.helper_alert_sliding
import app.stow.ui.resources.helper_alert_waiting
import app.stow.ui.resources.helper_attention_handled
import app.stow.ui.resources.helper_attention_handled_name
import app.stow.ui.resources.helper_attention_none
import app.stow.ui.resources.helper_attention_not_allowed
import app.stow.ui.resources.helper_send_no_answer
import app.stow.ui.resources.helper_send_not_allowed
import app.stow.ui.resources.helper_send_refused
import app.stow.ui.resources.helper_statistics_moved
import app.stow.ui.resources.waiting_since
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import org.jetbrains.compose.resources.getPluralString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/**
 * Slice 005 T-21, second part (AC-23, AC-35, AC-36, AC-20, AC-21, AC-22, AC-44): the Attention area, at 11:00 on Monday
 * 14 December 2026. Which rows there are and their order is in `HelperAttentionViewTest`, the sending in
 * `HelperHandledTest`, and both together in [HelperAppTest].
 *
 * API: `HelperFrame` gains `sendHandled: suspend (HandledRequest) -> HelperSendResult` after `sendSettings`, given
 * `HelperActionSender.markHandled`. [HelperTags] gains the rows `alert(id: Long)` (open or done),
 * `attentionWaiting(taskId, repeatDate)` and `attentionSliding(taskId, repeatDate)`; `handled(row: String)`, the
 * button that belongs to the row with that tag and stands beside it, not in it; `ATTENTION_NONE` and
 * `ATTENTION_NOT_ALLOWED`. What was not marked is said in `SEND_PROBLEM`.
 *
 * Danish strings for the owner to read; `%1$s` is the title as the user wrote it, days are as "tirsdag 8/12":
 * - `helper_alert_late` ("%1$s kl. %2$s er ikke markeret som udført endnu.")
 * - `helper_alert_late_day` ("%1$s %2$s kl. %3$s er ikke markeret som udført endnu.")
 * - `helper_alert_not_done` ("%1$s blev ikke til noget %2$s. Der skal måske findes en ny tid.")
 * - `helper_alert_waiting` ("%1$s venter på plads i planen.")
 * - `helper_alert_done_by_at_risk` ("%1$s (senest %2$s) ligger %3$s, som nu er over kapacitet.")
 * - `helper_alert_sliding` ("%1$s bliver ved med at glide.")
 * - `helper_alert_done` ("Udført kl. %1$s") and `helper_alert_done_day` ("Udført %1$s kl. %2$s"), below the title
 * - `helper_attention_handled` ("Håndteret") and `helper_attention_handled_name` ("Markér %1$s som håndteret"), what
 *   the button shows and what a screen reader says of it
 * - `helper_attention_none` ("Der er ikke noget, der har brug for dig lige nu.")
 * - `helper_attention_not_allowed` ("Du har ikke adgang til beskeder eller ventelisten lige nu.")
 *
 * Readings:
 * - Alerts, waiting and sliding tasks are one list in the order of `HelperAttentionView`, grouped or not.
 * - A weekday is followed by its date, as in the other areas, but in lower case inside a sentence. A Late or done
 *   alert names the day only when it is not today.
 * - The spec writes 10.35 and the other areas 10:35. The tests take both; one way for the whole app is a matter of its
 *   own.
 * - A waiting task has the words of its alert and since when, in the phone's "Venter siden 12/12"; one that has no such
 *   day leaves that out. A sliding task has the words of its alert and "Flyttet 4 gange". An alert says only its
 *   sentence, also when it stands for the task on the list.
 * - Nobody has asked the helper about the sliding tasks here; answering is in [HelperSlidingAnswerScreenTest].
 * - The row stays until a plan without it comes, which is asked for at once after the answer. A failure is said until
 *   the same row is tried again, and the focus stays on the button.
 * - When a row marked Handled with the keyboard goes, the focus goes to Handled of the row that took its place, else of
 *   the one before, and to the page's heading when none is left.
 * - A row opens the task at the time it is about. When that time is no longer in the plan, as for an appointment last
 *   week, the row is not a button; Handled is still there.
 * - The line for a helper without access shows only when alerts, waiting and sliding are all kept from the helper.
 *   With access to one of them and nothing in it, the calm line shows.
 */
@OptIn(ExperimentalTestApi::class)
class HelperAttentionScreenTest {
    private val fixtures = HelperScreenFixtures
    private val sunday = LocalDate(2026, 12, 13)
    private val lastTuesday = LocalDate(2026, 12, 8)
    private val friday = LocalDate(2026, 12, 18)

    private val medicine = fixtures.medicine
    private val shopping = fixtures.shopping
    private val dentist = fixtures.dentist
    private val tidy = fixtures.tidy
    private val laundry = fixtures.laundry
    private val photos = fixtures.call.copy(id = "photos", title = "Sortér fotos")
    private val letter = fixtures.call.copy(id = "letter", title = "Skriv til kommunen")
    private val form = fixtures.walk.copy(id = "form", title = "Boligskema", doneBy = friday)

    private val late = alert(9, AlertKind.LATE, medicine).copy(date = TODAY, time = medicine.time)
    private val notDone = alert(8, AlertKind.NOT_DONE, dentist, lastTuesday).copy(date = lastTuesday)
    private val waits = alert(7, AlertKind.WAITING, photos)
    private val atRisk = alert(6, AlertKind.DONE_BY_AT_RISK, form).copy(date = friday, doneBy = friday)
    private val slides = alert(5, AlertKind.KEEPS_SLIDING, tidy)
    private val done = alert(4, AlertKind.LATE, shopping).doneAt("2026-12-14T09:35:00Z")

    /** The letter and the laundry have no alert; the photos and tidying up have one that stands for them. */
    private val plan =
        fixtures.plan.copy(
            tasks = listOf(medicine, shopping, dentist, tidy, laundry, photos, letter, form),
            occurrences =
                listOf(
                    on(TODAY, medicine),
                    on(TODAY, shopping, OccurrenceStatus.DONE),
                    on(TUESDAY, dentist),
                    on(TODAY, tidy),
                    on(TUESDAY, laundry),
                    on(friday, form),
                ),
            alerts = listOf(late, notDone, waits, atRisk, slides, done),
            waiting =
                listOf(
                    HelperWaitingDto(photos.id, TODAY, LocalDateTime(2026, 12, 14, 8, 0), overrides = null),
                    HelperWaitingDto(letter.id, TODAY, LocalDateTime(2026, 12, 12, 22, 0), overrides = null),
                ),
            sliding = listOf(HelperSlidingDto(tidy.id, TODAY, 3), HelperSlidingDto(laundry.id, TODAY, 4)),
        )

    private val letterRow = HelperTags.attentionWaiting(letter.id, TODAY)
    private val laundryRow = HelperTags.attentionSliding(laundry.id, TODAY)
    private val rows =
        listOf(late, notDone, waits, atRisk, slides).map { HelperTags.alert(it.id) } +
            listOf(letterRow, laundryRow, HelperTags.alert(done.id))

    /** An alert with a higher [id] is newer. */
    private fun alert(
        id: Long,
        kind: AlertKind,
        task: HelperTaskDto,
        repeatDate: LocalDate = TODAY,
    ) = HelperAlertDto(
        id = id,
        kind = kind,
        taskId = task.id,
        repeatDate = repeatDate,
        title = task.title,
        madeAt = Instant.parse("2026-12-14T07:00:00Z") + id.toInt().minutes,
    )

    private fun HelperAlertDto.doneAt(instant: String) =
        copy(closedAt = Instant.parse(instant), end = AlertEnd.DONE, date = TODAY, time = shopping.time)

    private fun on(
        date: LocalDate,
        task: HelperTaskDto,
        status: OccurrenceStatus = OccurrenceStatus.PLANNED,
    ) = HelperOccurrenceDto(task.id, TODAY, date, task.time, status, false, false, null)

    /** The page as it opens, without choosing an area. */
    private fun onAttention(
        plan: HelperPlan = this.plan,
        test: ComposeUiTest.(HelperPage) -> Unit,
    ) = listOf(HelperPage.PHONE, HelperPage.WIDE).forEach { size ->
        runComposeUiTest {
            val page = HelperPage(this, size, shown(plan))
            page.now = fixtures.at(hour = 11)
            test(page.open())
        }
    }

    private fun ComposeUiTest.show(
        page: HelperPage,
        plan: HelperPlan,
    ) {
        page.state = shown(plan)
        waitForIdle()
    }

    /** What the node says, with every time written as 10:35. */
    private fun ComposeUiTest.saysWithColon(tag: String) = says(tag).replace(Regex("""\b(\d\d)\.(\d\d)\b"""), "$1:$2")

    private fun ComposeUiTest.assertSays(
        tag: String,
        vararg expected: String,
    ) = saysWithColon(tag).let { said -> expected.forEach { assertTrue(it in said, "\"$it\" is not in: $said") } }

    private fun ComposeUiTest.focusOn(tag: String) {
        onNodeWithTag(tag).performScrollTo().requestFocus()
        waitForIdle()
    }

    private fun ComposeUiTest.press(
        tag: String,
        key: Key,
    ) {
        onNodeWithTag(tag).performKeyInput { pressKey(key) }
        waitForIdle()
    }

    private fun moved(times: Int) = runBlocking { getPluralString(Res.plurals.helper_statistics_moved, times, times) }

    // ---- What is said ------------------------------------------------------------

    @Test
    fun `AC-22 AC-23 the helper view opens on Attention with everything that needs the helper in order`() =
        onAttention {
            onNodeWithTag(HelperTags.area(HelperArea.ATTENTION)).assertIsSelected()
            assertFalse(isShown(HelperTags.ATTENTION_NONE))
            assertFalse(isShown(HelperTags.COMING))
            val places = rows.map { onNodeWithTag(it).fetchSemanticsNode().positionInRoot.y }
            assertEquals(places.sorted(), places, "the rows are in another order")
        }

    @Test
    fun `AC-35 each kind of alert says its fact with the title and the day or time`() =
        onAttention {
            val expected =
                mapOf(
                    late to words(Res.string.helper_alert_late, "Medicin", "08:00"),
                    notDone to words(Res.string.helper_alert_not_done, "Tandlæge", "tirsdag 8/12"),
                    waits to words(Res.string.helper_alert_waiting, "Sortér fotos"),
                    atRisk to
                        words(Res.string.helper_alert_done_by_at_risk, "Boligskema", "fredag 18/12", "fredag 18/12"),
                    slides to words(Res.string.helper_alert_sliding, "Ryd op"),
                )
            expected.forEach { (alert, sentence) -> assertSays(HelperTags.alert(alert.id), sentence) }
        }

    @Test
    fun `AC-35 a late alert from another day names that day`() =
        onAttention(plan.copy(alerts = listOf(late.copy(date = sunday, repeatDate = sunday)))) {
            val expected = words(Res.string.helper_alert_late_day, "Medicin", "søndag 13/12", "08:00")
            assertSays(HelperTags.alert(late.id), expected)
        }

    @Test
    fun `AC-23 a waiting task says since when and a sliding one how many times it moved`() =
        onAttention { page ->
            val letterWaits = words(Res.string.helper_alert_waiting, letter.title)
            assertSays(letterRow, letterWaits, words(Res.string.waiting_since, "12/12"))
            assertSays(laundryRow, words(Res.string.helper_alert_sliding, laundry.title), moved(4))

            val noDay = HelperWaitingDto(letter.id, TODAY, waitingSince = null, overrides = null)
            show(page, plan.copy(waiting = listOf(noDay)))
            assertSays(letterRow, letterWaits)
            assertFalse(words(Res.string.waiting_since, "").trim() in says(letterRow))
        }

    @Test
    fun `AC-36 a done alert says when in the user's time zone and the day when that is not today`() {
        val after = done.copy(id = 3).doneAt("2026-12-13T23:35:00Z")
        val before = done.copy(id = 2).doneAt("2026-12-13T22:35:00Z")
        onAttention(plan.copy(alerts = listOf(done, after, before))) {
            assertSays(HelperTags.alert(done.id), shopping.title, words(Res.string.helper_alert_done, "10:35"))
            assertSays(HelperTags.alert(after.id), words(Res.string.helper_alert_done, "00:35"))
            val sundayWords = words(Res.string.helper_alert_done_day, "søndag 13/12", "23:35")
            assertSays(HelperTags.alert(before.id), sundayWords)
        }
    }

    @Test
    fun `AC-23 with nothing that needs the helper it says so calmly`() =
        onAttention(plan.copy(alerts = emptyList(), waiting = emptyList(), sliding = emptyList())) { page ->
            assertEquals(words(Res.string.helper_attention_none), says(HelperTags.ATTENTION_NONE).trim())
            assertFalse(isShown(HelperTags.ATTENTION_NOT_ALLOWED))

            show(page, plan.copy(alerts = null, waiting = emptyList(), sliding = emptyList()))
            assertTrue(isShown(HelperTags.ATTENTION_NONE), "waiting and sliding tasks may still be seen")
            show(page, plan.copy(alerts = emptyList(), waiting = null, sliding = null))
            assertTrue(isShown(HelperTags.ATTENTION_NONE), "alerts may still be seen")
        }

    @Test
    fun `AC-20 a helper who may see none of it is told so in another line`() =
        onAttention(plan.copy(alerts = null, waiting = null, sliding = null)) { page ->
            val notAllowed = words(Res.string.helper_attention_not_allowed)
            assertEquals(notAllowed, says(HelperTags.ATTENTION_NOT_ALLOWED).trim())
            assertFalse(isShown(HelperTags.ATTENTION_NONE))

            show(page, plan)
            assertFalse(isShown(HelperTags.ATTENTION_NOT_ALLOWED))
            assertTrue(isShown(letterRow))
        }

    @Test
    fun `AC-15 nothing of Attention is left on the page during a pause`() =
        onAttention { page ->
            page.state = HelperPlanState.Paused(TUESDAY)
            waitForIdle()

            assertEquals(emptyList(), rows.filter { isShown(it) })
            val said = pageSays()
            assertEquals(emptyList(), plan.tasks.map { it.title }.filter { it in said })
        }

    // ---- Handled -----------------------------------------------------------------

    @Test
    fun `AC-23 AC-36 each row is marked Handled with all it stands for and goes with the next plan`() =
        onAttention { page ->
            val photosToo = HandledRequest(alerts = listOf(waits.id), waiting = listOf(HandledTaskDto("photos", TODAY)))
            val laundryOnly = HandledRequest(sliding = listOf(HandledTaskDto(laundry.id, TODAY)))
            choose(HelperTags.handled(HelperTags.alert(waits.id)))
            choose(HelperTags.handled(laundryRow))
            choose(HelperTags.handled(HelperTags.alert(done.id)))
            assertEquals(listOf(photosToo, laundryOnly, HandledRequest(alerts = listOf(done.id))), page.handledSent)
            assertEquals(emptyList(), page.sent, "nothing is changed in the user's plan")

            val waiting = plan.waiting.orEmpty().map { it.copy(handled = it.taskId == photos.id) }
            val sliding = plan.sliding.orEmpty().filter { it.taskId != laundry.id }
            show(page, plan.copy(alerts = plan.alerts.orEmpty() - waits - done, waiting = waiting, sliding = sliding))
            val gone = listOf(HelperTags.alert(waits.id), laundryRow, HelperTags.alert(done.id))
            assertEquals(rows - gone.toSet(), rows.filter { isShown(it) })
            assertFalse(isShown(HelperTags.SEND_PROBLEM))
        }

    @Test
    fun `AC-23 a double press is sent once and another row can be marked meanwhile`() =
        onAttention { page ->
            val gate = CompletableDeferred<Unit>()
            page.handledAnswer = {
                gate.await()
                HelperSendResult.Done
            }
            repeat(2) { choose(HelperTags.handled(letterRow)) }
            assertEquals(1, page.handledSent.size)
            assertTrue(isShown(letterRow), "the row went before the answer")

            choose(HelperTags.handled(laundryRow))
            assertEquals(2, page.handledSent.size)
            gate.complete(Unit)
            waitForIdle()
            assertFalse(isShown(HelperTags.SEND_PROBLEM))
        }

    @Test
    fun `AC-23 a failure keeps the row and the focus and is said until it is tried again`() =
        onAttention { page ->
            val button = HelperTags.handled(letterRow)
            val problems =
                mapOf(
                    HelperSendResult.NoAnswer to Res.string.helper_send_no_answer,
                    HelperSendResult.NoAccess to Res.string.helper_send_not_allowed,
                    HelperSendResult.Refused(RejectReason.NOT_APPLICABLE) to Res.string.helper_send_refused,
                )
            focusOn(button)
            problems.forEach { (result, expected) ->
                page.handledAnswer = { result }
                press(button, Key.Enter)
                assertTrue(isShown(letterRow), "$result")
                val said = onAllNodesWithTag(HelperTags.SEND_PROBLEM).fetchSemanticsNodes().map { it.says().trim() }
                assertEquals(listOf(words(expected)), said, "$result")
                onNodeWithTag(button).assertIsFocused()
            }

            page.handledAnswer = { HelperSendResult.Done }
            press(button, Key.Enter)
            assertFalse(isShown(HelperTags.SEND_PROBLEM))
            assertEquals(problems.size + 1, page.handledSent.size)
        }

    @Test
    fun `AC-44 the focus goes to the next row then the one before and last to the heading`() {
        val onlyAlerts = plan.copy(waiting = emptyList(), sliding = emptyList(), alerts = listOf(late, atRisk, done))
        onAttention(onlyAlerts) { page ->
            fun handle(
                alert: HelperAlertDto,
                vararg left: HelperAlertDto,
            ) {
                press(HelperTags.handled(HelperTags.alert(alert.id)), Key.Enter)
                show(page, onlyAlerts.copy(alerts = left.toList()))
            }

            focusOn(HelperTags.handled(HelperTags.alert(atRisk.id)))
            handle(atRisk, late, done)
            onNodeWithTag(HelperTags.handled(HelperTags.alert(done.id))).assertIsFocused()
            handle(done, late)
            onNodeWithTag(HelperTags.handled(HelperTags.alert(late.id))).assertIsFocused()
            handle(late)
            onNodeWithTag(HelperTags.HEADING).assertIsFocused()
            assertTrue(isShown(HelperTags.ATTENTION_NONE))
        }
    }

    // ---- Opening a task ----------------------------------------------------------

    @Test
    fun `AC-23 AC-44 a row opens its task as in Plan with the keyboard and the focus comes back`() =
        onAttention {
            val titles =
                mapOf(
                    HelperTags.alert(late.id) to medicine.title,
                    HelperTags.alert(waits.id) to photos.title,
                    letterRow to letter.title,
                    laundryRow to laundry.title,
                    HelperTags.alert(done.id) to shopping.title,
                )
            titles.forEach { (row, title) ->
                focusOn(row)
                press(row, Key.Enter)
                assertSays(HelperTags.DETAILS, title)

                press(HelperTags.DETAILS, Key.Escape)
                assertFalse(isShown(HelperTags.DETAILS))
                onNodeWithTag(row).assertIsFocused()
            }
        }

    @Test
    fun `AC-23 a row about a time that is no longer in the plan opens nothing and can be marked`() =
        onAttention { page ->
            val row = HelperTags.alert(notDone.id)
            onNodeWithTag(row).assertHasNoClickAction()

            choose(HelperTags.handled(row))
            assertEquals(listOf(HandledRequest(alerts = listOf(notDone.id))), page.handledSent)
        }

    // ---- New plans ---------------------------------------------------------------

    @Test
    fun `AC-21 AC-36 a new plan changes the rows while the page is open`() =
        onAttention { page ->
            val closed = late.copy(closedAt = Instant.parse("2026-12-14T09:50:00Z"), end = AlertEnd.DONE)
            val slidOn = plan.sliding.orEmpty().map { it.copy(moves = 5) }
            show(page, plan.copy(alerts = listOf(closed), waiting = emptyList(), sliding = slidOn))

            assertSays(HelperTags.alert(late.id), "Medicin", words(Res.string.helper_alert_done, "10:50"))
            assertSays(laundryRow, moved(5))
            assertFalse(isShown(letterRow))

            show(page, plan)
            assertEquals(rows, rows.filter { isShown(it) })
        }

    // ---- Keyboard, screen readers and width --------------------------------------

    @Test
    fun `AC-44 Tab goes from a row to its Handled button and on to the next row`() =
        onAttention {
            focusOn(letterRow)
            press(letterRow, Key.Tab)
            onNodeWithTag(HelperTags.handled(letterRow)).assertIsFocused()
            press(HelperTags.handled(letterRow), Key.Tab)
            onNodeWithTag(laundryRow).assertIsFocused()
        }

    /** The helper may do everything here, but only a question in the plan gives buttons that answer it (AC-39). */
    @Test
    fun `AC-44 each Handled button says which task it is for and there are no other controls`() =
        onAttention {
            val titles =
                listOf(medicine, dentist, photos, form, tidy, letter, laundry, shopping).map { it.title }
            rows.zip(titles).forEach { (row, title) ->
                val config = onNodeWithTag(HelperTags.handled(row)).fetchSemanticsNode().config
                val name = words(Res.string.helper_attention_handled_name, title)
                assertEquals(listOf(name), config.getOrNull(SemanticsProperties.ContentDescription))
                val shown = words(Res.string.helper_attention_handled).lowercase()
                assertTrue(title in name && shown in name.lowercase(), name)
            }

            val known =
                HelperArea.entries.map { HelperTags.area(it) } + HelperTags.SIGN_OUT +
                    (rows - HelperTags.alert(notDone.id)) + rows.map { HelperTags.handled(it) }
            val controls = onAllNodes(hasClickAction()).fetchSemanticsNodes()
            assertEquals(known.toSet(), controls.map { it.config.getOrNull(SemanticsProperties.TestTag) }.toSet())
        }

    @Test
    fun `AC-22 the area fits a phone and a wide page also with long titles`() {
        val long = "Vask tøj, hæng det op og læg det på plads i skabet i soveværelset ".repeat(3).trim()
        val longPlan =
            plan.copy(
                tasks = plan.tasks.map { it.copy(title = long) },
                alerts = plan.alerts.orEmpty().map { it.copy(title = long) },
            )
        onAttention(longPlan) {
            val page = onNodeWithTag(HelperTags.PAGE).fetchSemanticsNode().boundsInRoot
            val hasText = SemanticsMatcher.keyIsDefined(SemanticsProperties.Text)
            rows.flatMap { listOf(it, HelperTags.handled(it)) }.forEach { tag ->
                val whole = onNodeWithTag(tag).fetchSemanticsNode()
                val inside = hasText and hasAnyAncestor(hasTestTag(tag))
                val texts = onAllNodes(inside, useUnmergedTree = true).fetchSemanticsNodes()
                (texts + whole).forEach {
                    val left = it.positionInRoot.x
                    val fits = it.size.width > 0 && left >= page.left && left + it.size.width <= page.right
                    assertTrue(fits, "$tag is outside the page: ${it.says()}")
                }
            }
            rows.forEach { row ->
                val words = onNodeWithTag(row).fetchSemanticsNode()
                val button = onNodeWithTag(HelperTags.handled(row)).fetchSemanticsNode()
                val beside = words.positionInRoot.x + words.size.width <= button.positionInRoot.x
                val above = words.positionInRoot.y + words.size.height <= button.positionInRoot.y
                assertTrue(beside || above, "$row lies over its button")
            }
        }
    }
}
