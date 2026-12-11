package app.stow.server.jobs

import app.stow.api.PlanSettingsDto
import app.stow.domain.OccurrenceStatus
import app.stow.server.actions.PlanRuns
import app.stow.server.actions.nowIn
import app.stow.server.store.AccountStore
import app.stow.server.store.OccurrenceRows
import app.stow.server.store.PlanSettingsRows
import app.stow.server.store.TaskStore
import com.github.kagkarlsson.scheduler.Scheduler
import com.github.kagkarlsson.scheduler.SchedulerBuilder
import com.github.kagkarlsson.scheduler.SchedulerClient
import com.github.kagkarlsson.scheduler.SchedulerClient.ScheduleOptions
import com.github.kagkarlsson.scheduler.SystemClock
import com.github.kagkarlsson.scheduler.Waiter
import com.github.kagkarlsson.scheduler.exceptions.TaskInstanceException
import com.github.kagkarlsson.scheduler.jdbc.AutodetectJdbcCustomization
import com.github.kagkarlsson.scheduler.task.CompletionHandler
import com.github.kagkarlsson.scheduler.task.Task
import com.github.kagkarlsson.scheduler.task.TaskInstanceId
import com.github.kagkarlsson.scheduler.task.helper.CustomTask
import com.github.kagkarlsson.scheduler.task.helper.Tasks
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.plus
import kotlinx.datetime.toJavaLocalDate
import kotlinx.datetime.toJavaLocalTime
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import javax.sql.DataSource
import com.github.kagkarlsson.scheduler.Clock as SchedulerClock

/**
 * Scheduled re-planning (AC-22; design §3; Tasks "When a task is re-planned";
 * ADR-0005 "Jobs"): the server re-plans a user without any client action when
 * a fixed-time occurrence passes its grace period and when the user's day
 * ends, both in the user's time zone.
 *
 * Each account with plan settings has one db-scheduler job, kept in MariaDB's
 * `scheduled_tasks` table, so every server instance on the database (and the
 * server after a restart) sees the same schedule. The job's instance id is the
 * account id; it carries no data, so no task text is ever stored with it. Its
 * time is the account's next run (see [nextRunFor]). A run re-plans the account
 * exactly as after an action batch (AC-17: under the account row lock, at
 * [clock]'s "now") and then schedules the next run.
 *
 * Without [start] no scheduler thread runs; jobs are still written, and
 * [runDue] runs the due ones by hand.
 */
class ReplanJobs(
    private val dataSource: DataSource,
    private val clock: Clock,
) {
    private val database = Database.connect(dataSource)
    private val accounts = AccountStore(database)
    private val tasks = TaskStore(database)
    private val runs = PlanRuns(tasks)
    private val schedulerClock = SchedulerClock { clock.instant() }

    private val task: CustomTask<Void> =
        Tasks.custom(TASK_NAME, Void::class.java).execute { instance, _ ->
            val accountId = instance.id.toLong()
            replan(accountId, clock.instant())
            CompletionHandler { complete, operations ->
                val next = nextRunAt(accountId)
                if (next == null) operations.remove() else operations.reschedule(complete, next)
            }
        }

    private val client: SchedulerClient by lazy {
        SchedulerClient.Builder
            .create(dataSource, task)
            .jdbcCustomization(AutodetectJdbcCustomization(dataSource, true))
            .clock(schedulerClock)
            .build()
    }

    /** When the next re-plan of [accountId] is due, as kept in the database; null when none is scheduled. */
    fun nextRunFor(accountId: Long): Instant? {
        val execution = client.getScheduledExecution(instanceId(accountId))
        return execution.map { it.executionTime }.orElse(null)
    }

    /** Re-plans, at the clock's "now", every account whose run is due, and schedules each one's next run. */
    fun runDue() {
        val now = clock.instant()
        val due = mutableListOf<Long>()
        client.fetchScheduledExecutionsForTask(TASK_NAME, Void::class.java) { execution ->
            if (!execution.executionTime.isAfter(now)) due += execution.taskInstance.id.toLong()
        }
        due.forEach { accountId ->
            replan(accountId, now)
            schedule(accountId)
        }
    }

    /**
     * Schedules the next run of [accountId] from its stored plan, or removes it
     * when there is none (no plan settings, or no account). Called after every
     * action batch that changed the plan. If the account's job is running right
     * now, it is left alone: it schedules its next run itself when it ends.
     */
    fun schedule(accountId: Long) {
        val next = nextRunAt(accountId)
        val id = instanceId(accountId)
        try {
            if (next != null) {
                client.schedule(task.instance(id.id), next, ScheduleOptions.WHEN_EXISTS_RESCHEDULE)
            } else if (client.getScheduledExecution(id).isPresent) {
                client.cancel(id)
            }
        } catch (ignored: TaskInstanceException) {
            // Running now (it schedules itself when done) or just removed.
        }
    }

    /**
     * Starts a db-scheduler instance that polls the database every
     * [pollingInterval]; the caller stops it. Which jobs are due is decided by
     * the injected clock, but the wait between polls is real time, so a clock
     * that does not move on its own (as in tests) cannot stop the polling.
     */
    fun start(pollingInterval: Duration): Scheduler =
        object : SchedulerBuilder(dataSource, listOf<Task<*>>(task)) {
            override fun buildWaiter(): Waiter = Waiter(pollingInterval, SystemClock())
        }.pollingInterval(pollingInterval)
            .clock(schedulerClock)
            .alwaysPersistTimestampInUTC()
            .build()
            .also { it.start() }

    private fun replan(
        accountId: Long,
        at: Instant,
    ) {
        transaction(database) {
            if (accounts.lockInTransaction(accountId)) {
                runs.replan(accountId, kotlin.time.Instant.fromEpochSeconds(at.epochSecond, at.nano))
            }
        }
    }

    /**
     * The account's next run after now, or null without plan settings: the
     * earliest of each grace-period end still to come of a Planned occurrence
     * of a movable fixed-time task, and the end of the user's waking hours
     * today (or tomorrow, once today's has passed).
     */
    private fun nextRunAt(accountId: Long): Instant? {
        val now = clock.instant()
        return transaction(database) {
            val settings = PlanSettingsRows.get(accountId) ?: return@transaction null
            val anchored =
                tasks
                    .allInTransaction(accountId)
                    .filter { it.anchored }
                    .map { it.id }
                    .toSet()
            val graceEnds =
                OccurrenceRows
                    .all(accountId)
                    .filter { it.status == OccurrenceStatus.PLANNED && it.taskId !in anchored }
                    .mapNotNull { occurrence ->
                        val start = occurrence.postponedTo ?: occurrence.time ?: return@mapNotNull null
                        settings.at(occurrence.date, start, Duration.ofMinutes(settings.gracePeriodMinutes.toLong()))
                    }
            (graceEnds + endOfDay(settings, now)).filter { it.isAfter(now) }.minOrNull()
        }
    }

    /** The end of the user's waking hours today, or tomorrow's once today's has passed. */
    private fun endOfDay(
        settings: PlanSettingsDto,
        now: Instant,
    ): Instant {
        val today = nowIn(settings, kotlin.time.Instant.fromEpochSeconds(now.epochSecond, now.nano)).date
        val end = settings.at(today, settings.wakingHours.getValue(today.dayOfWeek).end)
        if (end.isAfter(now)) return end
        val tomorrow = today.plus(1, DateTimeUnit.DAY)
        return settings.at(tomorrow, settings.wakingHours.getValue(tomorrow.dayOfWeek).end)
    }

    private fun PlanSettingsDto.at(
        date: LocalDate,
        time: LocalTime,
        plus: Duration = Duration.ZERO,
    ): Instant =
        date
            .toJavaLocalDate()
            .atTime(time.toJavaLocalTime())
            .plus(plus)
            .atZone(ZoneId.of(timeZone))
            .toInstant()

    private fun instanceId(accountId: Long): TaskInstanceId = TaskInstanceId.of(TASK_NAME, accountId.toString())

    private companion object {
        const val TASK_NAME = "replan-account"
    }
}
