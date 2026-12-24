package app.stow.server.helper

import app.stow.domain.helper.Permission
import app.stow.server.db.Accounts
import app.stow.server.db.HelperConnectionsTable
import app.stow.server.db.PlanSettings
import kotlinx.datetime.TimeZone
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.core.vendors.ForUpdateOption
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import java.sql.Connection
import java.time.Clock
import kotlin.time.Instant

/*
 * What the invitation and connection stores share. Both change rows in the
 * same order, accounts before invitations and connections, so they cannot
 * lock each other out. HelperPermissions and HelperAccessTimes change a
 * connection that is already there: they lock its row, and before it the user's
 * account when the change is one that HelperAlerts must look before.
 */

/**
 * A transaction that changes invitations or connections. Every read sees what
 * is committed at that moment, so what is read after [lockAccounts] is
 * current.
 */
internal fun <T> changing(
    database: Database,
    block: () -> T,
): T = transaction(database, Connection.TRANSACTION_READ_COMMITTED) { block() }

/**
 * Locks the rows of [accountIds] until the caller's transaction ends, so
 * invitations and connections of one account change one at a time (AC-9).
 * False when one of them does not exist.
 */
internal fun lockAccounts(vararg accountIds: Long): Boolean {
    val ids = accountIds.toSet()
    val locked =
        Accounts
            .select(Accounts.id)
            .where { Accounts.id inList ids }
            .orderBy(Accounts.id)
            .forUpdate(ForUpdateOption.ForUpdate)
            .toList()
    return locked.size == ids.size
}

/** The time zone of [userId], a plan setting; UTC before the phone has sent it. Inside the caller's transaction. */
internal fun storedZone(userId: Long): TimeZone =
    PlanSettings
        .select(PlanSettings.timeZone)
        .where { PlanSettings.accountId eq userId }
        .singleOrNull()
        ?.let { TimeZone.of(it[PlanSettings.timeZone]) }
        ?: TimeZone.UTC

/** What stops [helperId] from helping [userId] now, or null. The caller has locked both accounts. */
internal fun refusal(
    userId: Long,
    helperId: Long,
): ConnectRefusal? =
    when {
        userId == helperId -> ConnectRefusal.OWN_HELPER
        hasHelper(userId) -> ConnectRefusal.USER_HAS_HELPER
        hasUser(helperId) -> ConnectRefusal.HELPER_HAS_USER
        else -> null
    }

/** Whether [userId] has a helper, connected or waiting. */
internal fun hasHelper(userId: Long): Boolean =
    !HelperConnectionsTable.selectAll().where { HelperConnectionsTable.accountId eq userId }.empty()

private fun hasUser(helperId: Long): Boolean =
    !HelperConnectionsTable.selectAll().where { HelperConnectionsTable.helperId eq helperId }.empty()

/** Permissions as stored: their names, comma-separated. */
internal fun Set<Permission>.toStored(): String = sorted().joinToString(",") { it.name }

internal fun storedPermissions(stored: String): Set<Permission> =
    stored
        .split(",")
        .filter { it.isNotEmpty() }
        .map(Permission::valueOf)
        .toSet()

internal fun Clock.now(): Instant {
    val instant = instant()
    return Instant.fromEpochSeconds(instant.epochSecond, instant.nano)
}
