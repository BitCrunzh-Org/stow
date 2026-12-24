package app.stow.server.testing

import app.stow.api.Action
import app.stow.api.TaskDto
import app.stow.domain.CheckInAnswer
import app.stow.domain.CheckInKind
import app.stow.domain.IfNotDone
import app.stow.server.testing.ActionTestSupport.add
import app.stow.server.testing.HelperWebTestSupport.send
import app.stow.server.testing.PlanTestSupport.D
import app.stow.server.testing.PlanTestSupport.at
import app.stow.server.testing.PlanTestSupport.planTask
import app.stow.server.testing.RequestLogSupport.withServer
import app.stow.server.testing.SubtaskTestSupport.shouldApply
import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.ApplicationTestBuilder
import kotlinx.coroutines.delay
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import java.time.Duration
import kotlin.test.fail

/**
 * Base for the tests of the emails about alerts (spec 005 T-22, first part; AC-36, AC-37, AC-38 and AC-45, with AC-15,
 * AC-16, AC-17 and AC-19). When an email may go is decided by `AlertMailTimes` in `shared/domain` and tested there;
 * the settings are in `HelperAlertSettingsRouteTest` and the words in `HelperAlertMailTest`.
 *
 * Contract assumed here (for the implementer):
 * - A job for each connection, kept in the database, sends one email about every alert that waits, when
 *   `AlertMailTimes.next` says so, with the `Mailer` of `Application.module` to the address of the helper's account.
 *   The link is `STOW_PUBLIC_BASE_URL` + `/helper`, without a token. Whether it is the job of `AlertJobs` or one of
 *   its own is open. `ReplanJobs(dataSource, clock)` must still work without a mailer.
 * - An alert waits while it is open (neither closed nor Handled), its task is there and shared, and it was never
 *   mailed. An email goes only while the connection is there, not paused, with "Get alerts" and email on. All of it is
 *   read when the email is about to go.
 * - `helper_alerts.mailed_at` (V20), null until then, is when the email about it was sent.
 * - The mail server is called outside any transaction: what waits is read, then it is sent, then those very alerts are
 *   marked. One made meanwhile gets its own email.
 * - The job is set in the transaction of what changes when it is due: a new alert, the alert settings, the user's time
 *   zone, a pause, a resume, and a permission given back. For the last three it must count with the access as it is
 *   after the change, while `HelperAlerts` looks at the plan before it.
 *
 * Readings (where the spec leaves it open, the smallest one):
 * 1. What cannot be mailed now is not thrown away: an alert from before a pause, while email was off or without the
 *    permission is mailed when that is over, if it is still open and was never mailed. That is one rule with nothing
 *    more to store, and as with Attention, where it is back too. AC-15 is about alerts that were never made.
 * 2. An ended connection is the end of its alerts (AC-16), also when the two connect again.
 * 3. Sending comes before marking, so a crash or a failure between the two gives one email too many and never none.
 *    The email says nothing new, so a second one does no harm.
 * 4. A failed email is tried again within the hour, but not in quiet hours, for as long as something waits.
 *
 * As in `HelperAlertJobsTest` the server polls its jobs often and reads the test's clock. That nothing is sent is seen
 * from another helper, Dina, who has no quiet hours: see [jobsHaveRun].
 */
abstract class HelperAlertMailServerTest : HelperAlertsServerTest() {
    companion object {
        const val ALERT_SETTINGS = "/api/helper/alert-settings"
        const val WEB_APP = "https://stow.example.test/helper"
        const val BO = "bo@example.test"
        const val TIMEOUT_SECONDS = 120L
        private const val DINA = "dina@example.test"
        private const val TRIES = 600
        private const val TRY_MILLIS = 50L
        private const val ROUNDS = 40
        private const val ALWAYS = "00:00"
        private val FAST_POLLING: Duration = Duration.ofMillis(100)

        @Suppress("LongParameterList") // The five settings, each named by those who change it.
        fun alertSettings(
            email: Boolean = true,
            browser: Boolean = true,
            daily: Boolean = false,
            quietStart: String = "22:00",
            quietEnd: String = "07:00",
        ) = """{"email": $email, "browser": $browser, "daily": $daily,
            "quietStart": "$quietStart", "quietEnd": "$quietEnd"}"""
    }

    protected val mailer = TimedMailer(clock)
    private var carl: User? = null
    private var round = 0

    /** An Anchored task on D; [notDone] gives an alert about it. */
    protected fun appointment(id: String = "a"): TaskDto {
        val task = planTask(id, anchored = true, title = "Task $id")
        return task.copy(ifNotDone = IfNotDone.TELL_HELPER)
    }

    protected fun withMail(block: suspend ApplicationTestBuilder.() -> Unit) =
        withServer(clock, mailer, jobsPollingInterval = FAST_POLLING) {
            startApplication()
            if (carl == null) carl = userWithDina()
            block()
        }

    private suspend fun ApplicationTestBuilder.userWithDina(): User {
        val user = signUp("Carl")
        val tasks = List(ROUNDS) { add("add-$it", appointment("round-$it")) }
        shouldApply(user.token, Action.UpdatePlanSettings("settings", plan), *tasks.toTypedArray())
        set(helperFor(user, nickname = "Dina"), alertSettings(quietStart = ALWAYS, quietEnd = ALWAYS))
        return user
    }

    /**
     * Waits until every job that is due by now has run: twice, one after the other, a new alert to Dina is made and
     * her email about it has come.
     */
    protected suspend fun ApplicationTestBuilder.jobsHaveRun() =
        repeat(2) {
            notDone(checkNotNull(carl), "round-$round")
            round++
            eventually("Dina has $round emails") { mailer.sentTo(DINA).size == round }
        }

    protected suspend fun eventually(
        what: String,
        holds: suspend () -> Boolean,
    ) {
        repeat(TRIES) {
            if (holds()) return
            delay(TRY_MILLIS)
        }
        fail("Waited in vain until $what")
    }

    /** [user] answers that [taskId] on D did not happen, which gives the helper an alert now. */
    protected suspend fun ApplicationTestBuilder.notDone(
        user: User,
        taskId: String = "a",
    ) = shouldApply(
        user.token,
        Action.AnswerCheckIn("no-$taskId", CheckInKind.APPOINTMENT, taskId, D, CheckInAnswer.NO),
    )

    /** [helper] changes the alert settings to [json], from [alertSettings]. */
    protected suspend fun ApplicationTestBuilder.set(
        helper: User,
        json: String,
    ) = withClue(json) {
        send(HttpMethod.Patch, ALERT_SETTINGS, json, bearer = helper.token).status shouldBe HttpStatusCode.NoContent
    }

    protected fun moveTo(
        date: LocalDate,
        time: LocalTime,
    ) = clock.setTo(at(date, time))

    /** All jobs due by now have run, and the emails to [address] were sent at these times and no others. */
    protected suspend fun ApplicationTestBuilder.shouldHaveMailed(
        vararg at: java.time.Instant,
        address: String = BO,
    ) {
        eventually("$address has ${at.size} emails") { mailer.sentTo(address).size >= at.size }
        jobsHaveRun()
        mailer.sentTo(address).map { it.at } shouldBe at.toList()
    }
}
