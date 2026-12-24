package app.stow.server.jobs

import app.stow.api.Action
import app.stow.server.testing.ActionTestSupport.add
import app.stow.server.testing.HelperAlertMailServerTest
import app.stow.server.testing.PlanTestSupport.D
import app.stow.server.testing.PlanTestSupport.at
import app.stow.server.testing.PlanTestSupport.day
import app.stow.server.testing.PlanTestSupport.settings
import app.stow.server.testing.PlanTestSupport.tick
import app.stow.server.testing.PlanTestSupport.time
import app.stow.server.testing.SubtaskTestSupport.shouldApply
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Timeout
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.time.Duration.Companion.seconds

/**
 * Spec 005 T-22, first part: the emails about alerts from the running server, at once, once a day and outside quiet
 * hours (AC-37, AC-38). The contract and the readings are on [HelperAlertMailServerTest].
 */
class HelperAlertMailJobsTest : HelperAlertMailServerTest() {
    private companion object {
        const val SENDING_SECONDS = 60L
    }

    @Test
    @Timeout(TIMEOUT_SECONDS)
    fun `AC-38 AC-17 an alert gives one email to the helper that says whose plan it is and nothing more`() =
        withMail {
            val alma = almaWith(plan, appointment().copy(title = "TaskMarker"))
            helperFor(alma)
            moveTo(D, time(12))

            notDone(alma)

            shouldHaveMailed(at(D, time(12)))
            val mail = mailer.sentTo(BO).single()
            mail.subject shouldBe "Noget i Almas plan har måske brug for dig"
            mail.body
                .lines()
                .map { it.trim() }
                .filterNot { it in setOf("", "Hej", "Hilsen Stow") } shouldBe
                listOf("Noget i Almas plan har måske brug for dig.", WEB_APP)
        }

    /** Both waits end at 10:00, so one look makes both alerts. */
    @Test
    @Timeout(TIMEOUT_SECONDS)
    fun `AC-37 alerts made together give one email and a later one gives its own`() =
        withMail {
            val alma = almaWith(plan, medicine("m"), medicine("n"), appointment())
            val bo = helperFor(alma)

            moveTo(D, time(10))
            shouldHaveMailed(at(D, time(10)))
            alertsOf(bo).size shouldBe 2
            moveTo(D, time(11))
            tick(alma.token, plan)
            shouldHaveMailed(at(D, time(10)))
            notDone(alma)

            shouldHaveMailed(at(D, time(10)), at(D, time(11)))
        }

    @Test
    @Timeout(TIMEOUT_SECONDS)
    fun `AC-37 alerts in quiet hours wait until they end and then give one email`() =
        withMail {
            val alma = almaWith(plan, appointment("a"), appointment("b"))
            helperFor(alma)

            moveTo(D, time(23))
            notDone(alma, "a")
            shouldHaveMailed()
            moveTo(day(1), time(2))
            notDone(alma, "b")
            moveTo(day(1), time(6, 59))
            shouldHaveMailed()
            moveTo(day(1), time(7))

            shouldHaveMailed(at(day(1), time(7)))
        }

    @Test
    @Timeout(TIMEOUT_SECONDS)
    fun `AC-37 with one summary a day the alerts of a day come at 8 the next morning and a quiet day gives none`() =
        withMail {
            val alma = almaWith(plan, appointment("a"), appointment("b"))
            set(helperFor(alma), alertSettings(daily = true))

            moveTo(D, time(10))
            notDone(alma, "a")
            moveTo(D, time(15))
            notDone(alma, "b")
            moveTo(day(1), time(7, 59))
            shouldHaveMailed()
            moveTo(day(1), time(8))
            shouldHaveMailed(at(day(1), time(8)))
            moveTo(day(2), time(8))

            shouldHaveMailed(at(day(1), time(8)))
        }

    /** 09:00 in Copenhagen is 03:00 in New York, where the quiet hours end at 13:00 in Copenhagen. */
    @Test
    @Timeout(TIMEOUT_SECONDS)
    fun `AC-37 quiet hours follow the user's time zone`() =
        withMail {
            val alma = almaWith(settings(timeZone = "America/New_York"), appointment())
            helperFor(alma)

            notDone(alma)
            moveTo(D, time(12, 59))
            shouldHaveMailed()
            moveTo(D, time(13))

            shouldHaveMailed(at(D, time(13)))
        }

    @Test
    @Timeout(TIMEOUT_SECONDS)
    fun `AC-37 when the user comes to another time zone what waits follows`() =
        withMail {
            val alma = almaWith(settings(timeZone = "America/New_York"), appointment())
            helperFor(alma)
            notDone(alma)
            moveTo(D, time(10))
            shouldHaveMailed()

            shouldApply(alma.token, Action.UpdatePlanSettings("home", plan))

            shouldHaveMailed(at(D, time(10)))
        }

    @Test
    @Timeout(TIMEOUT_SECONDS)
    fun `AC-37 a change of the settings moves the email that waits both to sooner and to later`() =
        withMail {
            val alma = almaWith(plan, appointment("a"), appointment("b"), appointment("c"))
            val bo = helperFor(alma)
            set(bo, alertSettings(daily = true))
            moveTo(D, time(12))
            notDone(alma, "a")
            shouldHaveMailed()

            set(bo, alertSettings())
            shouldHaveMailed(at(D, time(12)))

            moveTo(D, time(23))
            notDone(alma, "b")
            set(bo, alertSettings(quietEnd = "05:00"))
            moveTo(day(1), time(5))
            shouldHaveMailed(at(D, time(12)), at(day(1), time(5)))

            moveTo(day(1), time(23))
            notDone(alma, "c")
            set(bo, alertSettings(daily = true))
            moveTo(day(2), time(7))
            shouldHaveMailed(at(D, time(12)), at(day(1), time(5)))
            moveTo(day(2), time(8))
            shouldHaveMailed(at(D, time(12)), at(day(1), time(5)), at(day(2), time(8)))
        }

    @Test
    @Timeout(TIMEOUT_SECONDS)
    fun `AC-37 AC-38 an email that is due while the server is down goes once after the restart`() {
        withMail {
            val alma = almaWith(plan, appointment())
            helperFor(alma)
            moveTo(D, time(23))
            notDone(alma)
            shouldHaveMailed()
        }
        moveTo(day(1), time(9))

        withMail { shouldHaveMailed(at(day(1), time(9))) }
        withMail { shouldHaveMailed(at(day(1), time(9))) }
    }

    /** The first email is still being sent when the user goes on using the app and a second alert is made. */
    @Test
    @Timeout(TIMEOUT_SECONDS)
    fun `AC-38 a slow mail server holds up nobody and an alert made meanwhile gets its own email`() {
        val sending = CountDownLatch(1)
        val goOn = CountDownLatch(1)
        mailer.whileSending = {
            if (it == BO) {
                sending.countDown()
                goOn.await(SENDING_SECONDS, TimeUnit.SECONDS)
            }
        }
        withMail {
            try {
                val alma = almaWith(plan, appointment("a"), appointment("b"))
                val bo = helperFor(alma)
                moveTo(D, time(12))
                notDone(alma, "a")
                eventually("the email is being sent") { sending.count == 0L }

                withTimeout(10.seconds) {
                    shouldApply(alma.token, add("new", appointment("c")))
                    notDone(alma, "b")
                    alertsOf(bo).size shouldBe 2
                }
            } finally {
                goOn.countDown()
            }

            shouldHaveMailed(at(D, time(12)), at(D, time(12)))
        }
    }
}
