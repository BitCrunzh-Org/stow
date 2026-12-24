package app.stow.server.helper

import app.stow.api.helper.HelperPlan
import app.stow.api.helper.HelperPushPreview
import app.stow.domain.helper.HelperAccess
import app.stow.domain.helper.Permission
import app.stow.server.actions.LoadedPlan
import app.stow.server.actions.PlanRuns
import app.stow.server.db.HelperConnectionsTable
import app.stow.server.store.MoveRows
import app.stow.server.store.PlanSettingsRows
import app.stow.server.store.ReminderSettingsRows
import app.stow.server.store.SubtaskDoneRows
import app.stow.server.store.TaskHelperRows
import app.stow.server.store.TaskStore
import app.stow.server.store.ViewSettingsRows
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.minus
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import java.sql.Connection
import java.time.Clock

/**
 * Reads a user's stored plan and hands it to [HelperSerializer], the only way
 * it leaves this class. Each answer is read in one read-only repeatable-read
 * transaction, so a task and its private mark are from the same moment.
 */
class HelperPlans(
    private val database: Database,
    private val tasks: TaskStore,
    private val clock: Clock,
) {
    private val runs = PlanRuns(tasks)

    /**
     * What the helper [helperId] with [permissions] sees now of the plan of
     * [userId]. The caller has checked that they may.
     */
    fun of(
        userId: Long,
        helperId: Long,
        permissions: Set<Permission>,
    ): HelperPlan {
        val now = clock.now()
        val ofThisHelper =
            (HelperConnectionsTable.accountId eq userId) and (HelperConnectionsTable.helperId eq helperId)
        return read {
            val connection = findConnection(ofThisHelper)
            val zone = storedZone(userId)
            val time = TimeOfAnswer(now, zone)
            // Closed alerts are shown on the day they closed and the next one, so one look a day shows how it went.
            val yesterday = time.today.minus(1, DateTimeUnit.DAY).atStartOfDayIn(zone)
            HelperSerializer.serialize(
                StoredForHelper(
                    time = time,
                    tasks = tasks.allInTransaction(userId),
                    plan = runs.load(userId, now, save = false)?.withTicks(userId),
                    history = StoredHistory(MoveRows.all(userId), SlidingQuestions.of(userId, time.today)),
                    settings =
                        StoredSettings(
                            plan = PlanSettingsRows.get(userId),
                            views = ViewSettingsRows.get(userId),
                            reminders = ReminderSettingsRows.get(userId),
                        ),
                    ofHelper =
                        StoredOfHelper(
                            addedTasks = TaskHelperRows.addedBy(userId, helperId),
                            alerts = HelperAlertRows.between(userId, helperId, closedSince = yesterday),
                            handled = HelperHandledRows.between(userId, helperId),
                            alertSettings = storedAlertSettings(ofThisHelper),
                            askFirst = connection?.askFirst == true,
                            proposals = connection?.let { HelperProposalRows.of(it.id) }.orEmpty(),
                        ),
                ),
                permissions,
            )
        }
    }

    /** What the helper is told of a push of the rest of today by [userId] now; empty before plan settings. */
    fun pushPreview(userId: Long): HelperPushPreview {
        val now = clock.now()
        return read {
            val preview = runs.previewPush(userId, now)
            HelperSerializer.pushPreview(tasks.allInTransaction(userId), preview)
        }
    }

    /** What [access] lets the helper do at this moment. */
    fun permissionsNow(access: HelperAccess): Set<Permission> = access.effective(clock.now())

    /** The time zone of [userId], a plan setting; UTC before the phone has sent it. */
    fun timeZoneOf(userId: Long): TimeZone = read { storedZone(userId) }

    private fun <T> read(block: () -> T): T {
        val isolation = Connection.TRANSACTION_REPEATABLE_READ
        return transaction(database, isolation, readOnly = true) { block() }
    }
}

/** This plan of [userId] with the subtasks ticked for each time, which the planner has no use for. */
private fun LoadedPlan.withTicks(userId: Long) = LoadedPlan(SubtaskDoneRows.attachTo(userId, occurrences), input)
