package app.stow.server.logging

import app.stow.api.Action
import app.stow.api.BusyBlockDto
import app.stow.server.testing.ActionTestSupport.applied
import app.stow.server.testing.ActionTestSupport.postActions
import app.stow.server.testing.ActionTestSupport.results
import app.stow.server.testing.ChangeFeedTestSupport.changesSince
import app.stow.server.testing.ChangeFeedTestSupport.snapshot
import app.stow.server.testing.LogCapture
import app.stow.server.testing.PlanServerTest
import app.stow.server.testing.PlanTestSupport.plans
import app.stow.server.testing.PlanTestSupport.time
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import kotlinx.datetime.DayOfWeek
import kotlin.test.Test

/**
 * T-37 (spec 003 AC-50 "Busy titles are task text for the logging rules";
 * design §8 rule 6; slice 002 AC-23 `PrivateLogsTest`): no log line holds a
 * busy title, private or not, when it is stored, read back in the change
 * feed, or sent in a request that is refused; a refused request's answer
 * does not echo it.
 *
 * What a log may hold is checked on every event that reaches the Logback root
 * logger (see `LogCapture`).
 */
class BusyTitlePrivateLogsTest : PlanServerTest() {
    private companion object {
        const val PRIVATE_TITLE = "BusyPrivateMarker Jt41 terapi"
        const val OPEN_TITLE = "BusyOpenMarker Pd92 skole"
        const val NEW_TITLE = "BusyNewMarker Lx07 job"

        /** 61 code points, one over the limit, so the request is refused. */
        val TOO_LONG_TITLE = "BusyTooLongMarker Ns35 " + "x".repeat(38)
        val MARKERS =
            listOf(PRIVATE_TITLE, OPEN_TITLE, NEW_TITLE, TOO_LONG_TITLE, "Jt41", "Pd92", "Lx07", "Ns35")
    }

    private fun block(
        day: DayOfWeek,
        title: String,
        private: Boolean,
    ): BusyBlockDto =
        BusyBlockDto(
            days = listOf(day),
            start = time(14),
            end = time(15),
            energy = 2,
            restAfterMinutes = 0,
            pauses = emptyList(),
            title = title,
            private = private,
        )

    private val titled =
        plan.copy(
            busy =
                listOf(
                    block(DayOfWeek.TUESDAY, PRIVATE_TITLE, private = true),
                    block(DayOfWeek.MONDAY, OPEN_TITLE, private = false),
                ),
        )

    @Test
    fun `AC-50 the too long marker title really is over the 60 character limit`() {
        TOO_LONG_TITLE.codePointCount(0, TOO_LONG_TITLE.length) shouldBe 61
    }

    @Test
    fun `AC-50 no log line holds a busy title`() {
        LogCapture().use { logs ->
            withServer {
                val alice = signedIn(plan)
                val before = snapshot(alice.token)

                postActions(alice.token, Action.UpdatePlanSettings("c1", titled)).results() shouldContainExactly
                    listOf(applied("c1"))
                withClue("the feed carries the busy titles") {
                    val busy =
                        changesSince(alice.token, before.cursor)
                            .feed.settings
                            .shouldNotBeNull()
                            .busy
                    busy.map { it.title } shouldContainExactly listOf(PRIVATE_TITLE, OPEN_TITLE)
                }
                val renamed = titled.copy(busy = titled.busy.map { it.copy(title = NEW_TITLE) })
                postActions(alice.token, Action.UpdatePlanSettings("c2", renamed)).results() shouldContainExactly
                    listOf(applied("c2"))
                snapshot(alice.token)
                val bad = titled.copy(busy = titled.busy + block(DayOfWeek.FRIDAY, TOO_LONG_TITLE, private = true))
                postActions(alice.token, Action.UpdatePlanSettings("c3", bad)).status shouldBe
                    HttpStatusCode.BadRequest
                withClue("the renamed settings were stored") { plans.settings(alice.id) shouldBe renamed }
            }
            val captured = logs.text()
            withClue("the server logged its requests") { captured shouldContain "/api/actions" }
            MARKERS.forEach { marker -> withClue("log holds $marker") { captured shouldNotContain marker } }
        }
    }

    @Test
    fun `AC-50 a refused busy title is not echoed in the answer`() =
        withServer {
            val alice = signedIn(plan)
            val bad = titled.copy(busy = titled.busy + block(DayOfWeek.FRIDAY, TOO_LONG_TITLE, private = true))

            val response = postActions(alice.token, Action.UpdatePlanSettings("c1", bad))

            response.status shouldBe HttpStatusCode.BadRequest
            val body = response.bodyAsText()
            MARKERS.forEach { marker -> withClue("answer holds $marker") { body shouldNotContain marker } }
        }
}
