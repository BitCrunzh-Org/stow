package app.stow.server.helper

import app.stow.server.actions.PlanWatch
import app.stow.server.db.HelperConnectionsTable
import kotlinx.datetime.LocalDate
import kotlinx.datetime.toLocalDateTime
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.update
import java.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours

/** What [HelperAccessTimes.pause] did. */
enum class PauseResult {
    /** The helper is paused until the chosen day, or no longer paused. */
    DONE,

    /** The user has no settled connection. */
    NOT_CONNECTED,

    /** The day is not later than the user's today, or too far away to store. Nothing has changed. */
    INVALID_DAY,
}

/**
 * What the user lets their helper do for a while only: setup rights and pauses
 * (spec 005 AC-14, AC-15). As in [HelperPermissions], each call first locks the
 * connection's row, and none of them changes the chosen permissions. [pause]
 * tells [watch] before it changes anything, so that alerts follow the access of
 * each moment (AC-15); for that it locks the user's account before the connection.
 */
class HelperAccessTimes(
    private val database: Database,
    private val clock: Clock,
    private val watch: PlanWatch = PlanWatch.None,
) {
    /**
     * [userId] gives their helper setup rights for [SETUP_TIME], or ends them
     * when [active] is false. Rights that still hold are not made to last
     * longer. False, and nothing changes, without a settled connection.
     */
    fun setup(
        userId: Long,
        active: Boolean,
    ): Boolean =
        changing(database) {
            val connection = lockSettled(HelperConnectionsTable.accountId eq userId)
            if (connection != null) {
                val now = clock.now()
                val holding = connection.access.setupRightsUntil?.takeIf { now < it }
                HelperConnectionsTable.update({ HelperConnectionsTable.id eq connection.id }) {
                    it[setupUntil] = if (active) holding ?: (now + SETUP_TIME) else null
                }
            }
            connection != null
        }

    /** [userId] pauses their helper until the day [until] starts where the user is, or resumes with null. */
    fun pause(
        userId: Long,
        until: LocalDate?,
    ): PauseResult =
        changing(database) {
            val connection =
                if (lockAccounts(userId)) lockSettled(HelperConnectionsTable.accountId eq userId) else null
            when {
                connection == null -> {
                    PauseResult.NOT_CONNECTED
                }

                until != null && !canPauseUntil(until, userId) -> {
                    PauseResult.INVALID_DAY
                }

                else -> {
                    watch.changed(userId, clock.now())
                    HelperConnectionsTable.update({ HelperConnectionsTable.id eq connection.id }) {
                        it[pausedUntil] = until
                    }
                    PauseResult.DONE
                }
            }
        }

    private fun canPauseUntil(
        day: LocalDate,
        userId: Long,
    ): Boolean = day > clock.now().toLocalDateTime(storedZone(userId)).date && day <= LAST_DAY

    private companion object {
        /** How long setup rights hold unless the user ends them (AC-14). */
        val SETUP_TIME: Duration = 24.hours

        /** The last day a DATE column can hold. */
        val LAST_DAY = LocalDate.parse("9999-12-31")
    }
}
