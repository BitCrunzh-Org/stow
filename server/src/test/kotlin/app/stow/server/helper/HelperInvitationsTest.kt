package app.stow.server.helper

import app.stow.domain.helper.Permission
import app.stow.domain.helper.PermissionPreset
import app.stow.server.helper.RedeemInvitationResult.NotValid
import app.stow.server.helper.RedeemInvitationResult.Offered
import app.stow.server.helper.RedeemInvitationResult.WrongCode
import app.stow.server.testing.HelperTestSupport
import app.stow.server.testing.HelperTestSupport.Companion.atOnce
import app.stow.server.testing.HelperTestSupport.Companion.wrong
import app.stow.server.testing.MutableClock
import app.stow.server.testing.SessionTestSupport
import app.stow.server.testing.SessionTestSupport.sha256
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldMatch
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.types.shouldBeInstanceOf
import java.time.Duration
import java.time.Instant
import kotlin.test.BeforeTest
import kotlin.test.Test

/**
 * Slice 005 T-3 (AC-6, AC-7, OQ-2; plan 005 "Tokens"): an invitation is a link
 * token and a 6-digit code, valid for 48 hours, and both are needed. The
 * assumed contract is on [HelperTestSupport].
 *
 * Scenario: on Monday evening at 18:00 Alma invites a helper, and Bo opens
 * the link.
 */
class HelperInvitationsTest {
    private val clock = MutableClock(Instant.parse("2026-12-14T18:00:00Z"))
    private lateinit var support: HelperTestSupport
    private lateinit var invitations: HelperInvitations
    private var alma = 0L
    private var bo = 0L

    @BeforeTest
    fun freshDatabase() {
        support = HelperTestSupport(clock)
        invitations = support.invitations
        alma = support.account("alma")
        bo = support.account("bo")
    }

    private fun redeem(
        invitation: CreateInvitationResult.Created,
        code: String = invitation.code,
        helperId: Long = bo,
    ) = invitations.redeem(invitation.token, code, helperId)

    /** A stored value as text; bytes in hex. */
    private fun text(value: Any?): String = if (value is ByteArray) value.toHexString() else value.toString()

    @Test
    fun `AC-6 an invitation has a secret token and a 6-digit code and lasts 48 hours`() {
        val invitation = support.invite(alma)

        invitation.token shouldMatch SessionTestSupport.TOKEN_FORMAT
        invitation.code shouldMatch Regex("[0-9]{6}")
        invitation.expiresAt shouldBe kotlin.time.Instant.parse("2026-12-16T18:00:00Z")
    }

    @Test
    fun `AC-6 every invitation gets its own token and a random code`() {
        val made = List(20) { support.invite(alma) }

        made.map { it.token }.toSet().size shouldBe 20
        made.map { it.code }.toSet().size shouldBeGreaterThan 15
    }

    @Test
    fun `AC-6 an invitation offers Support unless the user chooses otherwise`() {
        support.invite(alma)
        invitations.open(alma)?.permissions shouldBe PermissionPreset.SUPPORT.permissions

        val chosen = PermissionPreset.SEE_ONLY.permissions + Permission.PUSH_DAY
        val invitation = support.invite(alma, chosen)
        invitations.open(alma) shouldBe OpenInvitation(chosen, invitation.expiresAt)
        redeem(invitation).shouldBeInstanceOf<Offered>().permissions shouldBe chosen
    }

    @Test
    fun `AC-6 the database and the printed result hold neither the token nor the code`() {
        val invitation = support.invite(alma)

        val columns = SessionTestSupport.columnsOf("helper_invitations")
        val stored =
            SessionTestSupport
                .query("SELECT * FROM helper_invitations") { row -> columns.associateWith { text(row.getObject(it)) } }
                .single()
        stored["token_hash"] shouldBe text(sha256(invitation.token))
        stored.values shouldNotContain invitation.token
        stored.values shouldNotContain invitation.code
        withClue("a hash of the code alone is found by trying all million codes") {
            stored.values shouldNotContain text(sha256(invitation.code))
        }
        invitation.toString() shouldNotContain invitation.token
        invitation.toString() shouldNotContain invitation.code
    }

    @Test
    fun `AC-7 the right link and code give the offer just before 48 hours have passed`() {
        val invitation = support.invite(alma)
        clock.advanceBy(Duration.ofHours(48).minusSeconds(1))

        val offered = redeem(invitation).shouldBeInstanceOf<Offered>()

        offered.userId shouldBe alma
        offered.permissions shouldBe PermissionPreset.SUPPORT.permissions
    }

    @Test
    fun `AC-7 an expired or used or cancelled or replaced or unknown invitation gives the same answer`() {
        val expired = support.invite(support.account("carl"))
        clock.advanceBy(Duration.ofHours(48))
        val used = support.invite(support.account("dina")).also { redeem(it, helperId = support.account("eva")) }
        val finn = support.account("finn")
        val cancelled = support.invite(finn)
        invitations.cancel(finn)
        val replaced = support.invite(alma)
        val open = support.invite(alma)
        val unusable = mapOf("expired" to expired, "used" to used, "cancelled" to cancelled, "replaced" to replaced)

        unusable.forEach { (what, invitation) ->
            withClue(what) {
                redeem(invitation) shouldBe NotValid
                redeem(invitation, code = wrong(invitation.code)) shouldBe NotValid
            }
        }
        listOf("", "not-a-token", "A".repeat(43), "A".repeat(10_000)).forEach { unknown ->
            invitations.redeem(unknown, open.code, bo) shouldBe NotValid
        }
        withClue("the newest invitation still works") { redeem(open).shouldBeInstanceOf<Offered>() }
    }

    @Test
    fun `AC-6 an expired or cancelled invitation is no longer open`() {
        support.invite(alma)
        invitations.cancel(alma)
        invitations.open(alma) shouldBe null

        support.invite(alma)
        clock.advanceBy(Duration.ofHours(48))
        invitations.open(alma) shouldBe null
    }

    @Test
    fun `AC-7 four wrong codes tell only that the code is wrong and leave the invitation open`() {
        val invitation = support.invite(alma)

        repeat(4) { redeem(invitation, code = wrong(invitation.code)) shouldBe WrongCode }

        redeem(invitation).shouldBeInstanceOf<Offered>()
    }

    @Test
    fun `AC-7 five wrong codes end the invitation`() {
        val invitation = support.invite(alma)

        repeat(5) { redeem(invitation, code = wrong(invitation.code)) }

        redeem(invitation) shouldBe NotValid
        invitations.open(alma) shouldBe null
    }

    @Test
    fun `AC-7 five wrong codes sent at the same moment also end the invitation`() {
        val invitation = support.invite(alma)

        atOnce(List(5) { { redeem(invitation, code = wrong(invitation.code)) } })

        redeem(invitation) shouldBe NotValid
    }

    @Test
    fun `AC-7 a garbled code is never right and does not fail`() {
        val invitation = support.invite(alma)

        listOf("", invitation.code.dropLast(1), invitation.code + "0", "x".repeat(10_000)).forEach { code ->
            redeem(invitation, code = code) shouldBe WrongCode
        }
    }

    @Test
    fun `AC-7 only one of several helpers with the link and code gets the offer`() {
        val invitation = support.invite(alma)
        val helpers = List(4) { support.account("helper$it") }

        val results = atOnce(helpers.map { helper -> { redeem(invitation, helperId = helper) } })

        results.filterIsInstance<Offered>().size shouldBe 1
        results.count { it == NotValid } shouldBe 3
    }
}
