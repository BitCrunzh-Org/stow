package app.stow.server.jobs

import app.stow.api.Action
import app.stow.api.RepeatRuleDto
import app.stow.api.helper.HelperAlertDto
import app.stow.domain.helper.AlertEnd
import app.stow.server.testing.ActionTestSupport.add
import app.stow.server.testing.HelperAlertsServerTest
import app.stow.server.testing.LogCapture
import app.stow.server.testing.PlanTestSupport.D
import app.stow.server.testing.PlanTestSupport.at
import app.stow.server.testing.PlanTestSupport.day
import app.stow.server.testing.PlanTestSupport.occurrence
import app.stow.server.testing.PlanTestSupport.time
import app.stow.server.testing.RequestLogSupport.withServer
import app.stow.server.testing.SessionTestSupport.count
import app.stow.server.testing.SubtaskTestSupport.shouldApply
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldNotContain
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.ApplicationTestBuilder
import kotlinx.coroutines.delay
import org.junit.jupiter.api.Timeout
import java.time.Duration
import kotlin.test.Test
import kotlin.test.fail

/**
 * Spec 005 T-20, second part: Late alerts from the running server, without
 * anybody doing anything (AC-35; plan 005 "Alerts"; ADR-0005 "Jobs"). The
 * contract and the readings are on [HelperAlertsServerTest].
 *
 * As in `ReplanSchedulerTest` the server polls its jobs often and reads the
 * test's clock. A test moves the clock past the end of a wait and waits for the
 * alert. That something gives no alert is seen from another alert that was due
 * at the same time or later.
 */
class HelperAlertJobsTest : HelperAlertsServerTest() {
    private companion object {
        val FAST_POLLING: Duration = Duration.ofMillis(100)
        const val TRIES = 600
        const val TRY_MILLIS = 50L
        const val TIMEOUT_SECONDS = 90L
    }

    private fun withJobs(block: suspend ApplicationTestBuilder.() -> Unit) =
        withServer(clock, jobsPollingInterval = FAST_POLLING, block = block)

    private suspend fun eventually(
        what: String,
        holds: suspend () -> Boolean,
    ) {
        repeat(TRIES) {
            if (holds()) return
            delay(TRY_MILLIS)
        }
        fail("Waited in vain until $what")
    }

    /** The alerts [helper] gets once there are [count]. */
    private suspend fun ApplicationTestBuilder.awaitAlerts(
        helper: User,
        count: Int,
    ): List<HelperAlertDto> {
        eventually("the helper has $count alerts") { alertsOf(helper).size >= count }
        return alertsOf(helper)
    }

    @Test
    @Timeout(TIMEOUT_SECONDS)
    fun `AC-35 a wait that ends gives its alert then also when the reminder was postponed`() =
        withJobs {
            val alma = almaWith(plan, medicine())
            val bo = helperFor(alma)
            shouldApply(
                alma.token,
                Action.PostponeReminder("later", "m", D, 60),
                add("added after they were connected", medicine("n", time = time(8, 30))),
            )

            clock.setTo(at(D, time(9, 59)))
            clock.setTo(at(D, time(10)))
            awaitAlerts(bo, 1).shouldBeAlerts(lateAlert())
            clock.setTo(at(D, time(10, 30)))

            awaitAlerts(bo, 2).shouldBeAlerts(lateAlert("n", time = time(8, 30)), lateAlert())
        }

    /** Alma has 30 minutes before Bo is told and 60 before Stow finds the task another time. */
    @Test
    @Timeout(TIMEOUT_SECONDS)
    fun `AC-35 AC-36 when Stow moves the late task its alert closes and the wait starts again from the new time`() =
        withJobs {
            val alma = almaWith(plan, medicine(time = time(10), anchored = false, waitMinutes = 30))
            val bo = helperFor(alma)
            clock.setTo(at(D, time(10, 30)))
            val first = lateAlert(time = time(10), madeAt = at(D, time(10, 30)))
            awaitAlerts(bo, 1).shouldBeAlerts(first)

            clock.setTo(at(D, time(11)))
            eventually("Stow has moved it") { occurrence(alma.id, "m", D).moveCount == 1 }

            val closed = first.closed(AlertEnd.MOVED, at(D, time(11)))
            alertsOf(bo).shouldBeAlerts(closed)
            val moved = occurrence(alma.id, "m", D)
            val newTime = moved.time.shouldNotBeNull()
            withClue("precondition: another slot") { (moved.date to newTime) shouldNotBe (D to time(10)) }
            val again = at(moved.date, newTime) + Duration.ofMinutes(30)
            clock.setTo(again)
            val second = lateAlert(time = newTime, madeAt = again).copy(date = moved.date)
            awaitAlerts(bo, 2).shouldBeAlerts(second, closed)
        }

    @Test
    @Timeout(TIMEOUT_SECONDS)
    fun `AC-35 a wait that ends while the server is down gives its alert once after the restart`() {
        var helper: User? = null
        withJobs { helper = helperFor(almaWith(plan, medicine(), medicine("n", time = time(9)))) }
        val bo = helper.shouldNotBeNull()
        clock.setTo(at(D, time(10, 20)))

        val late = lateAlert(madeAt = at(D, time(10, 20)))
        withJobs { awaitAlerts(bo, 1).shouldBeAlerts(late) }
        withJobs {
            startApplication()
            clock.setTo(at(D, time(11)))
            awaitAlerts(bo, 2).shouldBeAlerts(lateAlert("n", time = time(9)), late)
        }
    }

    @Test
    @Timeout(TIMEOUT_SECONDS)
    fun `AC-16 AC-35 an ended connection gives no alert and another user's helper gets only their own`() =
        withJobs {
            val alma = almaWith(plan, medicine())
            helperFor(alma)
            val carl = signUp("Carl")
            shouldApply(carl.token, Action.UpdatePlanSettings("s", plan), add("a", medicine()))
            val dina = helperFor(carl, nickname = "Dina")
            remove(CONNECTION, alma).status shouldBe HttpStatusCode.NoContent

            clock.setTo(at(D, time(10)))

            awaitAlerts(dina, 1).shouldBeAlerts(lateAlert())
            count(ALERTS_TABLE) shouldBe 1
        }

    @Test
    @Timeout(TIMEOUT_SECONDS)
    fun `AC-15 doses missed during a pause do not come later and the next one after it does`() =
        withJobs {
            val alma = almaWith(plan, medicine(repeat = RepeatRuleDto.Daily))
            val bo = helperFor(alma)
            post(PAUSE, alma, until(day(2))).ok()

            clock.setTo(at(day(1), time(12)))
            clock.setTo(at(day(2), time(9)))
            alertsOf(bo).shouldBeEmpty()
            clock.setTo(at(day(2), time(10)))

            awaitAlerts(bo, 1).shouldBeAlerts(lateAlert(date = day(2)))
        }

    /**
     * The trigger makes storing fail. It counts the tries in a table that does
     * not take part in the transaction, so the count stays.
     */
    @Test
    @Timeout(TIMEOUT_SECONDS)
    fun `AC-45 a look that fails is tried again and no log line holds task text or names`() {
        val hidden = medicine("p", title = "PrivateMarker").copy(private = true)
        LogCapture().use { logs ->
            withJobs {
                val alma = almaWith(plan, medicine(title = "SharedMarker"), hidden)
                val bo = helperFor(alma)
                execute("UPDATE accounts SET nickname = CONCAT('NickMarker', id)")
                execute("CREATE TABLE tries (n INT) ENGINE = MyISAM")
                execute(
                    "CREATE TRIGGER broken BEFORE INSERT ON $ALERTS_TABLE FOR EACH ROW BEGIN " +
                        "INSERT INTO tries VALUES (1); SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'no'; END",
                )
                clock.setTo(at(D, time(10)))
                eventually("the look has failed") { count("tries") > 0 }
                alertsOf(bo).shouldBeEmpty()

                execute("DROP TRIGGER broken")
                eventually("it is tried again") {
                    clock.advanceBy(Duration.ofMinutes(5))
                    alertsOf(bo).isNotEmpty()
                }

                alertsOf(bo).map { it.taskId to it.title } shouldBe listOf("m" to "SharedMarker")
            }
            val text = logs.text()
            listOf("SharedMarker", "PrivateMarker", "NickMarker", "alma@example.test", "bo@example.test").forEach {
                withClue(it) { text shouldNotContain it }
            }
        }
    }
}
