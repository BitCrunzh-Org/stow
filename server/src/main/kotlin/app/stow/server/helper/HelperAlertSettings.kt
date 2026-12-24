package app.stow.server.helper

import app.stow.domain.helper.AlertSettings
import app.stow.domain.helper.Permission
import app.stow.server.db.HelperConnectionsTable
import org.jetbrains.exposed.v1.core.Op
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.statements.UpdateBuilder
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.update
import java.time.Clock

/**
 * Changes how a helper wants their alerts (spec 005 AC-37). [scheduleMail] is
 * told in the same transaction, so that an email that waits follows.
 */
class HelperAlertSettings(
    private val database: Database,
    private val clock: Clock,
    private val scheduleMail: (HelperConnection) -> Unit,
) {
    /** Stores [settings] for the helper of [connection], if they may get alerts now. */
    fun change(
        connection: HelperConnection,
        settings: AlertSettings,
    ): HelperOwnResult =
        changingOwn(database, clock, connection, { Permission.GET_ALERTS in it }) { current ->
            HelperConnectionsTable.update({ HelperConnectionsTable.id eq current.id }) { it.set(settings) }
            scheduleMail(current)
        }
}

/** The alert settings of the one connection that fits [which], or null; inside the caller's transaction. */
internal fun storedAlertSettings(which: Op<Boolean>): AlertSettings? =
    HelperConnectionsTable
        .select(
            HelperConnectionsTable.alertMail,
            HelperConnectionsTable.alertBrowser,
            HelperConnectionsTable.alertDaily,
            HelperConnectionsTable.quietStart,
            HelperConnectionsTable.quietEnd,
        ).where { which }
        .singleOrNull()
        ?.let {
            AlertSettings(
                email = it[HelperConnectionsTable.alertMail],
                browser = it[HelperConnectionsTable.alertBrowser],
                daily = it[HelperConnectionsTable.alertDaily],
                quietStart = it[HelperConnectionsTable.quietStart],
                quietEnd = it[HelperConnectionsTable.quietEnd],
            )
        }

/** Writes [settings] to a row of [HelperConnectionsTable]. */
internal fun UpdateBuilder<*>.set(settings: AlertSettings) {
    this[HelperConnectionsTable.alertMail] = settings.email
    this[HelperConnectionsTable.alertBrowser] = settings.browser
    this[HelperConnectionsTable.alertDaily] = settings.daily
    this[HelperConnectionsTable.quietStart] = settings.quietStart
    this[HelperConnectionsTable.quietEnd] = settings.quietEnd
}
