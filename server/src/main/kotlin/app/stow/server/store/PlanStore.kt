package app.stow.server.store

import app.stow.api.MoveDto
import app.stow.api.OccurrenceDto
import app.stow.api.PlanSettingsDto
import app.stow.api.SignalDto
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.transactions.transaction

/**
 * The stored plan of one account (AC-13, AC-17): its occurrences, moves,
 * signals and plan settings. Each read runs in its own transaction and only
 * sees that account's rows. Writes go through [OccurrenceRows], [MoveRows],
 * [SignalRows] and [PlanSettingsRows] inside the caller's transaction.
 */
class PlanStore(
    private val database: Database,
) {
    /** Every stored occurrence of [accountId] with its subtask done marks, in no particular order. */
    fun occurrences(accountId: Long): List<OccurrenceDto> =
        transaction(database) { SubtaskDoneRows.attachTo(accountId, OccurrenceRows.all(accountId)) }

    /** Every stored move of [accountId], oldest first. */
    fun moves(accountId: Long): List<MoveDto> = transaction(database) { MoveRows.all(accountId) }

    /** Every stored signal of [accountId], oldest first. */
    fun signals(accountId: Long): List<SignalDto> = transaction(database) { SignalRows.all(accountId) }

    /** The plan settings of [accountId] as last stored, or null when the phone has sent none yet. */
    fun settings(accountId: Long): PlanSettingsDto? = transaction(database) { PlanSettingsRows.get(accountId) }
}
