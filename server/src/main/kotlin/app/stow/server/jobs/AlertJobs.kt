package app.stow.server.jobs

import app.stow.server.helper.HelperAlerts
import app.stow.server.helper.HelperConnection
import app.stow.server.helper.now
import app.stow.server.store.TaskStore
import com.github.kagkarlsson.scheduler.SchedulerClient
import com.github.kagkarlsson.scheduler.task.CompletionHandler
import com.github.kagkarlsson.scheduler.task.helper.CustomTask
import com.github.kagkarlsson.scheduler.task.helper.Tasks
import org.jetbrains.exposed.v1.jdbc.Database
import java.time.Clock
import javax.sql.DataSource

/**
 * The jobs that make an alert when a wait ends and nobody does anything (spec
 * 005 AC-35 "Late"; plan 005 "Alerts"): one for each connection, when the next
 * wait of its user's plan ends. The job's instance id is the connection id and it
 * carries no data.
 *
 * Every look of [alerts] sets the time of the job in its own transaction, so
 * the job follows every change to the plan and the connection. The job itself
 * is one more look. If it fails, db-scheduler runs it again some minutes later.
 * The job of a connection that has ended removes itself.
 *
 * [scheduleMail] is told of each look in its transaction, so that the email
 * about what it found follows (see [AlertMailJobs]).
 */
class AlertJobs(
    dataSource: DataSource,
    private val clock: Clock,
    scheduleMail: (HelperConnection) -> Unit,
) {
    private val database = Database.connect(dataSource)

    /** Looks for alerts, and keeps the jobs. */
    val alerts =
        HelperAlerts(TaskStore(database)) { connection, nextLook ->
            client.keep(task, connection.id, nextLook?.toJava())
            scheduleMail(connection)
        }

    internal val task: CustomTask<Void> =
        Tasks.custom(TASK_NAME, Void::class.java).execute { instance, _ ->
            val connectionId = instance.id.toLong()
            withPrivateFailure {
                withLockedConnection(database, connectionId) { if (it != null) alerts.changed(it.userId, clock.now()) }
            }
            CompletionHandler { complete, operations ->
                withPrivateFailure {
                    // Also a change made since the look counts: it has left this running job alone.
                    withLockedConnection(database, connectionId) { connection ->
                        val next = connection?.let(alerts::nextLook)
                        if (next == null) operations.remove() else operations.reschedule(complete, next.toJava())
                    }
                }
            }
        }

    private val client: SchedulerClient by lazy {
        schedulerClient(TransactionDataSource(dataSource), clock, task)
    }

    private companion object {
        /** Also in the migration V18, which makes the first jobs. */
        const val TASK_NAME = "look-for-alerts"
    }
}
