package app.stow.server.routes

import app.stow.api.Action
import app.stow.api.helper.SentAlertDto
import app.stow.api.helper.SentAlertsResponse
import app.stow.domain.helper.AlertEnd
import app.stow.server.testing.ActionTestSupport.delete
import app.stow.server.testing.ActionTestSupport.edit
import app.stow.server.testing.HelperTransparencyServerTest
import app.stow.server.testing.PlanTestSupport.D
import app.stow.server.testing.PlanTestSupport.at
import app.stow.server.testing.PlanTestSupport.day
import app.stow.server.testing.PlanTestSupport.kotlinInstant
import app.stow.server.testing.PlanTestSupport.time
import app.stow.server.testing.SubtaskTestSupport.shouldApply
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.ktor.client.request.get
import io.ktor.http.HttpStatusCode
import kotlin.test.Test

/**
 * Spec 005 T-19, first part: "Alerts sent" (AC-40, with AC-12, AC-15, AC-16, AC-19 and AC-36). The contract and the
 * readings are on [HelperTransparencyServerTest]. No jobs run here, so none of these alerts has been emailed.
 */
class HelperSentAlertsRouteTest : HelperTransparencyServerTest() {
    private companion object {
        const val PAGE = 50
    }

    @Test
    fun `AC-40 every alert the helper saw is listed newest first with how it went also long after`() =
        withServer {
            val alma = almaWith(plan, medicine("m"), medicine("n", time = time(8, 30)), medicine("o", time = time(9)))
            val bo = helperFor(alma)
            sent(alma) shouldBe SentAlertsResponse(emptyList())
            lookAt(alma, D, time(10), time(10, 30), time(11))
            val seen = alertsOf(bo)
            seen.map { it.taskId } shouldBe listOf("o", "n", "m")

            withClue("as the helper sees them") { sentAlerts(alma) shouldBe seen.map { SentAlertDto(it, "Bo") } }

            clock.setTo(at(D, time(11, 10)))
            shouldApply(alma.token, Action.MarkDone("done", "m", D))
            clock.setTo(at(D, time(11, 20)))
            post(HANDLED, bo, """{"alerts": [${seen[1].id}]}""").status shouldBe HttpStatusCode.NoContent
            val wentSo =
                listOf(
                    SentAlertDto(seen[0], "Bo"),
                    SentAlertDto(seen[1], "Bo", handledAt = kotlinInstant(at(D, time(11, 20)))),
                    SentAlertDto(seen[2].closed(AlertEnd.DONE, at(D, time(11, 10))), "Bo"),
                )
            sentAlerts(alma) shouldBe wentSo

            clock.setTo(at(day(40), time(9)))
            withClue("the helper no longer sees the closed ones") { alertsOf(bo) shouldBe seen.take(1) }
            sentAlerts(alma) shouldBe wentSo
            shouldApply(alma.token, delete("delete", "o"))
            val deleted = SentAlertDto(seen[0].closed(AlertEnd.DELETED, at(day(40), time(9))), "Bo")
            sentAlerts(alma) shouldBe listOf(deleted) + wentSo.drop(1)
        }

    @Test
    fun `AC-40 an alert reads as it did then through a private and deleted task a pause an ending and a new helper`() =
        withServer {
            val task = medicine(title = "Medicin æøå")
            val alma = almaWith(plan, task, medicine("n", date = day(1)), medicine("k", date = day(2)))
            val bo = helperFor(alma)
            lookAt(alma, D, time(10))
            shouldApply(alma.token, Action.MarkDone("done", "m", D))
            val before = sentAlerts(alma)
            before.map { it.alert.title to it.nickname } shouldBe listOf("Medicin æøå" to "Bo")

            shouldApply(alma.token, edit("hide", task.copy(title = "Vitaminer", private = true)))
            withClue("private now") { sentAlerts(alma) shouldBe before }
            shouldApply(alma.token, delete("delete", "m"))
            execute("UPDATE accounts SET nickname = 'Other' WHERE id = ${bo.id}")
            withClue("deleted, and the helper has a new name") { sentAlerts(alma) shouldBe before }
            post(PAUSE, alma, until(day(5))).ok()
            lookAt(alma, day(1), time(10))
            withClue("during a pause, in which nothing is sent") { sentAlerts(alma) shouldBe before }
            remove(CONNECTION, alma).status shouldBe HttpStatusCode.NoContent
            withClue("after the ending") { sentAlerts(alma) shouldBe before }
            execute("DELETE FROM accounts WHERE id = ${bo.id}")
            withClue("without the helper's account") { sentAlerts(alma) shouldBe before }

            clock.setTo(at(day(2), time(9)))
            val eva = helperFor(alma, nickname = "Eva")
            lookAt(alma, day(2), time(10))
            sentAlerts(alma) shouldBe alertsOf(eva).map { SentAlertDto(it, "Eva") } + before
            sentAlerts(alma).size shouldBe before.size + 1
        }

    @Test
    fun `AC-10 AC-40 only the user gets the list of alerts about them`() =
        withServer {
            val alma = almaWith(plan, medicine())
            val bo = helperFor(alma)
            lookAt(alma, D, time(10))
            withClue("precondition") { sentAlerts(alma).size shouldBe 1 }

            client.get(SENT_ALERTS).status shouldBe HttpStatusCode.Unauthorized
            listOf("the helper" to bo, "another user" to signUp("Carl")).forEach { (who, other) ->
                withClue(who) {
                    sent(other) shouldBe SentAlertsResponse(emptyList())
                    sent(other, "?before=$UNKNOWN_MOVE_ID") shouldBe SentAlertsResponse(emptyList())
                }
            }
        }

    @Test
    fun `AC-40 a long list of alerts comes in pages as the activity does`() =
        withServer {
            val alma = signUp("Alma")
            val rows =
                (1..2 * PAGE).joinToString {
                    "(${alma.id}, 'WAITING', 't$it', '2026-12-15', 'Task $it', '2026-12-15 08:00:00')"
                }
            execute(
                "INSERT INTO helper_alerts (account_id, kind, task_id, repeat_date, title, made_at) VALUES $rows",
            )

            val first = sent(alma)
            val second = sent(alma, "?before=${first.next}")

            first.alerts.size shouldBe PAGE
            second.next shouldBe null
            (first.alerts + second.alerts).map { it.alert.title } shouldContainExactly
                (2 * PAGE downTo 1).map { "Task $it" }
            val last =
                second.alerts
                    .last()
                    .alert.id
            sent(alma, "?before=$last") shouldBe SentAlertsResponse(emptyList())
            read("$SENT_ALERTS?before=x", alma).shouldRefuse(HttpStatusCode.BadRequest, "invalid_request")
        }
}
