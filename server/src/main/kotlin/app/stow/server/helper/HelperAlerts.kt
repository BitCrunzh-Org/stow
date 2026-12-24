package app.stow.server.helper

import app.stow.api.OccurrenceDto
import app.stow.api.toDomain
import app.stow.domain.CheckIn
import app.stow.domain.helper.AlertEvent
import app.stow.domain.helper.AlertInput
import app.stow.domain.helper.AlertOccurrence
import app.stow.domain.helper.AlertRules
import app.stow.server.actions.PlanWatch
import app.stow.server.db.HelperConnectionsTable
import app.stow.server.store.OccurrenceRows
import app.stow.server.store.ReminderSettingsRows
import app.stow.server.store.TaskStore
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.update
import kotlin.time.Instant

/**
 * Looks at a user's stored plan with [AlertRules] and stores the alerts this
 * gives their helper and those that close (spec 005 AC-35, AC-36). A waiting
 * task the helper marked Handled is unmarked when it no longer waits (AC-23).
 * Without a connection it does nothing.
 *
 * Every function runs inside the caller's transaction with the user's account
 * locked, so the looks at one plan come one after the other and none makes an
 * alert that another has made. The connection is locked after the account, as
 * everywhere. A change to what the helper may do looks before it is made, so
 * that what has happened until then is judged by the access of then.
 *
 * After each look [schedule] gets the connection, as it was for that look, and
 * when to look again, null for no need, in the same transaction.
 */
class HelperAlerts(
    private val tasks: TaskStore,
    private val schedule: (connection: HelperConnection, nextLook: Instant?) -> Unit,
) : PlanWatch {
    override fun changed(
        accountId: Long,
        at: Instant,
        events: List<AlertEvent>,
        answers: List<CheckIn>,
    ) {
        lock(HelperConnectionsTable.accountId eq accountId)?.let { look(it, at, events, answers) }
    }

    private fun look(
        connection: HelperConnection,
        at: Instant,
        events: List<AlertEvent>,
        answers: List<CheckIn>,
    ) {
        val lookedAt = lookedAt(connection)
        // The caller may have read the clock before it waited for the account.
        val now = maxOf(at, lookedAt)
        val occurrences = OccurrenceRows.all(connection.userId)
        val input = input(connection, occurrences, lookedAt).copy(now = now, events = events, answers = answers)
        val result = AlertRules.look(input)
        result.closed.forEach(HelperAlertRows::close)
        HelperHandledRows.forgetNoLongerWaiting(connection.id, occurrences)
        if (result.opened.isNotEmpty()) {
            val titles = input.tasks.associate { it.id to it.title }
            val ownTitles = occurrences.associate { (it.taskId to it.repeatDate) to it.overrides?.title }
            result.opened.forEach {
                val title = ownTitles[it.taskId.value to it.repeatDate] ?: titles.getValue(it.taskId)
                HelperAlertRows.insert(connection, it, title, now)
            }
        }
        HelperConnectionsTable.update({ HelperConnectionsTable.id eq connection.id }) { it[alertsLookedAt] = now }
        schedule(connection, result.nextLook)
    }

    /**
     * When to look again at the plan as it is stored now. It is counted from
     * the last look and not from the clock, which may have passed the end of a
     * wait since; that alert would be lost.
     */
    internal fun nextLook(connection: HelperConnection): Instant? {
        val occurrences = OccurrenceRows.all(connection.userId)
        return AlertRules.look(input(connection, occurrences, lookedAt(connection))).nextLook
    }

    /** The plan with all [occurrences], however old: the rules take a missing one for deleted. */
    private fun input(
        connection: HelperConnection,
        occurrences: List<OccurrenceDto>,
        lookedAt: Instant,
    ) = AlertInput(
        now = lookedAt,
        lookedAt = lookedAt,
        zone = storedZone(connection.userId),
        access = connection.access,
        followUp = ReminderSettingsRows.get(connection.userId).followUp,
        tasks = tasks.allInTransaction(connection.userId).map { it.toDomain() },
        occurrences = occurrences.map { AlertOccurrence(it.repeatDate, it.toDomain()) },
        alerts = HelperAlertRows.ofConnection(connection.id),
    )

    private fun lookedAt(connection: HelperConnection): Instant =
        HelperConnectionsTable
            .select(HelperConnectionsTable.alertsLookedAt)
            .where { HelperConnectionsTable.id eq connection.id }
            .single()[HelperConnectionsTable.alertsLookedAt]
}
