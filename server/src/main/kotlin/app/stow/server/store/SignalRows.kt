package app.stow.server.store

import app.stow.api.EntityKind
import app.stow.api.SignalDto
import app.stow.api.SignalKindDto
import app.stow.server.db.Signals
import kotlinx.datetime.LocalDate
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.selectAll
import kotlin.time.Instant

/** A signal to store; [repeatDate] says which time of its task a `KEEPS_SLIDING` one is about. */
internal class NewSignal(
    val signal: SignalDto,
    val repeatDate: LocalDate?,
)

/** A stored `KEEPS_SLIDING` signal; [repeatDate] is null for one from before V23. */
internal class SlidingSignal(
    val taskId: String,
    val date: LocalDate,
    val repeatDate: LocalDate?,
)

/**
 * The planner's signals of one account (AC-17). Every function must run
 * inside the caller's transaction and is scoped by account id.
 *
 * The signals the phone needs ([FED_KINDS]: `KEEPS_SLIDING`, spec 004 AC-18)
 * are logged in [ChangeLogRows] as kind `SETTINGS` under the id
 * `signal:<row id>`, apart from the settings' ids, so the change feed can
 * send the new ones after a cursor. [insert] must then run after the account
 * row is locked, as every planner run does.
 */
internal object SignalRows {
    /** The change-log id prefix of a signal row. */
    const val ENTITY_PREFIX = "signal:"

    /** The signal kinds the change feed sends to the phone. */
    val FED_KINDS = setOf(SignalKindDto.KEEPS_SLIDING)

    /** Every signal of [accountId], oldest first. */
    fun all(accountId: Long): List<SignalDto> =
        Signals
            .selectAll()
            .where { Signals.accountId eq accountId }
            .orderBy(Signals.id, SortOrder.ASC)
            .map(::toDto)

    /** Every signal of [accountId] the change feed sends, oldest first. */
    fun fed(accountId: Long): List<SignalDto> = all(accountId).filter { it.kind in FED_KINDS }

    /** Every `KEEPS_SLIDING` signal of [accountId] with the time it is about, oldest first. */
    fun sliding(accountId: Long): List<SlidingSignal> =
        Signals
            .select(Signals.taskId, Signals.signalDate, Signals.repeatDate)
            .where { (Signals.accountId eq accountId) and (Signals.kind eq SignalKindDto.KEEPS_SLIDING.name) }
            .orderBy(Signals.id, SortOrder.ASC)
            .map { SlidingSignal(it[Signals.taskId], it[Signals.signalDate], it[Signals.repeatDate]) }

    /** The signals of [accountId] with the change-log [entityIds] (`signal:<row id>`), oldest first. */
    fun byEntityIds(
        accountId: Long,
        entityIds: List<String>,
    ): List<SignalDto> {
        val ids = entityIds.mapNotNull { it.removePrefix(ENTITY_PREFIX).toLongOrNull() }
        if (ids.isEmpty()) return emptyList()
        return Signals
            .selectAll()
            .where { (Signals.accountId eq accountId) and (Signals.id inList ids) }
            .orderBy(Signals.id, SortOrder.ASC)
            .map(::toDto)
            .filter { it.kind in FED_KINDS }
    }

    fun insert(
        accountId: Long,
        signals: List<NewSignal>,
        now: Instant,
    ) {
        val fedIds =
            signals.mapNotNull { new ->
                val signal = new.signal
                val id =
                    Signals.insert {
                        it[Signals.accountId] = accountId
                        it[taskId] = signal.taskId
                        it[kind] = signal.kind.name
                        it[signalDate] = signal.date
                        it[repeatDate] = new.repeatDate
                        it[createdAt] = now
                    } get Signals.id
                id.takeIf { signal.kind in FED_KINDS }
            }
        ChangeLogRows.record(accountId, EntityKind.SETTINGS, fedIds.map { "$ENTITY_PREFIX$it" }, deleted = false, now)
    }

    private fun toDto(row: ResultRow): SignalDto =
        SignalDto(SignalKindDto.valueOf(row[Signals.kind]), row[Signals.taskId], row[Signals.signalDate])
}
