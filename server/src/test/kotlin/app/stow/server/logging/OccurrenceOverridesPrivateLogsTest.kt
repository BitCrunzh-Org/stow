package app.stow.server.logging

import app.stow.api.Action
import app.stow.api.RepeatRuleDto
import app.stow.server.testing.ActionTestSupport.actionJson
import app.stow.server.testing.ActionTestSupport.applied
import app.stow.server.testing.ActionTestSupport.batchJson
import app.stow.server.testing.ActionTestSupport.edit
import app.stow.server.testing.ActionTestSupport.postActions
import app.stow.server.testing.ActionTestSupport.postActionsBody
import app.stow.server.testing.ActionTestSupport.results
import app.stow.server.testing.ActionTestSupport.with
import app.stow.server.testing.ChangeFeedTestSupport.changesSince
import app.stow.server.testing.ChangeFeedTestSupport.snapshot
import app.stow.server.testing.LogCapture
import app.stow.server.testing.PlanServerTest
import app.stow.server.testing.PlanTestSupport.D
import app.stow.server.testing.PlanTestSupport.planTask
import app.stow.server.testing.PlanTestSupport.plans
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import kotlinx.datetime.DayOfWeek
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test

/**
 * T-35 (spec 003 AC-48; plan 003 "Override text counts as task text for the
 * logging rules"; design §8.5, §8.6; slice 002 AC-23 `PrivateLogsTest`): the
 * title and note changed for one time are task text. No log line holds them,
 * when they are stored, read back in the change feed, kept through a series
 * edit, or sent in a request that is refused; a refused request's answer
 * does not echo them.
 *
 * What a log may hold is checked on every event that reaches the Logback root
 * logger (see `LogCapture`). There is no helper serializer yet (plan 003:
 * "There is no helper serializer yet"), so dropping a private task's
 * changed values for helpers is not tested here; see the T-35 report.
 */
class OccurrenceOverridesPrivateLogsTest : PlanServerTest() {
    private companion object {
        const val TITLE = "OverrideTitleMarker Qm58 tandlæge"
        const val NOTE = "OverrideNoteMarker Hv27 husk kort"
        const val BAD_TITLE = "OverrideBadTitleMarker Zr64"
        const val BAD_NOTE = "OverrideBadNoteMarker Wk13"
        val MARKERS = listOf(TITLE, NOTE, BAD_TITLE, BAD_NOTE, "Qm58", "Hv27", "Zr64", "Wk13")
    }

    private val privateWeekly =
        planTask("w", repeat = RepeatRuleDto.Weekdays(listOf(DayOfWeek.TUESDAY))).copy(private = true)

    private fun editToday(id: String): Action =
        Action.EditOccurrence(id, taskId = "w", repeatDate = D, title = TITLE, energy = 2, note = NOTE)

    @Test
    fun `AC-48 no log line holds the title or note changed for one time`() {
        LogCapture().use { logs ->
            withServer {
                val alice = signedIn(plan, privateWeekly)
                val before = snapshot(alice.token)

                postActions(alice.token, editToday("c1")).results() shouldContainExactly listOf(applied("c1"))
                postActions(alice.token, edit("c2", privateWeekly.copy(title = "Ny titel")))
                withClue("the feed carries the changed text") {
                    val feed = changesSince(alice.token, before.cursor).feed
                    feed.occurrences.map { it.overrides?.title } shouldContainExactly listOf(TITLE)
                }
                snapshot(alice.token)
                val bad =
                    actionJson(editToday("c3"))
                        .with("title", JsonPrimitive(BAD_TITLE))
                        .with("note", JsonPrimitive(BAD_NOTE))
                        .with("energy", JsonPrimitive(4))
                postActionsBody(alice.token, batchJson(listOf(bad))).status shouldBe HttpStatusCode.BadRequest
                withClue("the edit was stored") {
                    plans
                        .occurrences(alice.id)
                        .single { it.repeatDate == D }
                        .overrides
                        ?.title shouldBe TITLE
                }
            }
            val captured = logs.text()
            withClue("the server logged its requests") { captured shouldContain "/api/actions" }
            MARKERS.forEach { marker -> withClue("log holds $marker") { captured shouldNotContain marker } }
        }
    }

    @Test
    fun `AC-48 a refused edit of one time does not echo its title or note in the answer`() =
        withServer {
            val alice = signedIn(plan, privateWeekly)
            val bad =
                actionJson(editToday("c1"))
                    .with("title", JsonPrimitive(BAD_TITLE))
                    .with("note", JsonPrimitive(BAD_NOTE))
                    .with("energy", JsonPrimitive(0))

            val response = postActionsBody(alice.token, batchJson(listOf(bad)))

            response.status shouldBe HttpStatusCode.BadRequest
            val body = response.bodyAsText()
            MARKERS.forEach { marker -> withClue("answer holds $marker") { body shouldNotContain marker } }
        }
}
