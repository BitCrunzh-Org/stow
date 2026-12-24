package app.stow.server.helper

import app.stow.api.helper.HelperActivityDto
import app.stow.api.helper.HelperActivityKind
import app.stow.api.helper.HelperActivityResponse
import app.stow.server.db.Accounts
import app.stow.server.db.HelperActivityTable
import kotlinx.datetime.LocalDate
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.less
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.andWhere
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import kotlin.time.Instant

/** What a helper did, before it is stored; see [HelperActivityDto] for the fields. */
internal class HelperDid(
    val kind: HelperActivityKind,
    val title: String? = null,
    val day: LocalDate? = null,
    val subtask: String? = null,
    val count: Int? = null,
)

/** Stores that [helperId] did each of [did] in the plan of [userId]. Inside the transaction of the change. */
internal fun insertActivity(
    userId: Long,
    helperId: Long,
    did: List<HelperDid>,
    at: Instant,
) {
    if (did.isEmpty()) return
    val helperName =
        Accounts
            .select(Accounts.nickname)
            .where { Accounts.id eq helperId }
            .single()[Accounts.nickname]
    did.forEach { entry ->
        HelperActivityTable.insert {
            it[accountId] = userId
            it[kind] = entry.kind.name
            it[title] = entry.title
            it[subtask] = entry.subtask
            it[day] = entry.day
            it[taskCount] = entry.count
            it[nickname] = helperName
            it[madeAt] = at
        }
    }
}

/** The user's own list of what their helpers changed (spec 005 AC-40), also after the connection has ended. */
class HelperActivity(
    private val database: Database,
) {
    /** The newest [PAGE_SIZE] entries of [userId], or those older than the entry [before]. */
    fun of(
        userId: Long,
        before: Long?,
    ): HelperActivityResponse =
        transaction(database) {
            val rows = HelperActivityTable.selectAll().where { HelperActivityTable.accountId eq userId }
            if (before != null) rows.andWhere { HelperActivityTable.id less before }
            val found =
                rows
                    .orderBy(HelperActivityTable.id, SortOrder.DESC)
                    .limit(PAGE_SIZE + 1)
                    .map { it.toDto() }
            val page = found.take(PAGE_SIZE)
            HelperActivityResponse(page, next = if (found.size > PAGE_SIZE) page.last().id else null)
        }

    private fun ResultRow.toDto() =
        HelperActivityDto(
            id = this[HelperActivityTable.id],
            kind = HelperActivityKind.valueOf(this[HelperActivityTable.kind]),
            title = this[HelperActivityTable.title],
            madeAt = this[HelperActivityTable.madeAt],
            nickname = this[HelperActivityTable.nickname],
            day = this[HelperActivityTable.day],
            subtask = this[HelperActivityTable.subtask],
            count = this[HelperActivityTable.taskCount],
        )

    private companion object {
        const val PAGE_SIZE = 50
    }
}
