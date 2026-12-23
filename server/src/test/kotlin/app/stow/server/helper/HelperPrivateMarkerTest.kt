package app.stow.server.helper

import app.stow.api.Action
import app.stow.api.BusyBlockDto
import app.stow.api.SubtaskDto
import app.stow.domain.CheckInAnswer
import app.stow.domain.CheckInKind
import app.stow.domain.TaskType
import app.stow.domain.helper.Permission
import app.stow.server.testing.ChangeFeedTestSupport.getChanges
import app.stow.server.testing.FakeMailer
import app.stow.server.testing.HelperServerTest
import app.stow.server.testing.LogCapture
import app.stow.server.testing.PlanTestSupport.D
import app.stow.server.testing.PlanTestSupport.day
import app.stow.server.testing.PlanTestSupport.planTask
import app.stow.server.testing.PlanTestSupport.time
import app.stow.server.testing.RequestLogSupport.requestLines
import app.stow.server.testing.RequestLogSupport.withServer
import app.stow.server.testing.RequestLogSupport.withoutDuration
import app.stow.server.testing.SubtaskTestSupport.mark
import app.stow.server.testing.SubtaskTestSupport.shouldApply
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.maps.shouldContainKey
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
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
 */
class HelperPrivateMarkerTest : HelperServerTest() {
    private companion object {
        const val PRIVATE_ID = "private-id-Qm11"
        const val SHARED = "Delt vasketøj Ok55"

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
                "BusyMarker",
            )
        val PRIVATE_FACTS = listOf(TaskType.APPOINTMENT.name, "13:37", "KEEPS_SLIDING", "HEAVIER")

        /** What must not be in a log besides: who the two are, and shared task text (AC-45). */
        val PEOPLE = listOf("NickMarker", "alice@example.test", HELPER_EMAIL, SHARED, "shared-id")

        /** A valid body for each helper route that takes one, with `{id}` where a task id goes. */
        val bodies: Map<String, String> = emptyMap()
    }

    private val mailer = FakeMailer()

    /** A shared task, and private content in everything the server stores about a task, a day or busy time. */
    private suspend fun ApplicationTestBuilder.markedPlan(): User {
        val private =
            planTask(PRIVATE_ID, time = time(13, 37), title = "TitleMarker psykolog", note = "NoteMarker").copy(
                private = true,
                type = TaskType.APPOINTMENT,
                pictogram = "picmarker_vd37",
                subtasks = listOf(SubtaskDto("subtask-id-Tr22", "SubtaskMarker")),
            )
        val waiting = planTask("waiting-id-Zu68", title = "WaitingMarker").copy(private = true)
        val therapy =
            BusyBlockDto(DayOfWeek.entries, time(20), time(21), 1, 0, emptyList(), "BusyMarker terapi", private = true)
        val shared = planTask("shared-id", title = SHARED)
        val user = signedIn(plan.copy(busy = listOf(therapy)), private, waiting, shared)
        shouldApply(
            user.token,
            Action.EditOccurrence("a1", PRIVATE_ID, D, title = "OnceTitleMarker", note = "OnceNoteMarker"),
            mark("a2", PRIVATE_ID, D, "subtask-id-Tr22"),
            Action.MoveByHand("a3", PRIVATE_ID, D, day(1), time(13, 37)),
            Action.AnswerCheckIn("a4", CheckInKind.APPOINTMENT, PRIVATE_ID, D, CheckInAnswer.NO),
            Action.AnswerCheckIn("a5", CheckInKind.DAY_FEELING, null, D, CheckInAnswer.HEAVIER),
        )
        storeMadeRoomMove(user, "shared-id", madeRoomFor = PRIVATE_ID)
        putOnWaitingList("waiting-id-Zu68")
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
                setBody(bodies.getValue(route.toString()).replace("{id}", taskId))
            }
        }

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
                val helper = helperOf(user, Permission.entries.toSet())
                execute("UPDATE accounts SET nickname = CONCAT('NickMarker', id)")
                client.post("/auth/link") {
                    contentType(ContentType.Application.Json)
                    setBody("""{"email":"$HELPER_EMAIL"}""")
                }

                // The helper's session also reaches the phone's reads, which must stay on the helper's own account.
                val callable = routes.filter { it.isForHelpers || (it.path.startsWith("/api/") && it.method == "GET") }
                callable shouldContain ServedRoute("GET", PLAN)
                callable.forEach { route ->
                    val shared = call(route, helper, "shared-id")
                    val private = call(route, helper, PRIVATE_ID)
                    val unknown = call(route, helper, "no-such-id")
                    if (route.isForHelpers) withClue("$route works") { shared.status.isSuccess() shouldBe true }
                    withClue("$route answers a private id as an unknown one") {
                        private.status shouldBe unknown.status
                        private.bodyAsText() shouldBe unknown.bodyAsText()
                    }
                    listOf(shared, private).forEach { answer ->
                        (answer.bodyAsText() + answer.headers).shouldHoldNone(PRIVATE + PRIVATE_FACTS, "$route")
                    }
                }
                withClue("the plan does hold the shared task") { getPlan(helper).bodyAsText() shouldContain SHARED }
                logs.text().shouldHoldNone(listOf(user.token, helper), "the log")
            }
            withClue("the helper's request was logged") {
                logs.requestLines().map(::withoutDuration) shouldContain "GET $PLAN 200"
            }
            logs.text().shouldHoldNone(PRIVATE + PEOPLE, "the log")
        }
        mailer.sent.shouldNotBeEmpty()
        mailer.sent.forEach { "${it.subject} ${it.body}".shouldHoldNone(PRIVATE + SHARED, "an email") }
    }
}
