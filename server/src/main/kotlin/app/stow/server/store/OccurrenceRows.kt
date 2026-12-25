package app.stow.server.store

import app.stow.api.BeforeDoneDto
import app.stow.api.EntityKind
import app.stow.api.OccurrenceDto
import app.stow.api.OccurrenceOverridesDto
import app.stow.domain.OccurrenceStatus
import app.stow.server.db.Occurrences
import kotlinx.datetime.LocalDate
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.core.statements.UpdateBuilder
import org.jetbrains.exposed.v1.jdbc.batchInsert
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.update
import java.util.UUID
import kotlin.time.Instant

/**
 * The occurrences of one account (AC-17). Every function must run inside the
 * caller's transaction and is scoped by account id. An occurrence is named by
 * its task and the repeat date its rule gave it; its id follows from those.
 * Every write is logged in [ChangeLogRows] (AC-19).
 */
internal object OccurrenceRows {
    /** The id of the occurrence of [taskId] on [repeatDate]: the same whenever it is made again. */
    fun idOf(
        taskId: String,
        repeatDate: LocalDate,
    ): String = UUID.nameUUIDFromBytes("$taskId\n$repeatDate".encodeToByteArray()).toString()

    fun all(accountId: Long): List<OccurrenceDto> =
        Occurrences.selectAll().where { Occurrences.accountId eq accountId }.map { it.toOccurrenceDto() }

    fun find(
        accountId: Long,
        taskId: String,
        repeatDate: LocalDate,
    ): OccurrenceDto? =
        Occurrences
            .selectAll()
            .where {
                (Occurrences.accountId eq accountId) and (Occurrences.taskId eq taskId) and
                    (Occurrences.repeatDate eq repeatDate)
            }.singleOrNull()
            ?.toOccurrenceDto()

    fun insert(
        accountId: Long,
        occurrences: List<OccurrenceDto>,
        now: Instant,
    ) {
        Occurrences.batchInsert(occurrences, shouldReturnGeneratedValues = false) { occurrence ->
            this[Occurrences.accountId] = accountId
            this[Occurrences.id] = occurrence.id
            this[Occurrences.taskId] = occurrence.taskId
            this[Occurrences.repeatDate] = occurrence.repeatDate
            setFields(occurrence, now)
        }
        ChangeLogRows.record(accountId, EntityKind.OCCURRENCE, occurrences.map { it.id }, deleted = false, now)
    }

    /** Stores the changed fields of [occurrence], found by its id. */
    fun update(
        accountId: Long,
        occurrence: OccurrenceDto,
        now: Instant,
    ) {
        val updated =
            Occurrences.update({ (Occurrences.accountId eq accountId) and (Occurrences.id eq occurrence.id) }) {
                it.setFields(occurrence, now)
            }
        if (updated > 0) {
            ChangeLogRows.record(accountId, EntityKind.OCCURRENCE, listOf(occurrence.id), deleted = false, now)
        }
    }

    fun delete(
        accountId: Long,
        ids: List<String>,
        now: Instant,
    ) {
        if (ids.isEmpty()) return
        Occurrences.deleteWhere { (Occurrences.accountId eq accountId) and (Occurrences.id inList ids) }
        ChangeLogRows.record(accountId, EntityKind.OCCURRENCE, ids, deleted = true, now)
    }

    /** The ids of the occurrences of [taskId], lowest first. */
    fun idsOfTask(
        accountId: Long,
        taskId: String,
    ): List<String> =
        Occurrences
            .select(Occurrences.id)
            .where { (Occurrences.accountId eq accountId) and (Occurrences.taskId eq taskId) }
            .map { it[Occurrences.id] }
            .sorted()

    /** The occurrences of [accountId] among [ids]; ids the account does not have are left out. */
    fun byIds(
        accountId: Long,
        ids: List<String>,
    ): List<OccurrenceDto> =
        if (ids.isEmpty()) {
            emptyList()
        } else {
            Occurrences
                .selectAll()
                .where { (Occurrences.accountId eq accountId) and (Occurrences.id inList ids) }
                .map { it.toOccurrenceDto() }
        }

    private fun UpdateBuilder<*>.setFields(
        occurrence: OccurrenceDto,
        now: Instant,
    ) {
        this[Occurrences.plannedDate] = occurrence.date
        this[Occurrences.plannedTime] = occurrence.time
        this[Occurrences.status] = occurrence.status.name
        this[Occurrences.moveCount] = occurrence.moveCount
        this[Occurrences.handPlaced] = occurrence.handPlaced
        this[Occurrences.waitingSince] = occurrence.waitingSince
        this[Occurrences.notMoved] = occurrence.notMoved
        this[Occurrences.postponedTo] = occurrence.postponedTo
        this[Occurrences.ignoresDoneBy] = occurrence.ignoresDoneBy
        val overrides = occurrence.overrides
        this[Occurrences.overrideTitle] = overrides?.title
        this[Occurrences.overrideEnergy] = overrides?.energy?.toByte()
        this[Occurrences.overrideDurationMinutes] = overrides?.durationMinutes
        this[Occurrences.overrideNote] = overrides?.note
        this[Occurrences.overrideOwnReminder] = overrides?.ownReminder
        this[Occurrences.beforeDoneStatus] = occurrence.beforeDone?.status?.name
        this[Occurrences.beforeDoneWaitingSince] = occurrence.beforeDone?.waitingSince
        this[Occurrences.takenBackAt] = occurrence.takenBackAt
        this[Occurrences.updatedAt] = now
    }

    private fun ResultRow.toOccurrenceDto(): OccurrenceDto =
        OccurrenceDto(
            id = this[Occurrences.id],
            taskId = this[Occurrences.taskId],
            repeatDate = this[Occurrences.repeatDate],
            date = this[Occurrences.plannedDate],
            time = this[Occurrences.plannedTime],
            status = OccurrenceStatus.valueOf(this[Occurrences.status]),
            moveCount = this[Occurrences.moveCount],
            handPlaced = this[Occurrences.handPlaced],
            waitingSince = this[Occurrences.waitingSince],
            notMoved = this[Occurrences.notMoved],
            postponedTo = this[Occurrences.postponedTo],
            ignoresDoneBy = this[Occurrences.ignoresDoneBy],
            overrides = toOverridesDto(),
            beforeDone =
                this[Occurrences.beforeDoneStatus]?.let {
                    BeforeDoneDto(OccurrenceStatus.valueOf(it), this[Occurrences.beforeDoneWaitingSince])
                },
            takenBackAt = this[Occurrences.takenBackAt],
        )
}

/** The values changed for this one time, or null when every column is "same as the series". */
private fun ResultRow.toOverridesDto(): OccurrenceOverridesDto? =
    OccurrenceOverridesDto(
        title = this[Occurrences.overrideTitle],
        energy = this[Occurrences.overrideEnergy]?.toInt(),
        durationMinutes = this[Occurrences.overrideDurationMinutes],
        note = this[Occurrences.overrideNote],
        ownReminder = this[Occurrences.overrideOwnReminder],
    ).takeUnless { it == OccurrenceOverridesDto() }
