package app.stow.server.testing

import app.stow.domain.helper.HelperAccess
import app.stow.domain.helper.Permission
import app.stow.server.db.Migrations
import app.stow.server.helper.ConnectResult
import app.stow.server.helper.CreateInvitationResult
import app.stow.server.helper.HelperConnections
import app.stow.server.helper.HelperInvitations
import app.stow.server.helper.HelperPermissions
import app.stow.server.helper.RedeemInvitationResult
import io.kotest.matchers.types.shouldBeInstanceOf
import org.jetbrains.exposed.v1.jdbc.Database
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Test fixture for slice 005 T-3 (AC-6, AC-7, AC-9; plan 005 "Server",
 * "Tokens"): accounts, invitations and connections on a fresh database.
 *
 * Contract assumed here (for the implementer), as the plan names the package
 * `app.stow.server.helper` and the tables but not the stores:
 *
 *     class HelperInvitations(database: Database, clock: java.time.Clock) {
 *         fun create(
 *             userId: Long,
 *             permissions: Set<Permission> = PermissionPreset.SUPPORT.permissions,
 *         ): CreateInvitationResult
 *         fun open(userId: Long): OpenInvitation?   // the user's invitation that can still be used
 *         fun cancel(userId: Long)                  // nothing happens when there is none
 *         fun redeem(token: String, code: String, helperId: Long): RedeemInvitationResult
 *     }
 *     sealed interface CreateInvitationResult {
 *         // toString shows neither token nor code (AC-45)
 *         class Created(val token: String, val code: String, val expiresAt: kotlin.time.Instant)
 *         data class Refused(val reason: ConnectRefusal)
 *     }
 *     data class OpenInvitation(val permissions: Set<Permission>, val expiresAt: kotlin.time.Instant)
 *     sealed interface RedeemInvitationResult {
 *         data class Offered(val invitationId: Long, val userId: Long, val permissions: Set<Permission>)
 *         data object WrongCode   // the invitation is usable, the code is not right
 *         data object NotValid    // expired, used, cancelled, replaced, ended or unknown
 *         data class Refused(val reason: ConnectRefusal)   // only after the right code
 *     }
 *     enum class ConnectRefusal { OWN_HELPER, USER_HAS_HELPER, HELPER_HAS_USER }
 *
 *     class HelperConnections(database: Database, clock: java.time.Clock) {
 *         // asked: null accepts what is offered; otherwise the connection waits for the user (AC-8)
 *         fun connect(invitationId: Long, helperId: Long, asked: Set<Permission>? = null): ConnectResult
 *         fun ofUser(userId: Long): HelperConnection?
 *         fun ofHelper(helperId: Long): HelperConnection?
 *         fun end(connectionId: Long)
 *     }
 *     sealed interface ConnectResult {
 *         data class Connected(val connection: HelperConnection)   // also when it waits
 *         data object NotValid
 *         data class Refused(val reason: ConnectRefusal)
 *     }
 *     data class HelperConnection(
 *         val id: Long, val userId: Long, val helperId: Long,
 *         val waiting: Boolean,           // the user has not settled what the helper asked for
 *         val asked: Set<Permission>?,    // the open request in `helper_requests`, if any
 *         val access: HelperAccess,       // nothing while waiting
 *     )
 *
 * Tables: `helper_invitations`, `helper_connections`, `helper_requests`.
 */
class HelperTestSupport(
    clock: MutableClock,
) {
    val invitations: HelperInvitations
    val connections: HelperConnections
    val permissions: HelperPermissions

    init {
        TestDatabase.dropAllTables()
        Migrations.migrate(TestDatabase.dataSource())
        val database = Database.connect(TestDatabase.dataSource())
        invitations = HelperInvitations(database, clock)
        connections = HelperConnections(database, clock)
        permissions = HelperPermissions(database, clock)
    }

    /** Stores an account called [name] and returns its id. */
    fun account(name: String): Long {
        val email = "$name@example.test"
        execute(
            "INSERT INTO accounts (email, nickname, created_at) VALUES ('$email', '$name', '2026-12-14 18:00:00')",
        )
        return SessionTestSupport.query("SELECT id FROM accounts WHERE email = ?", email) { it.getLong(1) }.single()
    }

    fun execute(sql: String) {
        TestDatabase.connect().use { connection -> connection.createStatement().use { it.executeUpdate(sql) } }
    }

    /** Invites with the default offer, or with [permissions]. */
    fun invite(
        userId: Long,
        permissions: Set<Permission>? = null,
    ): CreateInvitationResult.Created {
        val result =
            if (permissions == null) invitations.create(userId) else invitations.create(userId, permissions)
        return result.shouldBeInstanceOf<CreateInvitationResult.Created>()
    }

    /** [helperId] opens a new invitation from [userId] with the right code. */
    fun offer(
        userId: Long,
        helperId: Long,
        permissions: Set<Permission>? = null,
    ): RedeemInvitationResult.Offered {
        val invitation = invite(userId, permissions)
        return invitations
            .redeem(invitation.token, invitation.code, helperId)
            .shouldBeInstanceOf<RedeemInvitationResult.Offered>()
    }

    /** [userId] invites [helperId], who accepts the offer as it is. */
    fun connect(
        userId: Long,
        helperId: Long,
    ): ConnectResult.Connected =
        connections
            .connect(offer(userId, helperId).invitationId, helperId)
            .shouldBeInstanceOf<ConnectResult.Connected>()

    companion object {
        /** A 6-digit code that is not [code]. */
        fun wrong(code: String): String = code.dropLast(1) + (code.last().digitToInt() + 1) % 10

        /** Just [permissions]: no setup rights and no pause. */
        fun accessTo(permissions: Set<Permission>) = HelperAccess(permissions, null, null)

        /** Runs all [calls] at the same moment and returns their results in order. */
        fun <T> atOnce(calls: List<() -> T>): List<T> {
            val pool = Executors.newFixedThreadPool(calls.size)
            return try {
                pool.invokeAll(calls.map { call -> Callable { call() } }).map { it.get() }
            } finally {
                pool.shutdown()
                pool.awaitTermination(10, TimeUnit.SECONDS)
            }
        }
    }
}
