package app.stow.ui.helper

import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.runComposeUiTest
import app.stow.api.Action
import app.stow.api.ActionResult
import app.stow.api.ActionsRequest
import app.stow.api.ActionsResponse
import app.stow.api.Routes
import app.stow.api.SmallerTaskDto
import app.stow.api.StowJson
import app.stow.api.TaskDto
import app.stow.api.helper.AlertSettingsDto
import app.stow.api.helper.HandledRequest
import app.stow.api.helper.HelperAlertDto
import app.stow.api.helper.HelperPlan
import app.stow.api.helper.HelperProposalDto
import app.stow.api.helper.HelperPushPreview
import app.stow.api.helper.HelperSlidingQuestionDto
import app.stow.api.helper.HelperTaskDto
import app.stow.client.helper.HelperActionSender
import app.stow.client.helper.HelperApi
import app.stow.client.helper.HelperArea
import app.stow.client.helper.HelperConnection
import app.stow.client.helper.HelperInvitation
import app.stow.client.helper.HelperLink
import app.stow.client.helper.HelperNews
import app.stow.client.helper.HelperPlanHolder
import app.stow.client.helper.HelperSession
import app.stow.client.helper.NotificationPermission
import app.stow.domain.CheckInAnswer
import app.stow.domain.CheckInKind
import app.stow.domain.helper.AlertKind
import app.stow.domain.helper.Permission
import app.stow.ui.OpenedLinks
import app.stow.ui.helper.HelperScreenFixtures.withSteps
import app.stow.ui.resources.Res
import app.stow.ui.resources.helper_alerts_quiet_end
import app.stow.ui.resources.helper_proposed
import app.stow.ui.resources.helper_status_not_marked
import app.stow.ui.resources.helper_status_planned
import app.stow.ui.resources.settings_sign_out
import app.stow.ui.resources.sign_in_check_mail_web
import app.stow.ui.resources.subtask_state_not_done
import app.stow.ui.shownText
import app.stow.ui.signin.SignInPlace
import app.stow.ui.signin.SignInProblem
import app.stow.ui.signin.SignInScreen
import app.stow.ui.signin.SignInState
import app.stow.ui.signin.SignInStep
import app.stow.ui.signin.SignInTags
import app.stow.ui.task.SubtaskTags
import app.stow.ui.task.TaskFormTags
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalTime
import org.jetbrains.compose.resources.getString
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/**
 * Slice 005 T-5 (AC-4): what the web app opens with, over a fake server.
 *
 * API (names chosen here):
 * - `@Composable fun HelperApp(session: HelperSession, links: OpenedLinks)` in `app.stow.ui.helper`: restores the
 *   session, redeems an opened link after that, and shows the sign-in screens, the start page or, when the server
 *   cannot be reached at start, that and a way to try again
 * - T-6: `HelperApp(session, links, plan: HelperPlanHolder, clock: Clock, zone: () -> TimeZone = the browser's)`
 *   starts [HelperPlanHolder] itself and shows `HelperFrame` ([HelperFrameScreenTest]) when signed in. "Now" is the
 *   clock's time in `zone`, read again at least once a minute. T-9 adds `invitation` and `connection` after `plan`
 *   ([HelperInvitationScreenTest]), and T-13 `sender: HelperActionSender` after those.
 *   T-23 adds `notifications: BrowserNotifications` after `sender`. The app follows [HelperNews] and shows its
 *   notifications; the title is `helper_alert_notification` ("Noget i %1$ss plan har måske brug for dig") or
 *   `helper_alert_notification_s` ("Noget i %1$s' plan har måske brug for dig"), as `helper_plan_of`. A press on one
 *   opens Attention as the menu does. A hidden page is not drawn, so none of this may wait for a recomposition
 * - `object HelperTags { NICKNAME, SIGN_OUT, PROBLEM, RETRY }`
 * - `class OpenedLinks(readToken: (String) -> String? = SignInLink::token)`; `SignInFlow` takes the same as its
 *   last parameter for the paste field, so the web can use `HelperLink::token` in both
 * - `enum class SignInPlace { PHONE, WEB }` in `app.stow.ui.signin` and `SignInScreen(…, place = SignInPlace.PHONE)`;
 *   Danish string `sign_in_check_mail_web`
 */
@OptIn(ExperimentalTestApi::class)
class HelperAppTest {
    private val token = "AbCdEfGhIjKlMnOpQrStUvWxYz0123456789-_AbCdE"
    private val webLink = "https://stow.example.org/helper/#token=$token"
    private val account = """{"email":"hanne@example.org","nickname":"Hanne"}"""
    private val signedIn = HttpStatusCode.OK to """{"account":$account}"""
    private val unauthorized = HttpStatusCode.Unauthorized to """{"result":"unauthorized"}"""

    /** What the fake server answers on each path; a path without an answer gets 503. */
    private val answers = mutableMapOf(Routes.ME to unauthorized)
    private val redeemed = mutableListOf<String>()
    private val engine =
        MockEngine { request ->
            val path = request.url.encodedPath
            val body = request.body.toByteArray().decodeToString()
            if (path == Routes.AUTH_SESSION) redeemed += body
            if (path == Routes.ME) meAnswer.await()
            if (path == Routes.HELPER_ACTIONS) act(StowJson.decodeFromString<ActionsRequest>(body).actions)
            if (path == Routes.HELPER_HANDLED) handle(StowJson.decodeFromString(body))
            if (path == Routes.HELPER_ALERT_SETTINGS) setAlerts(request.method, StowJson.decodeFromString(body))
            val asksName = path == Routes.AUTH_SESSION && "nickname\":\"" !in body && newHelper
            val nicknameRequired = HttpStatusCode.BadRequest to """{"result":"nickname_required"}"""
            val unavailable = HttpStatusCode.ServiceUnavailable to ""
            val (status, json) = if (asksName) nicknameRequired else answers[path] ?: unavailable
            respond(json, status, headersOf(HttpHeaders.ContentType, "application/json"))
        }
    private var newHelper = false

    /** The batches of actions that arrived. An added task is in the next plan; they are answered at the gate. */
    private val batches = CopyOnWriteArrayList<List<Action>>()
    private val actionGate = CompletableDeferred<Unit>()

    /** The user has "Ask me first" on: an added task waits in the next plan's proposals instead (AC-13). */
    @Volatile
    private var asksFirst = false

    private suspend fun act(actions: List<Action>) {
        batches += actions
        val ticked = actions.filterIsInstance<Action.MarkSubtask>().map { it.subtaskId }
        if (ticked.isNotEmpty()) planNow = planNow.withSteps(ticked + "s3")
        val after = planWith(actions.filterIsInstance<Action.AddTask>().map { it.task })
        answers[Routes.HELPER_PLAN] = HttpStatusCode.OK to StowJson.encodeToString(after)
        val results =
            actions.map {
                val waits = asksFirst && it is Action.AddTask
                if (waits) ActionResult.Proposed(it.clientActionId) else ActionResult.Applied(it.clientActionId)
            }
        answers[Routes.HELPER_ACTIONS] = HttpStatusCode.OK to StowJson.encodeToString(ActionsResponse(results))
        actionGate.await()
    }

    /** The plan without what is added. After a tick it has that one and "s3", which the user has ticked. */
    @Volatile
    private var planNow = HelperScreenFixtures.plan

    private fun planWith(added: List<TaskDto>): HelperPlan {
        val tasks = added.map { HelperScreenFixtures.tidy.copy(id = it.id, title = it.title) }
        val before = planNow
        val planned = before.occurrences.single { it.taskId == HelperScreenFixtures.tidy.id }
        return if (asksFirst) {
            val proposals = tasks.mapIndexed { index, task -> HelperProposalDto(index + 1L, time, task) }
            before.copy(askFirst = true, proposals = proposals)
        } else {
            before.copy(
                tasks = before.tasks + tasks,
                occurrences = before.occurrences + tasks.map { planned.copy(taskId = it.id) },
            )
        }
    }

    private val handled = CopyOnWriteArrayList<HandledRequest>()

    /** The next plan has no alerts. */
    private fun handle(request: HandledRequest) {
        handled += request
        val after = HelperScreenFixtures.plan.copy(alerts = emptyList())
        answers[Routes.HELPER_PLAN] = HttpStatusCode.OK to StowJson.encodeToString(after)
        answers[Routes.HELPER_HANDLED] = HttpStatusCode.NoContent to ""
    }

    private val alertsSet = CopyOnWriteArrayList<Pair<HttpMethod, AlertSettingsDto>>()

    /** The next plan has the new settings, with quiet hours until 09:00, set on another page meanwhile. */
    private fun setAlerts(
        method: HttpMethod,
        settings: AlertSettingsDto,
    ) {
        alertsSet += method to settings
        answerAlertSettings(settings.copy(quietEnd = LocalTime(9, 0)))
        answers[Routes.HELPER_ALERT_SETTINGS] = HttpStatusCode.NoContent to ""
    }

    private fun answerAlertSettings(settings: AlertSettingsDto) {
        val plan = HelperScreenFixtures.plan.copy(alertSettings = settings)
        answers[Routes.HELPER_PLAN] = HttpStatusCode.OK to StowJson.encodeToString(plan)
    }

    /** `GET /api/me` is answered once this is complete. */
    @Volatile
    private var meAnswer = CompletableDeferred(Unit)
    private val links = OpenedLinks(HelperLink::token)

    /** 10:59 in Copenhagen; Sara's shopping is at 11:00. */
    @Volatile
    private var time = Instant.parse("2026-12-14T09:59:00Z")
    private val clock =
        object : Clock {
            override fun now(): Instant = time
        }

    private fun answerPlan() {
        answers[Routes.ME] = HttpStatusCode.OK to account
        answers[Routes.HELPER_CONNECTION] =
            HttpStatusCode.OK to StowJson.encodeToString(HelperScreenFixtures.connection)
        answers[Routes.HELPER_PLAN] = HttpStatusCode.OK to StowJson.encodeToString(HelperScreenFixtures.plan)
    }

    private val notifications = FakeNotifications()
    private lateinit var holder: HelperPlanHolder

    private fun ComposeUiTest.open() {
        val api = HelperApi("https://stow.example.org", engine)
        val session = HelperSession(api)
        val plan = HelperPlanHolder(api, session, clock, notifications.permission).also { holder = it }
        val invitation = HelperInvitation(api, session, plan)
        val connection = HelperConnection(api, session, plan)
        val sender = HelperActionSender(api, session, plan)
        setContent {
            HelperApp(session, links, plan, invitation, connection, sender, notifications, clock) {
                HelperScreenFixtures.COPENHAGEN
            }
        }
    }

    private fun ComposeUiTest.await(tag: String) = waitUntil("$tag shows", TIMEOUT) { isShown(tag) }

    private fun ComposeUiTest.assertStartPage() {
        await(HelperTags.NICKNAME)
        assertTrue("Hanne" in onNodeWithTag(HelperTags.NICKNAME).shownText())
        assertEquals(runBlocking { getString(Res.string.settings_sign_out) }, shown(HelperTags.SIGN_OUT))
        assertFalse(isShown(SignInTags.EMAIL_FIELD))
    }

    private fun ComposeUiTest.shown(tag: String) = onNodeWithTag(tag).shownText()

    @Test
    fun `AC-4 signed out the web app opens with sign-in and says the link opens on the web`() =
        runComposeUiTest {
            answers[Routes.AUTH_LINK] = HttpStatusCode.Accepted to """{"result":"link_sent"}"""
            open()
            await(SignInTags.EMAIL_FIELD)

            onNodeWithTag(SignInTags.EMAIL_FIELD).performTextInput("hanne@example.org")
            onNodeWithTag(SignInTags.SEND_LINK).performClick()
            await(SignInTags.CHECK_MAIL_TEXT)

            val expected = runBlocking { getString(Res.string.sign_in_check_mail_web) }
            assertEquals(expected, shown(SignInTags.CHECK_MAIL_TEXT))
        }

    @Test
    fun `AC-4 a pasted web link signs in`() =
        runComposeUiTest {
            answers[Routes.AUTH_SESSION] = signedIn
            open()
            await(SignInTags.HAVE_LINK)
            onNodeWithTag(SignInTags.HAVE_LINK).performClick()
            await(SignInTags.PASTE_FIELD)

            onNodeWithTag(SignInTags.PASTE_FIELD).performTextInput(webLink)
            onNodeWithTag(SignInTags.PASTE_SEND).performClick()

            assertStartPage()
        }

    @Test
    fun `AC-4 a cookie that still signs in opens the start page`() =
        runComposeUiTest {
            answers[Routes.ME] = HttpStatusCode.OK to account
            open()

            assertStartPage()
        }

    @Test
    fun `AC-4 a new helper who opens a link gives a nickname and is signed in`() =
        runComposeUiTest {
            newHelper = true
            answers[Routes.AUTH_SESSION] = signedIn
            links.open(webLink)
            open()
            await(SignInTags.NICKNAME_FIELD)

            onNodeWithTag(SignInTags.NICKNAME_FIELD).performTextInput("Hanne")
            onNodeWithTag(SignInTags.NICKNAME_SEND).performClick()

            assertStartPage()
            assertEquals(2, redeemed.size)
            assertTrue(redeemed.all { token in it }, "both requests carry the link's token")
        }

    @Test
    fun `AC-4 a used link opened while signed in keeps the start page`() =
        runComposeUiTest {
            answers[Routes.ME] = HttpStatusCode.OK to account
            answers[Routes.AUTH_SESSION] = HttpStatusCode.Unauthorized to """{"result":"invalid_token"}"""
            links.open(webLink)
            open()

            waitUntil("the link is used", TIMEOUT) { links.token.value == null }
            assertStartPage()
        }

    @Test
    fun `AC-4 Log ud goes back to sign-in and says so when it could not`() =
        runComposeUiTest {
            answers[Routes.ME] = HttpStatusCode.OK to account
            open()
            await(HelperTags.SIGN_OUT)

            onNodeWithTag(HelperTags.SIGN_OUT).performClick()
            await(HelperTags.PROBLEM)
            assertTrue(shown(HelperTags.PROBLEM).isNotBlank())
            assertStartPage()

            answers[Routes.AUTH_SIGN_OUT] = HttpStatusCode.NoContent to ""
            onNodeWithTag(HelperTags.SIGN_OUT).performClick()
            await(SignInTags.EMAIL_FIELD)
            assertFalse(isShown(HelperTags.NICKNAME))
        }

    @Test
    fun `AC-4 a server that cannot be reached at start is said and can be tried again`() =
        runComposeUiTest {
            answers.remove(Routes.ME)
            open()
            await(HelperTags.RETRY)
            assertTrue(shown(HelperTags.PROBLEM).isNotBlank())
            assertFalse(isShown(SignInTags.EMAIL_FIELD))

            answers[Routes.ME] = HttpStatusCode.OK to account
            onNodeWithTag(HelperTags.RETRY).performClick()

            assertStartPage()
        }

    @Test
    fun `AC-4 trying again finishes when the server answers after the page has changed`() =
        runComposeUiTest {
            answers.remove(Routes.ME)
            open()
            await(HelperTags.RETRY)

            answers[Routes.ME] = HttpStatusCode.OK to account
            meAnswer = CompletableDeferred()
            onNodeWithTag(HelperTags.RETRY).performClick()
            waitUntil("the page with try again is gone", TIMEOUT) { !isShown(HelperTags.RETRY) }
            meAnswer.complete(Unit)

            assertStartPage()
        }

    @Test
    fun `AC-21 the plan is fetched after sign-in and the time shown moves on without a new one`() =
        runComposeUiTest {
            answerPlan()
            open()
            await(HelperTags.USER)
            choose(HelperTags.area(HelperArea.PLAN))
            val shopping = HelperTags.task(HelperScreenFixtures.shopping.id, HelperScreenFixtures.TODAY)
            assertTrue(words(Res.string.helper_status_planned) in says(shopping), says(shopping))

            answers.remove(Routes.HELPER_CONNECTION)
            time += 2.minutes
            mainClock.advanceTimeBy(2.minutes.inWholeMilliseconds)

            val notMarked = words(Res.string.helper_status_not_marked)
            waitUntil("shopping is not marked", TIMEOUT) { notMarked in says(shopping) }
        }

    /** The clock stands still, so only the asking after the action can bring the task. */
    @Test
    fun `AC-29 AC-21 a task added with a double tap is sent once and is in the list at once`() =
        runComposeUiTest {
            answerPlan()
            open()
            await(HelperTags.USER)
            choose(HelperTags.area(HelperArea.TASKS))
            choose(HelperTags.TASK_ADD)
            onNodeWithTag(TaskFormTags.TITLE).performTextInput("Køb frimærker")

            onNodeWithTag(TaskFormTags.SAVE).performClick()
            if (isShown(TaskFormTags.SAVE)) onNodeWithTag(TaskFormTags.SAVE).performClick()
            waitUntil("the action arrives", TIMEOUT) { batches.isNotEmpty() }
            assertTrue(isShown(TaskFormTags.TITLE), "the form closed before the server had answered")
            actionGate.complete(Unit)

            val added = assertIs<Action.AddTask>(batches.first().single())
            await(HelperTags.listed(added.task.id))
            assertFalse(isShown(TaskFormTags.SAVE))
            assertEquals(1, batches.size)
        }

    /** The clock stands still, so only the asking after the tick can bring what the user has ticked meanwhile. */
    @Test
    fun `AC-47 AC-29 AC-21 a tick is sent once and the ticks the user has made meanwhile are there`() =
        runComposeUiTest {
            planNow = HelperScreenFixtures.plan.withSteps(done = emptyList())
            actionGate.complete(Unit)
            answerPlan()
            answers[Routes.HELPER_PLAN] = HttpStatusCode.OK to StowJson.encodeToString(planNow)
            open()
            await(HelperTags.USER)
            choose(HelperTags.area(HelperArea.PLAN))
            val today = HelperScreenFixtures.TODAY
            choose(HelperTags.task(HelperScreenFixtures.tidy.id, today))

            choose(SubtaskTags.tick("s1"))
            waitUntil("the user's tick shows", TIMEOUT) {
                words(Res.string.subtask_state_not_done) !in says(SubtaskTags.tick("s3"))
            }

            onNodeWithTag(SubtaskTags.tick("s1")).assertIsOn()
            onNodeWithTag(SubtaskTags.tick("s2")).assertIsOff()
            val sent = assertIs<Action.MarkSubtask>(batches.single().single())
            assertTrue(sent.clientActionId.isNotBlank())
            val expected = Action.MarkSubtask(sent.clientActionId, HelperScreenFixtures.tidy.id, today, "s1", true)
            assertEquals(expected, sent)
        }

    /** The page opened before the user switched "Ask me first" on, so only the server's answer says that it waits. */
    @Test
    fun `AC-13 AC-21 an added task is told as sent for approval and is an ordinary one when the user approves`() =
        runComposeUiTest {
            answerPlan()
            asksFirst = true
            actionGate.complete(Unit)
            open()
            await(HelperTags.USER)
            choose(HelperTags.area(HelperArea.TASKS))
            choose(HelperTags.TASK_ADD)
            onNodeWithTag(TaskFormTags.TITLE).performTextInput("Køb frimærker")
            choose(TaskFormTags.SAVE)

            await(HelperTags.PROPOSED)
            assertEquals(words(Res.string.helper_proposed, "Sara"), says(HelperTags.PROPOSED).trim())
            await(HelperTags.proposal(1))
            assertTrue("Køb frimærker" in says(HelperTags.proposal(1)))
            val task = assertIs<Action.AddTask>(batches.single().single()).task
            assertFalse(isShown(HelperTags.listed(task.id)), "it is not in the plan yet")

            asksFirst = false
            answers[Routes.HELPER_PLAN] = HttpStatusCode.OK to StowJson.encodeToString(planWith(listOf(task)))
            holder.reload()

            await(HelperTags.listed(task.id))
            assertFalse(isShown(HelperTags.PROPOSALS))
        }

    /** The clock stands still, so only the asking after the answer can take the row away. */
    @Test
    fun `AC-23 AC-21 the web app opens on Attention and a row marked Handled is sent and gone at once`() =
        runComposeUiTest {
            answerPlan()
            val tidy = HelperScreenFixtures.tidy
            val today = HelperScreenFixtures.TODAY
            val alert = HelperAlertDto(7, AlertKind.WAITING, tidy.id, today, title = tidy.title, madeAt = time)
            val plan = HelperScreenFixtures.plan.copy(alerts = listOf(alert))
            answers[Routes.HELPER_PLAN] = HttpStatusCode.OK to StowJson.encodeToString(plan)
            open()
            await(HelperTags.alert(7))

            choose(HelperTags.handled(HelperTags.alert(7)))

            await(HelperTags.ATTENTION_NONE)
            assertFalse(isShown(HelperTags.alert(7)))
            assertEquals(listOf(HandledRequest(alerts = listOf(7))), handled.toList())
        }

    /** The plan the server has after an action has no question any more. */
    @Test
    fun `AC-39 AC-29 AC-21 a sliding task is made smaller from Attention and its row is gone at once`() =
        runComposeUiTest {
            answerPlan()
            actionGate.complete(Unit)
            val today = HelperScreenFixtures.TODAY
            val question = HelperSlidingQuestionDto(HelperScreenFixtures.tidy.id, today, today)
            val plan = HelperScreenFixtures.plan.copy(slidingQuestions = listOf(question))
            answers[Routes.HELPER_PLAN] = HttpStatusCode.OK to StowJson.encodeToString(plan)
            open()
            val row = HelperTags.attentionSliding(question.taskId, today)
            await(row)

            choose(HelperTags.answer(row, CheckInAnswer.SMALLER))
            await(HelperTags.SMALLER)
            onNodeWithTag(TaskFormTags.TITLE).performTextReplacement("Ryd bordet")
            choose(HelperTags.SMALLER_SAVE)

            await(HelperTags.ATTENTION_NONE)
            assertFalse(isShown(HelperTags.SMALLER))
            val sent = assertIs<Action.AnswerCheckIn>(batches.single().single())
            assertTrue(sent.clientActionId.isNotBlank())
            val smaller = SmallerTaskDto("Ryd bordet", 1)
            val expected =
                Action.AnswerCheckIn(
                    sent.clientActionId,
                    CheckInKind.KEEPS_SLIDING,
                    question.taskId,
                    today,
                    CheckInAnswer.SMALLER,
                    smaller,
                )
            assertEquals(expected, sent)
        }

    /** The clock stands still, so only the asking after the answer can bring what the server has now. */
    @Test
    fun `AC-28 AC-37 AC-21 the helper sets their alerts in Connection above Leave and sees what is stored`() =
        runComposeUiTest {
            answerPlan()
            val stored =
                AlertSettingsDto(
                    email = true,
                    browser = false,
                    daily = false,
                    quietStart = LocalTime(22, 0),
                    quietEnd = LocalTime(7, 0),
                )
            answerAlertSettings(stored)
            open()
            await(HelperTags.USER)
            choose(HelperTags.area(HelperArea.CONNECTION))
            await(HelperTags.ALERT_DAILY)
            val (settings, leave) =
                listOf(HelperTags.ALERT_SETTINGS, HelperTags.LEAVE).map {
                    onNodeWithTag(it).fetchSemanticsNode().positionInRoot.y
                }
            assertTrue(settings < leave, "Leave is last")

            choose(HelperTags.ALERT_DAILY)

            await(HelperTags.SETTINGS_SAVED)
            val until = words(Res.string.helper_alerts_quiet_end, "09:00")
            waitUntil("the settings in the new plan show", TIMEOUT) {
                says(HelperTags.ALERT_QUIET_END).trim() == until
            }
            assertEquals(listOf(HttpMethod.Patch to stored.copy(daily = true)), alertsSet.toList())
        }

    private fun alertId(task: HelperTaskDto): Long = task.id.hashCode().toLong()

    private fun alertAbout(task: HelperTaskDto) = HelperTags.alert(alertId(task))

    /** The plan the server has now, with an open alert about [tasks], the newest first; all may be told of. */
    private fun answerAlerts(vararg tasks: HelperTaskDto) {
        val alerts =
            tasks.map { task ->
                HelperAlertDto(alertId(task), AlertKind.WAITING, task.id, task.date, title = task.title, madeAt = time)
            }
        val settings =
            AlertSettingsDto(
                email = true,
                browser = true,
                daily = false,
                quietStart = LocalTime(22, 0),
                quietEnd = LocalTime(7, 0),
            )
        val plan =
            HelperScreenFixtures.plan.copy(
                alerts = alerts,
                alertSettings = settings,
                toTell = alerts.map { it.id },
            )
        answers[Routes.HELPER_PLAN] = HttpStatusCode.OK to StowJson.encodeToString(plan)
    }

    /**
     * The page is hidden, so a browser does not draw it: no frame comes until the notification is there. That it asks
     * by itself once a minute is in `HelperPlanHolderTest`.
     */
    @Test
    fun `AC-38 AC-37 a new alert is told only as whose plan it is and a press opens Attention`() {
        mapOf(
            "Sara" to "Noget i Saras plan har måske brug for dig",
            "Lars" to "Noget i Lars' plan har måske brug for dig",
        ).forEach { (nickname, title) ->
            notifications.shown.clear()
            runComposeUiTest {
                answerPlan()
                val connection = HelperScreenFixtures.connection.copy(nickname = nickname)
                answers[Routes.HELPER_CONNECTION] = HttpStatusCode.OK to StowJson.encodeToString(connection)
                answerAlerts(HelperScreenFixtures.tidy)
                open()
                await(alertAbout(HelperScreenFixtures.tidy))
                choose(HelperTags.area(HelperArea.CONNECTION))
                await(HelperTags.ALERT_SETTINGS)
                assertEquals(emptyList(), notifications.shown.map { it.title }, "what the page opened with")

                holder.onHidden()
                answerAlerts(HelperScreenFixtures.walk, HelperScreenFixtures.laundry, HelperScreenFixtures.tidy)
                mainClock.autoAdvance = false
                holder.reload()
                waitUntil("the browser tells", TIMEOUT) { notifications.shown.isNotEmpty() }
                mainClock.autoAdvance = true
                waitForIdle()

                assertEquals(listOf(title), notifications.shown.map { it.title })
                assertFalse(isShown(alertAbout(HelperScreenFixtures.walk)), "it opened without a press")
                holder.onShown()
                runOnIdle { notifications.shown.single().onOpen() }
                await(alertAbout(HelperScreenFixtures.walk))
            }
        }
    }

    /** What came while the browser did not allow it is in Attention, where the helper is or finds it. */
    @Test
    fun `AC-38 allowing notifications brings the ones after it and nothing old`() =
        runComposeUiTest {
            notifications.permission.value = NotificationPermission.NOT_ASKED
            answerPlan()
            answerAlerts(HelperScreenFixtures.tidy)
            open()
            await(alertAbout(HelperScreenFixtures.tidy))
            answerAlerts(HelperScreenFixtures.walk, HelperScreenFixtures.tidy)
            holder.reload()
            await(alertAbout(HelperScreenFixtures.walk))
            assertEquals(0, notifications.asked, "only a press may make the browser ask")

            notifications.permission.value = NotificationPermission.ALLOWED
            waitForIdle()
            assertEquals(emptyList(), notifications.shown.map { it.title })

            answerAlerts(HelperScreenFixtures.laundry, HelperScreenFixtures.walk, HelperScreenFixtures.tidy)
            holder.reload()
            waitUntil("the browser tells", TIMEOUT) { notifications.shown.isNotEmpty() }
            assertEquals(1, notifications.shown.size)
        }

    @Test
    fun `AC-34 a push is undone by the id it reached the server with`() =
        runComposeUiTest {
            answerPlan()
            val mayPush = HelperScreenFixtures.connection.run { copy(permissions = permissions + Permission.PUSH_DAY) }
            answers[Routes.HELPER_CONNECTION] = HttpStatusCode.OK to StowJson.encodeToString(mayPush)
            val preview = HelperPushPreview(emptyList(), privateMoving = 1, staying = emptyList())
            answers[Routes.HELPER_PUSH_PREVIEW] = HttpStatusCode.OK to StowJson.encodeToString(preview)
            actionGate.complete(Unit)
            open()
            await(HelperTags.USER)
            choose(HelperTags.area(HelperArea.PLAN))

            choose(HelperTags.PUSH)
            await(HelperTags.PUSH_CONFIRM)
            choose(HelperTags.PUSH_CONFIRM)
            await(HelperTags.PUSH_UNDO)
            choose(HelperTags.PUSH_UNDO)
            waitUntil("the undo arrives", TIMEOUT) { batches.size == 2 }

            val push = assertIs<Action.PushRestOfToday>(batches[0].single())
            assertEquals(push.clientActionId, assertIs<Action.UndoMoves>(batches[1].single()).pushActionId)
        }

    @Test
    fun `AC-5 after sign-out nothing of the plan is shown`() =
        runComposeUiTest {
            answerPlan()
            answers[Routes.AUTH_SIGN_OUT] = HttpStatusCode.NoContent to ""
            open()
            await(HelperTags.USER)
            choose(HelperTags.area(HelperArea.PLAN))

            choose(HelperTags.SIGN_OUT)
            await(SignInTags.EMAIL_FIELD)

            assertFalse("Sara" in pageSays())
            assertFalse(HelperScreenFixtures.shopping.title in pageSays())
        }

    @Test
    fun `AC-4 no sign-in text on the web speaks of a phone or an app`() {
        val phoneWords = Regex("""\b(telefon\w*|mobil\w*|app(en|'en)?)\b""", RegexOption.IGNORE_CASE)
        val states =
            SignInStep.entries.map { SignInState(step = it) } + SignInProblem.entries.map { SignInState(problem = it) }
        states.forEach { state ->
            runComposeUiTest {
                setContent { SignInScreen(state, {}, {}, {}, {}, {}, place = SignInPlace.WEB) }

                val text = texts(onRoot(useUnmergedTree = true).fetchSemanticsNode())
                assertTrue(text.isNotEmpty(), "nothing shown for $state")
                assertEquals(emptyList(), text.filter { phoneWords.containsMatchIn(it) }, "$state")
            }
        }
    }

    private fun texts(node: SemanticsNode): List<String> =
        node.config
            .getOrNull(SemanticsProperties.Text)
            .orEmpty()
            .map { it.text } + node.children.flatMap(::texts)

    private companion object {
        const val TIMEOUT = 10_000L
    }
}
