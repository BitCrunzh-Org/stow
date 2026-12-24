package app.stow.server.jobs

import com.github.kagkarlsson.scheduler.Scheduler
import com.github.kagkarlsson.scheduler.SchedulerBuilder
import com.github.kagkarlsson.scheduler.SchedulerClient
import com.github.kagkarlsson.scheduler.SchedulerClient.ScheduleOptions
import com.github.kagkarlsson.scheduler.SystemClock
import com.github.kagkarlsson.scheduler.Waiter
import com.github.kagkarlsson.scheduler.exceptions.TaskInstanceException
import com.github.kagkarlsson.scheduler.jdbc.AutodetectJdbcCustomization
import com.github.kagkarlsson.scheduler.task.Task
import com.github.kagkarlsson.scheduler.task.helper.CustomTask
import org.jetbrains.exposed.v1.jdbc.transactions.TransactionManager
import java.sql.Connection
import java.time.Clock
import java.time.Duration
import java.time.Instant
import javax.sql.DataSource
import com.github.kagkarlsson.scheduler.Clock as SchedulerClock

/*
 * What the server's jobs share (ADR-0005 "Jobs"): they are kept in MariaDB's
 * scheduled_tasks table, so every server instance on the database, and the
 * server after a restart, sees the same schedule.
 */

/**
 * Starts the one db-scheduler instance, for all [tasks]: it polls the database
 * every [pollingInterval], and the caller stops it. Which jobs are due is decided
 * by [clock], but the wait between polls is real time, so a clock that does not
 * move on its own (as in tests) cannot stop the polling.
 */
internal fun startScheduler(
    dataSource: DataSource,
    clock: Clock,
    tasks: List<Task<*>>,
    pollingInterval: Duration,
): Scheduler =
    object : SchedulerBuilder(TransactionDataSource(dataSource), tasks) {
        override fun buildWaiter(): Waiter = Waiter(pollingInterval, SystemClock())
    }.pollingInterval(pollingInterval)
        .clock(SchedulerClock { clock.instant() })
        .alwaysPersistTimestampInUTC()
        .build()
        .also { it.start() }

/** A client that writes and reads the jobs of [task]. */
internal fun schedulerClient(
    dataSource: DataSource,
    clock: Clock,
    task: Task<*>,
): SchedulerClient =
    SchedulerClient.Builder
        .create(dataSource, task)
        .jdbcCustomization(AutodetectJdbcCustomization(dataSource, true))
        .clock { clock.instant() }
        .build()

/**
 * Sets the job [id] of [task] to run at [next], or removes it when that is null.
 * If it is running right now, it is left alone: it schedules its next run
 * itself when it ends.
 */
internal fun SchedulerClient.keep(
    task: CustomTask<Void>,
    id: Long,
    next: Instant?,
) {
    val instance = task.instance(id.toString())
    try {
        if (next != null) {
            schedule(instance, next, ScheduleOptions.WHEN_EXISTS_RESCHEDULE)
        } else if (getScheduledExecution(instance).isPresent) {
            cancel(instance)
        }
    } catch (ignored: TaskInstanceException) {
        // Running now (it schedules itself when done) or just removed.
    }
}

/**
 * [pool], but inside an Exposed transaction its connection, so that a job is
 * scheduled together with the change that asks for it or not at all, and
 * without taking a second connection. The transaction closes and commits it.
 */
internal class TransactionDataSource(
    private val pool: DataSource,
) : DataSource by pool {
    override fun getConnection(): Connection {
        val current = TransactionManager.currentOrNull()?.connection?.connection as Connection?
        return if (current == null) pool.connection else Borrowed(current)
    }

    private class Borrowed(
        connection: Connection,
    ) : Connection by connection {
        override fun close() = Unit
    }
}

/** A job failed with an exception of the type in the message. */
internal class JobFailedException(
    type: String,
) : RuntimeException("Job failed: $type")

/**
 * Runs [block] of a job. db-scheduler logs what a job throws, and the message
 * of an exception may hold task text or the values an SQL statement ran with, so
 * only its type and where it happened get out (spec 005 AC-45).
 */
@Suppress("TooGenericExceptionCaught", "SwallowedException") // Whatever it is, its message must not be logged.
internal fun <T> withPrivateFailure(block: () -> T): T =
    try {
        block()
    } catch (failure: Exception) {
        throw JobFailedException(failure.javaClass.name).apply { stackTrace = failure.stackTrace }
    }
