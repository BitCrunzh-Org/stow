package app.stow.server.helper

import app.stow.domain.helper.Permission
import app.stow.domain.helper.PermissionPreset
import app.stow.server.helper.ConnectRefusal.HELPER_HAS_USER
import app.stow.server.helper.ConnectRefusal.OWN_HELPER
import app.stow.server.helper.ConnectRefusal.USER_HAS_HELPER
import app.stow.server.testing.HelperTestSupport
import app.stow.server.testing.HelperTestSupport.Companion.accessTo
import app.stow.server.testing.HelperTestSupport.Companion.atOnce
import app.stow.server.testing.HelperTestSupport.Companion.wrong
import app.stow.server.testing.MutableClock
import app.stow.server.testing.SessionTestSupport
import io.kotest.assertions.withClue
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import java.time.Duration
import java.time.Instant
import kotlin.test.BeforeTest
import kotlin.test.Test

/**
 * Slice 005 T-3 (AC-9, and what the stores must hold for AC-8 and AC-16): a
 * user has at most one helper, a helper at most one user, and nobody is their
 * own helper. A refusal is only a reason, so it cannot name anyone. The
 * assumed contract is on [HelperTestSupport].
 *
 * Scenario: Alma and Carl are users, Bo and Dina are helpers.
 */
class HelperConnectionsTest {
    private val now = "2026-12-14T18:00:00Z"
    private val clock = MutableClock(Instant.parse(now))
    private lateinit var support: HelperTestSupport
    private lateinit var connections: HelperConnections
    private var alma = 0L
    private var carl = 0L
    private var bo = 0L
    private var dina = 0L

    @BeforeTest
    fun freshDatabase() {
        clock.setTo(Instant.parse(now))
        support = HelperTestSupport(clock)
        connections = support.connections
        alma = support.account("alma")
        carl = support.account("carl")
        bo = support.account("bo")
        dina = support.account("dina")
    }

    @Test
    fun `AC-8 accepting the offer connects the two with the offered permissions`() {
        val offered = PermissionPreset.SEE_ONLY.permissions + Permission.PUSH_DAY

        val result = connections.connect(support.offer(alma, bo, offered).invitationId, bo)

        val connection = result.shouldBeInstanceOf<ConnectResult.Connected>().connection
        connection shouldBe
            HelperConnection(
                id = connection.id,
                userId = alma,
                helperId = bo,
                waiting = false,
                asked = null,
                access = accessTo(offered),
            )
        connections.ofUser(alma) shouldBe connection
        connections.ofHelper(bo) shouldBe connection
    }

    @Test
    fun `AC-8 a connection where the helper asked for other permissions waits and gives none`() {
        val asked = PermissionPreset.CO_PLANNER.permissions

        connections.connect(support.offer(alma, bo).invitationId, bo, asked)

        val stored = connections.ofUser(alma)
        stored?.waiting shouldBe true
        stored?.asked shouldBe asked
        stored?.access?.effective(kotlin.time.Instant.parse(now)) shouldBe emptySet()
    }

    @Test
    fun `AC-8 of two answers to one request at the same moment only one counts`() {
        val asked = PermissionPreset.CO_PLANNER.permissions
        connections.connect(support.offer(alma, bo).invitationId, bo, asked)
        val request = checkNotNull(connections.ofUser(alma)?.requestId)
        val answers = listOf(asked, setOf(Permission.SEE_PLAN))

        val counted = atOnce(answers.map { answer -> { support.permissions.settle(alma, request, answer) } })

        counted.count { it } shouldBe 1
        val stored = connections.ofUser(alma)
        stored?.waiting shouldBe false
        stored?.access shouldBe accessTo(answers[counted.indexOf(true)])
    }

    @Test
    fun `AC-7 only the helper who typed the right code can accept and only once`() {
        val offer = support.offer(alma, bo)

        connections.connect(offer.invitationId, dina) shouldBe ConnectResult.NotValid
        connections.ofUser(alma) shouldBe null

        val connected = connections.connect(offer.invitationId, bo).shouldBeInstanceOf<ConnectResult.Connected>()
        connections.end(connected.connection.id)
        connections.connect(offer.invitationId, bo) shouldBe ConnectResult.NotValid
    }

    @Test
    fun `AC-6 an offer cannot be answered after the invitation has expired`() {
        val offer = support.offer(alma, bo)

        clock.advanceBy(Duration.ofHours(49))

        connections.connect(offer.invitationId, bo) shouldBe ConnectResult.NotValid
        connections.ofUser(alma) shouldBe null
        connections.ofHelper(bo) shouldBe null
    }

    @Test
    fun `AC-7 the helper who has the offer can type the right code again`() {
        val invitation = support.invite(alma)
        val first = support.invitations.redeem(invitation.token, invitation.code, bo)

        val again = support.invitations.redeem(invitation.token, invitation.code, bo)

        first.shouldBeInstanceOf<RedeemInvitationResult.Offered>()
        again shouldBe first
    }

    @Test
    fun `AC-9 a user whose connection waits cannot invite another helper`() {
        connections.connect(support.offer(alma, bo).invitationId, bo, PermissionPreset.CO_PLANNER.permissions)
        connections.ofUser(alma)?.waiting shouldBe true

        support.invitations.create(alma) shouldBe CreateInvitationResult.Refused(USER_HAS_HELPER)
        support.invitations.open(alma) shouldBe null
    }

    @Test
    fun `AC-9 a helper whose connection waits is refused a second user`() {
        val forCarl = support.offer(carl, bo)
        connections.connect(support.offer(alma, bo).invitationId, bo, PermissionPreset.CO_PLANNER.permissions)
        connections.ofHelper(bo)?.waiting shouldBe true

        connections.connect(forCarl.invitationId, bo) shouldBe ConnectResult.Refused(HELPER_HAS_USER)
        val fresh = support.invite(carl)
        support.invitations.redeem(fresh.token, fresh.code, bo) shouldBe
            RedeemInvitationResult.Refused(HELPER_HAS_USER)
        connections.ofUser(carl) shouldBe null
    }

    @Test
    fun `AC-9 a user who has a helper cannot invite another`() {
        support.connect(alma, bo)

        support.invitations.create(alma) shouldBe CreateInvitationResult.Refused(USER_HAS_HELPER)
        support.invitations.open(alma) shouldBe null
    }

    @Test
    fun `AC-9 a helper who has a user is refused another but only after the right code`() {
        support.connect(alma, bo)
        val invitation = support.invite(carl)

        support.invitations.redeem(invitation.token, wrong(invitation.code), bo) shouldBe
            RedeemInvitationResult.WrongCode
        support.invitations.redeem(invitation.token, invitation.code, bo) shouldBe
            RedeemInvitationResult.Refused(HELPER_HAS_USER)
    }

    @Test
    fun `AC-9 nobody can be their own helper`() {
        val invitation = support.invite(alma)

        support.invitations.redeem(invitation.token, invitation.code, alma) shouldBe
            RedeemInvitationResult.Refused(OWN_HELPER)
    }

    @Test
    fun `AC-9 a helper accepting two users at the same moment gets only one`() {
        val offers = listOf(support.offer(alma, bo), support.offer(carl, bo))

        val results = atOnce(offers.map { offer -> { connections.connect(offer.invitationId, bo) } })

        results.filterIsInstance<ConnectResult.Connected>().size shouldBe 1
        results.count { it == ConnectResult.Refused(HELPER_HAS_USER) } shouldBe 1
        listOfNotNull(connections.ofUser(alma), connections.ofUser(carl)).size shouldBe 1
    }

    @Test
    fun `AC-9 a user gets only one helper when an earlier offer is accepted late`() {
        val early = support.offer(alma, bo)
        support.connect(alma, dina)

        val late = connections.connect(early.invitationId, bo)

        withClue("$late") { (late is ConnectResult.Connected) shouldBe false }
        connections.ofUser(alma)?.helperId shouldBe dina
        connections.ofHelper(bo) shouldBe null
    }

    @Test
    fun `AC-16 an ended connection is gone for both and leaves them free to connect again`() {
        val first = support.connect(alma, bo).connection

        connections.end(first.id)

        connections.ofUser(alma) shouldBe null
        connections.ofHelper(bo) shouldBe null
        support.connect(alma, dina)
        support.connect(carl, bo)
    }

    @Test
    fun `AC-9 invitations and connections and requests are removed with the account of the user`() {
        connections.connect(support.offer(alma, bo).invitationId, bo, PermissionPreset.CO_PLANNER.permissions)
        support.invite(carl)
        val tables = listOf("helper_invitations", "helper_connections", "helper_requests")
        tables.forEach { withClue(it) { SessionTestSupport.count(it) shouldBeGreaterThan 0 } }

        support.execute("DELETE FROM accounts WHERE id IN ($alma, $carl)")

        tables.forEach { withClue(it) { SessionTestSupport.count(it) shouldBe 0 } }
    }
}
