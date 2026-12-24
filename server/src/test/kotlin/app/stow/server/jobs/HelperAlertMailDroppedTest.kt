package app.stow.server.jobs

import app.stow.api.Action
import app.stow.server.testing.ActionTestSupport.add
import app.stow.server.testing.ActionTestSupport.delete
import app.stow.server.testing.ActionTestSupport.edit
import app.stow.server.testing.HelperAlertMailServerTest
import app.stow.server.testing.PlanTestSupport.D
import app.stow.server.testing.PlanTestSupport.at
import app.stow.server.testing.PlanTestSupport.day
import app.stow.server.testing.PlanTestSupport.time
import app.stow.server.testing.SubtaskTestSupport.shouldApply
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.shouldBe
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.ApplicationTestBuilder
import org.junit.jupiter.api.Timeout
import kotlin.test.Test

/**
 * Spec 005 T-22, first part: what is left to email when something has changed since the alert was made (AC-15, AC-16,
 * AC-19, AC-36, AC-37). The contract and the readings are on [HelperAlertMailServerTest].
 *
 * Each case is a user and a helper of its own. All alerts are made at 23:00, in quiet hours, so their emails wait
 * until 07:00, and one pair where nothing happens shows that they go then.
 */
class HelperAlertMailDroppedTest : HelperAlertMailServerTest() {
    private companion object {
        const val UNTOUCHED = "nothing"
        const val HANDLED = "/api/helper/handled"
        const val LEAVE = "/api/helper/connection"
    }

    private data class Pair(
        val user: User,
        val helper: User,
        val address: String,
    )

    private class Case(
        val name: String,
        val change: suspend ApplicationTestBuilder.(pair: Pair) -> Unit,
    )

    /** What stops the emails for a while, and what ends that. */
    private class Gap(
        val name: String,
        val start: suspend ApplicationTestBuilder.(pair: Pair) -> Unit,
        val end: suspend ApplicationTestBuilder.(pair: Pair) -> Unit,
    )

    private suspend fun ApplicationTestBuilder.pairs(names: List<String>): Map<String, Pair> =
        names
            .mapIndexed { index, name ->
                val user = signUp("User$index")
                shouldApply(user.token, Action.UpdatePlanSettings("settings", plan), add("add", appointment()))
                name to Pair(user, helperFor(user, nickname = "Helper$index"), "helper$index@example.test")
            }.toMap()

    private suspend fun ApplicationTestBuilder.end(pair: Pair) {
        remove(CONNECTION, pair.user).status shouldBe HttpStatusCode.NoContent
    }

    @Test
    @Timeout(TIMEOUT_SECONDS)
    fun `AC-16 AC-19 AC-36 nothing is emailed when the alert or the helper's right to it is gone by then`() =
        withMail {
            val cases =
                listOf(
                    Case("the task was done") { shouldApply(it.user.token, Action.MarkDone("done", "a", D)) },
                    Case("the alert was Handled") {
                        val id = alertsOf(it.helper).single().id
                        post(HANDLED, it.helper, """{"alerts": [$id]}""").status shouldBe HttpStatusCode.NoContent
                    },
                    Case("the task was made private") {
                        shouldApply(it.user.token, edit("hide", appointment().copy(private = true)))
                    },
                    Case("the task was deleted") { shouldApply(it.user.token, delete("delete", "a")) },
                    Case("the helper was paused") { post(PAUSE, it.user, until(day(3))).ok() },
                    Case("Get alerts was taken away") { change(it.user, SEE_ONLY).ok() },
                    Case("email was turned off") { set(it.helper, alertSettings(email = false)) },
                    Case("the user ended the connection") { end(it) },
                    Case("the helper left") { remove(LEAVE, it.helper).status shouldBe HttpStatusCode.NoContent },
                    Case("the two connected again") {
                        end(it)
                        join(it.user, it.helper, SUPPORT)
                    },
                )
            val pairs = pairs(cases.map { it.name } + UNTOUCHED)
            moveTo(D, time(23))
            pairs.values.forEach { notDone(it.user) }
            moveTo(D, time(23, 30))
            cases.forEach { withClue(it.name) { it.change(this, pairs.getValue(it.name)) } }

            moveTo(day(1), time(7))

            shouldHaveMailed(at(day(1), time(7)), address = pairs.getValue(UNTOUCHED).address)
            cases.forEach {
                withClue(it.name) { mailer.addresses shouldNotContain pairs.getValue(it.name).address }
            }
        }

    @Test
    @Timeout(TIMEOUT_SECONDS)
    fun `AC-15 AC-19 AC-37 an alert that is still open and was never emailed is emailed when it may be again`() =
        withMail {
            val gaps =
                listOf(
                    Gap("a pause", { post(PAUSE, it.user, until(day(3))).ok() }) { post(PAUSE, it.user, RESUME).ok() },
                    Gap("no Get alerts", { change(it.user, SEE_ONLY).ok() }) { change(it.user, SUPPORT).ok() },
                    Gap("email off", { set(it.helper, alertSettings(email = false)) }) {
                        set(it.helper, alertSettings())
                    },
                    Gap(
                        "a private task",
                        { shouldApply(it.user.token, edit("hide", appointment().copy(private = true))) },
                    ) { shouldApply(it.user.token, edit("show", appointment())) },
                )
            val pairs = pairs(gaps.map { it.name })
            moveTo(D, time(23))
            pairs.values.forEach { notDone(it.user) }
            gaps.forEach { withClue(it.name) { it.start(this, pairs.getValue(it.name)) } }
            moveTo(day(1), time(12))
            pairs.values.forEach { shouldHaveMailed(address = it.address) }

            gaps.forEach { withClue(it.name) { it.end(this, pairs.getValue(it.name)) } }

            gaps.forEach {
                withClue(it.name) {
                    shouldHaveMailed(at(day(1), time(12)), address = pairs.getValue(it.name).address)
                }
            }
        }

    /** The pause ends when the day starts, which is in the quiet hours. */
    @Test
    @Timeout(TIMEOUT_SECONDS)
    fun `AC-15 AC-37 after a pause that ends by itself the email waits until the quiet hours end`() =
        withMail {
            val alma = almaWith(plan, appointment("a"), appointment("b"))
            helperFor(alma)
            moveTo(D, time(23))
            notDone(alma, "a")
            post(PAUSE, alma, until(day(2))).ok()
            moveTo(day(1), time(12))
            notDone(alma, "b")
            shouldHaveMailed()
            moveTo(day(2), time(6, 59))
            shouldHaveMailed()

            moveTo(day(2), time(7))

            shouldHaveMailed(at(day(2), time(7)))
        }
}
