package app.stow.server.jobs

import app.stow.server.db.HelperConnectionsTable
import app.stow.server.helper.HelperAlerts
import app.stow.server.helper.HelperConnection
import app.stow.server.helper.changing
import app.stow.server.helper.findConnection
import app.stow.server.helper.lock
import app.stow.server.helper.lockAccounts
import app.stow.server.helper.now
import app.stow.server.store.TaskStore
import com.github.kagkarlsson.scheduler.SchedulerClient
import com.github.kagkarlsson.scheduler.task.CompletionHandler
import com.github.kagkarlsson.scheduler.task.helper.CustomTask
import com.github.kagkarlsson.scheduler.task.helper.Tasks
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.Database
import java.time.Clock
import java.time.Instant
import javax.sql.DataSource
import kotlin.time.Instant as KotlinInstant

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
 */
class AlertJobs(
    dataSource: DataSource,
    private val clock: Clock,
) {
    private val database = Database.connect(dataSource)

    /** Looks for alerts, and keeps the jobs. */
    val alerts = HelperAlerts(TaskStore(database)) { id, at -> client.keep(task, id, at?.toJava()) }

    internal val task: CustomTask<Void> =
        Tasks.custom(TASK_NAME, Void::class.java).execute { instance, _ ->
            val connectionId = instance.id.toLong()
            withPrivateFailure {
                withLocked(connectionId) { if (it != null) alerts.changed(it.userId, clock.now()) }
            }
            CompletionHandler { complete, operations ->
                withPrivateFailure {
                    // Also a change made since the look counts: it has left this running job alone.
                    withLocked(connectionId) { connection ->
                        val next = connection?.let(alerts::nextLook)
                        if (next == null) operations.remove() else operations.reschedule(complete, next.toJava())
                    }
                }
            }
        }

    private val client: SchedulerClient by lazy {
        schedulerClient(TransactionDataSource(dataSource), clock, task)
    }

    /**
     * Runs [block] in a transaction with the connection as it is once its
     * user's account and then its own row are locked; null when it has ended.
     */
    private fun withLocked(
        connectionId: Long,
        block: (HelperConnection?) -> Unit,
    ) {
        changing(database) {
            val byId = HelperConnectionsTable.id eq connectionId
            val userId = findConnection(byId)?.userId
            block(if (userId != null && lockAccounts(userId)) lock(byId) else null)
        }
    }

    private fun KotlinInstant.toJava(): Instant = Instant.ofEpochSecond(epochSeconds, nanosecondsOfSecond.toLong())

    private companion object {
        /** Also in the migration V18, which makes the first jobs. */
        const val TASK_NAME = "look-for-alerts"
    }
}
