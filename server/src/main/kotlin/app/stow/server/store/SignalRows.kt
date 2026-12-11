package app.stow.server.store

import app.stow.api.SignalDto
import app.stow.api.SignalKindDto
import app.stow.server.db.Signals
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import kotlin.time.Instant

/**
 * The planner's signals of one account (AC-17). Every function must run
 * inside the caller's transaction and is scoped by account id.
 */
internal object SignalRows {
    /** Every signal of [accountId], oldest first. */
    fun all(accountId: Long): List<SignalDto> =
        Signals
            .selectAll()
            .where { Signals.accountId eq accountId }
            .orderBy(Signals.id, SortOrder.ASC)
            .map { SignalDto(SignalKindDto.valueOf(it[Signals.kind]), it[Signals.taskId], it[Signals.signalDate]) }

    fun insert(
        accountId: Long,
        signals: List<SignalDto>,
        now: Instant,
    ) {
        signals.forEach { signal ->
            Signals.insert {
                it[Signals.accountId] = accountId
                it[taskId] = signal.taskId
                it[kind] = signal.kind.name
                it[signalDate] = signal.date
                it[createdAt] = now
            }
        }
    }
}
