package app.stow.server.jobs

import app.stow.domain.helper.AlertMailTimes
import app.stow.domain.helper.Permission
import app.stow.server.db.Accounts
import app.stow.server.db.HelperConnectionsTable
import app.stow.server.helper.HelperAlertRows
import app.stow.server.helper.HelperConnection
import app.stow.server.helper.UnmailedAlert
import app.stow.server.helper.changing
import app.stow.server.helper.lockAccounts
import app.stow.server.helper.now
import app.stow.server.helper.storedAlertSettings
import app.stow.server.helper.storedZone
import app.stow.server.mail.HelperAlertMail
import app.stow.server.mail.Mailer
import com.github.kagkarlsson.scheduler.SchedulerClient
import com.github.kagkarlsson.scheduler.task.CompletionHandler
import com.github.kagkarlsson.scheduler.task.FailureHandler
import com.github.kagkarlsson.scheduler.task.helper.CustomTask
import com.github.kagkarlsson.scheduler.task.helper.Tasks
import org.jetbrains.exposed.v1.core.Column
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.select
import java.time.Clock
import java.time.Duration
import javax.sql.DataSource
import kotlin.time.Instant

/**
 * The jobs that email a helper about their alerts (spec 005 AC-37, AC-38; plan
 * 005 "Alerts"): one for each connection, while an alert waits for its email.
 * The job's instance id is the connection id and it carries no data.
 *
 * The job sends one email about every alert that waits, if the connection, the
 * alerts and the settings as they are just then allow it. The mail server is
 * called outside any transaction, and only then are those very alerts marked. So
 * a crash in between gives one email too many and never none.
 *
 * A failed email is tried again after [RETRY_AFTER], which looks at it all
 * anew. The job of a connection where nothing can be sent, or that has ended,
 * removes itself.
 */
class AlertMailJobs(
    dataSource: DataSource,
    private val clock: Clock,
    private val mailer: Mailer,
    private val mail: HelperAlertMail,
    /** The address of the helper web app. */
    private val link: String,
) {
    private val database = Database.connect(dataSource)

    internal val task: CustomTask<Void> =
        Tasks
            .custom(TASK_NAME, Void::class.java)
            .onFailure(FailureHandler.OnFailureRetryLater(RETRY_AFTER))
            .execute { instance, _ ->
                val connectionId = instance.id.toLong()
                withPrivateFailure { sendWhatWaits(connectionId) }
                CompletionHandler { complete, operations ->
                    withPrivateFailure {
                        // Also a change made since the email was written counts: it has left this running job alone.
                        withLockedConnection(database, connectionId) { connection ->
                            val next =
                                connection?.let {
                                    nextMail(it, HelperAlertRows.waitingForMail(it.id), clock.now())
                                }
                            if (next == null) operations.remove() else operations.reschedule(complete, next.toJava())
                        }
                    }
                }
            }

    private val client: SchedulerClient by lazy {
        schedulerClient(TransactionDataSource(dataSource), clock, task)
    }

    /**
     * Sets the job of [connection] by what waits now, inside the caller's
     * transaction, which has locked the user's account and the connection.
     *
     * It does not ask what the helper may do: that may be about to change in
     * this transaction, and the job asks when it runs. A job whose last email
     * failed is left to its next try, so that a mail server that is down is not
     * tried again at every change to the plan.
     */
    fun schedule(connection: HelperConnection) {
        val planned = client.getScheduledExecution(task.instance(connection.id.toString()))
        val isToTryAgain = planned.map { it.consecutiveFailures > 0 }.orElse(false)
        if (!isToTryAgain) {
            val next = timeFor(connection, HelperAlertRows.waitingForMail(connection.id), clock.now())
            client.keep(task, connection.id, next?.toJava())
        }
    }

    private fun sendWhatWaits(connectionId: Long) {
        val letter = withLockedConnection(database, connectionId) { it?.let(::letterFor) } ?: return
        mailer.send(letter.to, mail.subject(letter.nickname), mail.body(letter.nickname, link))
        changing(database) {
            if (lockAccounts(letter.userId)) HelperAlertRows.markMailed(letter.alertIds, clock.now())
        }
    }

    /** The email that may go to the helper of [connection] now, or null. */
    private fun letterFor(connection: HelperConnection): Letter? {
        val waiting = HelperAlertRows.waitingForMail(connection.id)
        val now = clock.now()
        if (nextMail(connection, waiting, now) != now) return null
        return Letter(
            userId = connection.userId,
            to = ofAccount(connection.helperId, Accounts.email),
            nickname = ofAccount(connection.userId, Accounts.nickname),
            alertIds = waiting.map { it.id },
        )
    }

    private fun ofAccount(
        accountId: Long,
        column: Column<String>,
    ): String =
        Accounts
            .select(column)
            .where { Accounts.id eq accountId }
            .single()[column]

    /** When the email about [waiting] may go, [now] or later, by the access as it is; null for not as things are. */
    private fun nextMail(
        connection: HelperConnection,
        waiting: List<UnmailedAlert>,
        now: Instant,
    ): Instant? {
        val access = connection.access
        val afterPause = maxOf(now, access.pausedUntil ?: now)
        val getsAlerts = Permission.GET_ALERTS in access.effective(afterPause)
        return if (getsAlerts) timeFor(connection, waiting, afterPause) else null
    }

    /** When the email about [waiting] may go, [from] or later, by the settings alone. */
    private fun timeFor(
        connection: HelperConnection,
        waiting: List<UnmailedAlert>,
        from: Instant,
    ): Instant? {
        val oldest = waiting.minOfOrNull { it.madeAt }
        val settings = storedAlertSettings(HelperConnectionsTable.id eq connection.id)
        if (oldest == null || settings == null) return null
        return AlertMailTimes.next(settings, storedZone(connection.userId), oldest, from)
    }

    /** What an email needs. Not a data class, so it does not show who it is for when it is printed (AC-45). */
    private class Letter(
        val userId: Long,
        val to: String,
        val nickname: String,
        val alertIds: List<Long>,
    )

    private companion object {
        const val TASK_NAME = "mail-alerts"
        val RETRY_AFTER: Duration = Duration.ofMinutes(15)
    }
}
