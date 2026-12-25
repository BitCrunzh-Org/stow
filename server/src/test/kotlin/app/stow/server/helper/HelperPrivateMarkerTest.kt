package app.stow.server.helper

import app.stow.api.Action
import app.stow.api.BusyBlockDto
import app.stow.api.ReminderSettingsDto
import app.stow.api.SmallerTaskDto
import app.stow.api.StowJson
import app.stow.api.SubtaskDto
import app.stow.api.ViewSettingsDto
import app.stow.api.helper.HelperProposalsResponse
import app.stow.domain.CheckInAnswer
import app.stow.domain.CheckInAnswer.SMALLER
import app.stow.domain.CheckInKind
import app.stow.domain.IfNotDone
import app.stow.domain.TaskType
import app.stow.domain.helper.Permission
import app.stow.server.testing.ActionTestSupport.add
import app.stow.server.testing.ActionTestSupport.batchOf
import app.stow.server.testing.ActionTestSupport.edit
import app.stow.server.testing.ChangeFeedTestSupport.getChanges
import app.stow.server.testing.FakeMailer
import app.stow.server.testing.HelperServerTest
import app.stow.server.testing.HelperTestSupport.Companion.wrong
import app.stow.server.testing.HelperWebTestSupport.send
import app.stow.server.testing.LogCapture
import app.stow.server.testing.PlanTestSupport.D
import app.stow.server.testing.PlanTestSupport.day
import app.stow.server.testing.PlanTestSupport.planTask
import app.stow.server.testing.PlanTestSupport.plans
import app.stow.server.testing.PlanTestSupport.settings
import app.stow.server.testing.PlanTestSupport.time
import app.stow.server.testing.RequestLogSupport.requestLines
import app.stow.server.testing.RequestLogSupport.withServer
import app.stow.server.testing.RequestLogSupport.withoutDuration
import app.stow.server.testing.SessionTestSupport.signIn
import app.stow.server.testing.SubtaskTestSupport.mark
import app.stow.server.testing.SubtaskTestSupport.shouldApply
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.maps.shouldContainKey
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import io.ktor.server.testing.ApplicationTestBuilder
import kotlinx.datetime.DayOfWeek
import kotlin.test.Test

/**
 * Spec 005 T-4, AC-17 and AC-45 (design §8 rules 2 and 6): a plan full of
 * private marker texts, a helper with every permission, and every route a
 * helper can call. No answer, email or log line holds a marker.
 *
 * The routes come from the server's routing tree, so a route added later is
 * called too. One that takes a body needs a valid one in [bodies]; the test
 * fails until it has it.
 *
 * No jobs run here. The emails about alerts are in `HelperAlertMailJobsTest`,
 * which checks every word of them.
 */
class HelperPrivateMarkerTest : HelperServerTest() {
    private companion object {
        const val PRIVATE_ID = "private-id-Qm11"
        const val SHARED = "Delt vasketøj Ok55"

        /** The subtask of the shared task, which the helper sees, edits and ticks (T-29). */
        const val STEP = "StepMarker Rb62"

        /** In the title, note and subtask of the tasks the helper wants to add (T-16). */
        const val PROPOSED = "ProposalMarker Lx84"

        /** What the plan must hold, so that the test looks at all of it. */
        val TOLD =
            listOf(
                SHARED,
                """"subtasks":[{"id":"step","title":"$STEP"}]""",
                """"planSettings":{""",
                """"reminderSettings":{""",
                """"statistics":[{"taskId":"shared-id-done"""",
                """"alerts":[{""",
                """"sliding":[{""",
                """"alertSettings":{""",
                """"toTell":[""",
                """"proposals":[{""",
                """"slidingQuestions":[{"taskId":"shared-id"""",
            )

        /** Private content of the plan. The type and the time belong to the private task only. */
        val PRIVATE =
            listOf(
                PRIVATE_ID,
                "TitleMarker",
                "NoteMarker",
                "picmarker",
                "SubtaskMarker",
                "subtask-id-Tr22",
                "OnceTitleMarker",
                "OnceNoteMarker",
                "WaitingMarker",
                "waiting-id-Zu68",
                "ExpiredMarker",
                "expired-id-Hb93",
                "EndedMarker",
                "ended-id-Wc47",
                "BusyMarker",
                "AlertMarker",
                "alerted-id-Fk27",
            )
        val PRIVATE_FACTS = listOf(TaskType.APPOINTMENT.name, "13:37", "KEEPS_SLIDING", "HEAVIER")

        /** What must not be in a log besides: who the two are, and shared task text (AC-45). */
        val PEOPLE = listOf("NickMarker", "alice@example.test", HELPER_EMAIL, SHARED, "shared-id", PROPOSED, STEP)

        /** What must not be in an email. */
        val TASK_TEXT = PRIVATE + SHARED + PROPOSED + STEP

        /** Ends the connection, so it is called after every other route. */
        const val LEAVE = "DELETE /api/helper/connection"

        val LESS = SmallerTaskDto(SHARED, 1)
        val STEPS = listOf(SubtaskDto("step", STEP))

        /**
         * What a helper sends about a task, the settings and a push. `{call}` becomes new for every
         * call, as a client action id used before gives the stored answer.
         */
        val ACTIONS =
            listOf(
                Action.EditTask("{call}-1", planTask("{id}", title = SHARED).copy(subtasks = STEPS)),
                Action.EditOccurrence("{call}-2", "{id}", D, title = SHARED),
                mark("{call}-3", "{id}", D, "subtask-id-Tr22"),
                mark("{call}-12", "{id}", D, "step"),
                Action.AnswerCheckIn("{call}-4", CheckInKind.KEEPS_SLIDING, "{id}", D, SMALLER, LESS),
                Action.MoveByHand("{call}-5", "{id}", D, day(2), null),
                Action.MarkDone("{call}-6", "{id}", D),
                Action.UnmarkDone("{call}-13", "{id}", D),
                Action.UpdatePlanSettings("{call}-7", settings(energyPerDay = 30)),
                Action.UpdateViewSettings("{call}-8", ViewSettingsDto(calendarOn = false)),
                Action.UpdateReminderSettings("{call}-9", ReminderSettingsDto()),
                Action.PushRestOfToday("{call}-10", D),
                Action.UndoMoves("{call}-11", pushActionId = "{call}-10"),
            )

        const val NAMED = """{"taskId":"{id}","repeatDate":"2026-12-15"}"""

        /** A valid body for each helper route that takes one, with `{id}` where a task id goes. */
        val bodies: Map<String, String> =
            mapOf(
                "POST /api/helper/invitation" to """{"token":"${"A".repeat(43)}","code":"123456"}""",
                "POST /api/helper/answer" to """{"invitationId":999999}""",
                "POST /api/helper/requests" to """{"permissions":["SEE_PLAN"]}""",
                "POST /api/helper/connection/seen" to """{"permissions":["SEE_PLAN"]}""",
                "POST $HELPER_ACTIONS" to batchOf(ACTIONS),
                "POST /api/helper/handled" to
                    """{"alerts":[999999],"waiting":[$NAMED],"sliding":[$NAMED]}""",
                "PATCH /api/helper/alert-settings" to
                    """{"email":true,"browser":false,"daily":false,"quietStart":"22:00","quietEnd":"07:00"}""",
                LEAVE to "{}",
            )

        /**
         * Routes that cannot succeed for a helper who is connected, with the
         * status they give one. Their successful answers are in the test of
         * connecting below.
         */
        val BEFORE_CONNECTING =
            mapOf(
                "POST /api/helper/invitation" to HttpStatusCode.NotFound,
                "POST /api/helper/answer" to HttpStatusCode.NotFound,
            )
    }

    /** Shared just long enough to give the helper an alert, which is then stored with this title (T-20). */
    private val alerted =
        planTask("alerted-id-Fk27", title = "AlertMarker").copy(private = true, ifNotDone = IfNotDone.TELL_HELPER)
    private val mailer = FakeMailer()
    private var calls = 0

    /** A shared task, and private content in everything the server stores about a task, a day or busy time. */
    private suspend fun ApplicationTestBuilder.markedPlan(): User {
        val private =
            planTask(PRIVATE_ID, time = time(13, 37), title = "TitleMarker psykolog", note = "NoteMarker").copy(
                private = true,
                type = TaskType.APPOINTMENT,
                pictogram = "picmarker_vd37",
                subtasks = listOf(SubtaskDto("subtask-id-Tr22", "SubtaskMarker")),
            )
        val waiting =
            planTask("waiting-id-Zu68", title = "WaitingMarker")
                .copy(private = true, ifNotDone = IfNotDone.TELL_HELPER)
        val expired = planTask("expired-id-Hb93", title = "ExpiredMarker").copy(private = true)
        val therapy =
            BusyBlockDto(DayOfWeek.entries, time(20), time(21), 1, 0, emptyList(), "BusyMarker terapi", private = true)
        val ended = planTask("ended-id-Wc47", title = "EndedMarker").copy(private = true)
        val shared = planTask("shared-id", title = SHARED).copy(ifNotDone = IfNotDone.TELL_HELPER, subtasks = STEPS)
        val sharedDone = planTask("shared-id-done", title = SHARED)
        val busy = plan.copy(busy = listOf(therapy))
        val user = signedIn(busy, private, waiting, expired, ended, alerted, shared, sharedDone)
        shouldApply(
            user.token,
            Action.EditOccurrence("a1", PRIVATE_ID, D, title = "OnceTitleMarker", note = "OnceNoteMarker"),
            mark("a2", PRIVATE_ID, D, "subtask-id-Tr22"),
            Action.MoveByHand("a3", PRIVATE_ID, D, day(1), time(13, 37)),
            Action.AnswerCheckIn("a4", CheckInKind.APPOINTMENT, PRIVATE_ID, D, CheckInAnswer.NO),
            Action.AnswerCheckIn("a5", CheckInKind.DAY_FEELING, null, D, CheckInAnswer.HEAVIER),
            Action.MarkDone("a6", "ended-id-Wc47", D),
            Action.MarkDone("a7", "shared-id-done", D),
        )
        storeMadeRoomMove(user, "shared-id", madeRoomFor = PRIVATE_ID)
        putOnWaitingList("waiting-id-Zu68")
        putOnExpiredList("expired-id-Hb93", day(-1))
        execute(
            "INSERT INTO signals (account_id, task_id, kind, signal_date, created_at) " +
                "VALUES (${user.id}, '$PRIVATE_ID', 'KEEPS_SLIDING', '2026-12-15', '2026-12-15 08:00:00')",
        )
        val own = getChanges(user.token).bodyAsText()
        withClue("precondition: the user's own answer holds every marker") {
            (PRIVATE + PRIVATE_FACTS).forEach { own shouldContain it }
        }
        return user
    }

    /**
     * A helper who may do everything, with alerts about a shared task, one that is private by now and, if the server
     * were wrong, one that always was. They have also proposed tasks.
     */
    private suspend fun ApplicationTestBuilder.helperWithAlerts(user: User): String {
        val helper = helperOf(user, Permission.entries.toSet())
        val ids = listOf("shared-id", alerted.id, "waiting-id-Zu68")
        shouldApply(
            user.token,
            edit("share", alerted.copy(private = false)),
            *ids
                .map { Action.AnswerCheckIn("no-$it", CheckInKind.APPOINTMENT, it, D, CheckInAnswer.NO) }
                .toTypedArray(),
        )
        withClue("precondition: the alert was there") {
            helperPlan(helper).alerts.orEmpty().map { it.title } shouldContain "AlertMarker"
        }
        shouldApply(user.token, edit("hide", alerted))
        execute("UPDATE occurrences SET move_count = 3")
        askAboutSliding(user, "shared-id")
        proposeTasks(user, helper)
        return helper
    }

    /** The user is asked first about three tasks: one is approved, one declined and one still waits (AC-13). */
    private suspend fun ApplicationTestBuilder.proposeTasks(
        user: User,
        helper: String,
    ) {
        val post = HttpMethod.Post
        step(post, "/api/helpers/ask-first", user.token, """{"active":true}""")
        val steps = listOf(SubtaskDto("step", PROPOSED))
        val wanted =
            (1..3).map { planTask("proposed-$it", day(5), title = PROPOSED, note = PROPOSED).copy(subtasks = steps) }
        postAsHelper(helper, *wanted.map { add("add-${it.id}", it) }.toTypedArray())
        val waiting = step(HttpMethod.Get, "/api/helpers/proposals", user.token)
        withClue("the user sees the text") { waiting shouldContain PROPOSED }
        val ids = StowJson.decodeFromString(HelperProposalsResponse.serializer(), waiting).proposals.map { it.id }
        step(post, "/api/helpers/proposals/${ids[0]}", user.token, """{"approve":true}""")
        step(post, "/api/helpers/proposals/${ids[1]}", user.token, """{"approve":false}""")
        val refused = send(post, "/api/helpers/proposals/${ids[2]}", """{"approve":"$PROPOSED"}""", bearer = user.token)
        refused.status shouldBe HttpStatusCode.BadRequest
        refused.bodyAsText() shouldNotContain PROPOSED
    }

    /** Calls [route] as the helper, with [taskId] wherever the path or the body names a task. */
    private suspend fun ApplicationTestBuilder.call(
        route: ServedRoute,
        helper: String,
        taskId: String,
    ): HttpResponse =
        client.request(route.path.replace("{id}", taskId)) {
            method = HttpMethod.parse(route.method)
            header(HttpHeaders.Authorization, "Bearer $helper")
            if (route.method != "GET") {
                withClue("a body for the new helper route") { bodies shouldContainKey route.toString() }
                contentType(ContentType.Application.Json)
                calls++
                val body = bodies.getValue(route.toString())
                setBody(body.replace("{id}", taskId).replace("{call}", "call-$calls"))
            }
        }

    /** What [user] is shown about their helper (AC-12, AC-40). */
    private suspend fun ApplicationTestBuilder.shownTo(
        user: User,
        what: String,
    ): String = client.get("/api/helpers/$what") { bearerAuth(user.token) }.bodyAsText()

    /** The plan [helper] gets has something of everything, and the preview of [user] is the same (AC-12). */
    private suspend fun ApplicationTestBuilder.shouldHoldAllTold(
        user: User,
        helper: String,
    ) {
        val seen = getPlan(helper).bodyAsText()
        TOLD.forEach { seen shouldContain it }
        shownTo(user, "preview") shouldBe seen
    }

    /** An answer without the number of the call in the action ids it gives back. */
    private fun String.withoutCall() = replace(Regex("call-\\d+"), "call")

    private fun String.shouldHoldNone(
        markers: List<String>,
        where: String,
    ) = markers.forEach { withClue("$where holds $it") { this shouldNotContain it } }

    @Test
    fun `AC-17 no helper route email or log holds anything of a private task`() {
        var routes = emptyList<ServedRoute>()
        LogCapture().use { logs ->
            withServer(clock, mailer, testRoutes = { routes = servedRoutes() }) {
                val user = markedPlan()
                val helper = helperWithAlerts(user)
                execute("UPDATE accounts SET nickname = CONCAT('NickMarker', id)")
                client.post("/auth/link") {
                    contentType(ContentType.Application.Json)
                    setBody("""{"email":"$HELPER_EMAIL"}""")
                }

                // The helper's session also reaches the phone's reads, which must stay on the helper's own account.
                val callable = routes.filter { it.isForHelpers || (it.path.startsWith("/api/") && it.method == "GET") }
                callable shouldContain ServedRoute("GET", PLAN)
                callable shouldContain ServedRoute("POST", HELPER_ACTIONS)
                callable shouldContain ServedRoute("GET", HELPER_PUSH_PREVIEW)
                shouldHoldAllTold(user, helper)
                callable.sortedBy { it.toString() == LEAVE }.forEach { route ->
                    val shared = call(route, helper, "shared-id")
                    val private = call(route, helper, PRIVATE_ID)
                    val unknown = call(route, helper, "no-such-id")
                    val refused = BEFORE_CONNECTING[route.toString()]
                    if (refused != null) {
                        withClue("$route") { shared.status shouldBe refused }
                    } else if (route.isForHelpers) {
                        withClue("$route works") { shared.status.isSuccess() shouldBe true }
                    }
                    withClue("$route answers a private id as an unknown one") {
                        private.status shouldBe unknown.status
                        private.bodyAsText().withoutCall() shouldBe unknown.bodyAsText().withoutCall()
                    }
                    listOf(shared, private).forEach { answer ->
                        (answer.bodyAsText() + answer.headers).shouldHoldNone(PRIVATE + PRIVATE_FACTS, "$route")
                    }
                }
                withClue("the helper changed the settings and private busy time kept its title") {
                    val now = plans.settings(user.id)
                    now
                        ?.dayLimits
                        ?.values
                        ?.map { it.energy }
                        ?.distinct() shouldBe listOf(30)
                    now?.busy?.map { it.title } shouldBe listOf("BusyMarker terapi")
                }
                withClue("the user's lists hold the text, also of a task that is private now, and the log does not") {
                    listOf(SHARED, STEP, "NickMarker").forEach { shownTo(user, "activity") shouldContain it }
                    listOf(SHARED, "AlertMarker").forEach { shownTo(user, "alerts") shouldContain it }
                }
                logs.text().shouldHoldNone(listOf(user.token, helper), "the log")
            }
            withClue("the helper's request was logged") {
                val lines = logs.requestLines().map(::withoutDuration)
                lines shouldContain "GET $PLAN 200"
                lines shouldContain "POST $HELPER_ACTIONS 200"
            }
            logs.text().shouldHoldNone(PRIVATE + PEOPLE, "the log")
        }
        mailer.sent.shouldNotBeEmpty()
        mailer.sent.forEach { "${it.subject} ${it.body}".shouldHoldNone(TASK_TEXT, "an email") }
    }

    /** One step of connecting: who sends what where. */
    private suspend fun ApplicationTestBuilder.step(
        method: HttpMethod,
        path: String,
        bearer: String,
        json: String = "{}",
    ): String {
        val answer = send(method, path, json, bearer = bearer)
        return answer.bodyAsText().also { withClue("$path $it") { answer.status.isSuccess() shouldBe true } }
    }

    @Test
    fun `AC-17 connecting and asking and changing permissions show the helper and the log nothing private`() {
        val forHelper = mutableListOf<String>()
        val secrets = mutableListOf<String>()
        LogCapture().use { logs ->
            withServer(clock, mailer) {
                val user = markedPlan()
                val helper = signIn(HELPER_EMAIL, clock)
                execute("UPDATE accounts SET nickname = CONCAT('NickMarker', id)")
                val post = HttpMethod.Post

                fun field(
                    json: String,
                    name: String,
                ) = Regex(""""$name":"?([^",}]+)""").find(json)!!.groupValues[1]

                val made = step(post, "/api/helpers/invitation", user.token)
                val token = field(made, "link").substringAfter("#invitation=")
                val code = field(made, "code")
                secrets += listOf(token, code, user.token, helper)
                val wrong = """{"token":"$token","code":"${wrong(code)}"}"""
                forHelper += send(post, "/api/helper/invitation", wrong, bearer = helper).bodyAsText()
                withClue("before the right code nothing about the user") {
                    forHelper.last() shouldBe """{"result":"wrong_code"}"""
                }
                val right = """{"token":"$token","code":"$code"}"""
                forHelper += step(post, "/api/helper/invitation", helper, right)
                val id = field(forHelper.last(), "invitationId")
                val asked = """"permissions":["SEE_PLAN","MARK"]"""
                forHelper += step(post, "/api/helper/answer", helper, """{"invitationId":$id,$asked}""")
                val path = "/api/helpers/requests/${field(step(HttpMethod.Get, "/api/helpers", user.token), "id")}"
                step(post, path, user.token, """{"approve":true,$asked}""")
                step(HttpMethod.Patch, "/api/helpers/connection", user.token, """{"permissions":["SEE_PLAN"]}""")
                forHelper += step(post, "/api/helper/requests", helper, "{$asked}")
                forHelper += step(HttpMethod.Get, "/api/helper/connection", helper)
                step(post, "/api/helpers/setup", user.token, """{"active":true}""")
                step(post, "/api/helpers/pause", user.token, """{"until":"2026-12-22"}""")
                forHelper += send(HttpMethod.Get, "/api/helper/connection", bearer = helper).bodyAsText()
                step(HttpMethod.Delete, "/api/helpers/connection", user.token)
                forHelper += step(HttpMethod.Get, "/api/helper/connection", helper)
            }
            forHelper.joinToString().shouldHoldNone(PRIVATE + PRIVATE_FACTS + "alice@example.test", "an answer")
            withClue("the requests were logged") {
                logs.requestLines().map(::withoutDuration) shouldContain "POST /api/helpers/requests/{id} 200"
            }
            logs.text().shouldHoldNone(PRIVATE + PEOPLE + secrets, "the log")
        }
    }
}
