package app.stow.server.jobs

import app.stow.api.Action
import app.stow.server.testing.HelperAlertMailServerTest
import app.stow.server.testing.LogCapture
import app.stow.server.testing.PlanTestSupport.D
import app.stow.server.testing.PlanTestSupport.at
import app.stow.server.testing.PlanTestSupport.day
import app.stow.server.testing.PlanTestSupport.time
import app.stow.server.testing.SessionTestSupport.count
import app.stow.server.testing.SubtaskTestSupport.shouldApply
import app.stow.server.testing.TimedMailer
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain
import io.ktor.server.testing.ApplicationTestBuilder
import org.junit.jupiter.api.Timeout
import kotlin.test.Test

/**
 * Spec 005 T-22, first part: emails about alerts when the mail server refuses or storing fails (AC-38, AC-45). The
 * contract and the readings are on [HelperAlertMailServerTest].
 */
class HelperAlertMailFailuresTest : HelperAlertMailServerTest() {
    /** Alma, whose alert is made when the clock is where it is now and whose email to Bo is refused. */
    private suspend fun ApplicationTestBuilder.refusedMail(alma: User) {
        mailer.refused = setOf(BO)
        notDone(alma)
        eventually("the email is refused") { mailer.refusedCount > 0 }
        failureIsStored()
    }

    /**
     * Waits until the failed job is stored with its next try, which is counted from the clock as it is then. If the
     * clock moved before that, the next try would be later than the test expects.
     */
    private suspend fun failureIsStored() {
        eventually("the failure is stored") { count("scheduled_tasks", "consecutive_failures > 0") > 0 }
    }

    @Test
    @Timeout(TIMEOUT_SECONDS)
    fun `AC-38 a refused email is tried again within the hour and the alert is in Attention meanwhile`() =
        withMail {
            val alma = almaWith(plan, appointment())
            val bo = helperFor(alma)
            moveTo(D, time(12))
            refusedMail(alma)
            alertsOf(bo).map { it.taskId to it.closedAt } shouldBe listOf("a" to null)

            mailer.refused = emptySet()
            moveTo(D, time(13))

            shouldHaveMailed(at(D, time(13)))
            moveTo(D, time(15))
            shouldHaveMailed(at(D, time(13)))
        }

    @Test
    @Timeout(TIMEOUT_SECONDS)
    fun `AC-37 AC-38 a refused email is not tried again in quiet hours`() =
        withMail {
            val alma = almaWith(plan, appointment())
            helperFor(alma)
            moveTo(D, time(21, 58))
            refusedMail(alma)
            moveTo(D, time(22, 30))
            mailer.refused = emptySet()

            shouldHaveMailed()
            moveTo(day(1), time(6, 59))
            shouldHaveMailed()
            moveTo(day(1), time(7))

            shouldHaveMailed(at(day(1), time(7)))
        }

    @Test
    @Timeout(TIMEOUT_SECONDS)
    fun `AC-36 AC-38 a refused email is not tried again when the alert has closed`() =
        withMail {
            val alma = almaWith(plan, appointment())
            helperFor(alma)
            moveTo(D, time(12))
            refusedMail(alma)
            shouldApply(alma.token, Action.MarkDone("done", "a", D))

            mailer.refused = emptySet()
            moveTo(D, time(14))

            shouldHaveMailed()
        }

    /** The trigger stands for a crash after the mail server has taken the email and before that is stored. */
    @Test
    @Timeout(TIMEOUT_SECONDS)
    fun `AC-38 an email that was sent but not marked is sent once more and not again after that`() =
        withMail {
            val alma = almaWith(plan, appointment())
            helperFor(alma)
            execute(
                "CREATE TRIGGER broken BEFORE UPDATE ON $ALERTS_TABLE FOR EACH ROW " +
                    "IF NEW.account_id = ${alma.id} AND NOT (NEW.mailed_at <=> OLD.mailed_at) THEN " +
                    "SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'no'; END IF",
            )
            moveTo(D, time(12))
            notDone(alma)
            shouldHaveMailed(at(D, time(12)))

            failureIsStored()
            execute("DROP TRIGGER broken")
            moveTo(D, time(13))

            shouldHaveMailed(at(D, time(12)), at(D, time(13)))
            moveTo(D, time(15))
            shouldHaveMailed(at(D, time(12)), at(D, time(13)))
        }

    @Test
    @Timeout(TIMEOUT_SECONDS)
    fun `AC-45 no log line holds who gets the email or what it says also when it is refused`() {
        LogCapture().use { logs ->
            withMail {
                val alma = almaWith(plan, appointment().copy(title = "TitleMarker"))
                helperFor(alma)
                execute("UPDATE accounts SET nickname = CONCAT('NickMarker', id)")
                moveTo(D, time(12))
                refusedMail(alma)
                mailer.sentTo(BO).shouldBeEmpty()

                mailer.refused = emptySet()
                moveTo(D, time(13))
                shouldHaveMailed(at(D, time(13)))
            }
            val text = logs.text()
            val people = listOf("NickMarker", BO, "alma@example.test")
            val words = listOf("TitleMarker", WEB_APP, "har måske brug for dig", TimedMailer.MESSAGE_MARKER)
            (people + words).forEach { withClue(it) { text shouldNotContain it } }
        }
    }
}
