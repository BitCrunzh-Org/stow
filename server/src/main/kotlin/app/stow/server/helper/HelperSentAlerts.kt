package app.stow.server.helper

import app.stow.api.helper.SentAlertsResponse
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.transactions.transaction

/**
 * The user's own list of the alerts their helpers were sent (spec 005 AC-40),
 * also after the connection has ended. Every stored alert was sent: one is only
 * made with an access that shows it, and the helper then has it in Attention.
 */
class HelperSentAlerts(
    private val database: Database,
) {
    /** The newest [PAGE_SIZE] alerts about the plan of [userId], or those older than the alert [before]. */
    fun of(
        userId: Long,
        before: Long?,
    ): SentAlertsResponse =
        transaction(database) {
            val page = Page(HelperAlertRows.sent(userId, before, limit = PAGE_SIZE + 1)) { it.alert.id }
            SentAlertsResponse(page.items, page.next)
        }
}
