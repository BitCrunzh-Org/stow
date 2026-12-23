package app.stow.server.helper

import app.stow.api.helper.HelperPlan
import app.stow.domain.helper.HelperAccess
import app.stow.domain.helper.Permission
import app.stow.server.actions.PlanRuns
import app.stow.server.store.MoveRows
import app.stow.server.store.PlanSettingsRows
import app.stow.server.store.TaskStore
import app.stow.server.store.ViewSettingsRows
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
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

    /** What a helper with [permissions] sees now of the plan of [userId]. The caller has checked that they may. */
    fun of(
        userId: Long,
        permissions: Set<Permission>,
    ): HelperPlan {
        val now = clock.now()
        return read {
            HelperSerializer.serialize(
                StoredForHelper(
                    today = now.toLocalDateTime(zoneInTransaction(userId)).date,
                    tasks = tasks.allInTransaction(userId),
                    plan = runs.load(userId, now, save = false),
                    moves = MoveRows.all(userId),
                    viewSettings = ViewSettingsRows.get(userId),
                ),
                permissions,
            )
        }
    }

    /** What [access] lets the helper do at this moment. */
    fun permissionsNow(access: HelperAccess): Set<Permission> = access.effective(clock.now())

    /** The time zone of [userId], a plan setting; UTC before the phone has sent it. */
    fun timeZoneOf(userId: Long): TimeZone = read { zoneInTransaction(userId) }

    private fun zoneInTransaction(userId: Long): TimeZone {
        val settings = PlanSettingsRows.get(userId)
        return if (settings == null) TimeZone.UTC else TimeZone.of(settings.timeZone)
    }

    private fun <T> read(block: () -> T): T {
        val isolation = Connection.TRANSACTION_REPEATABLE_READ
        return transaction(database, isolation, readOnly = true) { block() }
    }
}
