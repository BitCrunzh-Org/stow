package app.stow.server.routes

import app.stow.domain.helper.Permission
import app.stow.domain.helper.PermissionPreset
import app.stow.server.testing.HelperConnectingServerTest
import app.stow.server.testing.HelperTestSupport.Companion.wrong
import app.stow.server.testing.HelperWebTestSupport.send
import app.stow.server.testing.SessionTestSupport.TOKEN_FORMAT
import app.stow.server.testing.SessionTestSupport.count
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldMatch
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.string.shouldStartWith
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import kotlinx.serialization.json.jsonPrimitive
import java.time.Duration
import kotlin.test.Test

/**
 * Spec 005 T-7: inviting a helper and typing the code (AC-6, AC-7, AC-9). The
 * contract is on [HelperConnectingServerTest].
 *
 * It is Tuesday 15 December 2026, 09:00 in Copenhagen. Alma and Carl are
 * users, Bo is a helper.
 */
class HelperInvitationRouteTest : HelperConnectingServerTest() {
    private companion object {
        const val NOTHING = """{"invitation": null, "helper": null}"""
        val SUPPORT = PermissionPreset.SUPPORT.permissions
    }

    // ---------------------------------------------------------------- AC-6

    @Test
    fun `AC-6 an invitation is a link to the web app and a code for 48 hours`() =
        withServer {
            val made = post(INVITATION, signUp("Alma"), permissionsBody(SEE_ONLY)).ok()

            made.keys shouldBe setOf("link", "code", "expiresAt")
            val link = made.getValue("link").jsonPrimitive.content
            val code = made.getValue("code").jsonPrimitive.content
            link shouldStartWith LINK_START
            withClue("only the token comes after the hash, so the link does not give the code away") {
                link.removePrefix(LINK_START) shouldMatch TOKEN_FORMAT
            }
            code shouldMatch Regex("[0-9]{6}")
            made.getValue("expiresAt").jsonPrimitive.content shouldBe "2026-12-17T08:00:00Z"
        }

    @Test
    fun `AC-6 the user sees the open invitation but never its link or code again`() =
        withServer {
            val alma = signUp("Alma")
            read(HELPERS, alma).shouldBeJson(NOTHING)

            invite(alma, SEE_ONLY + Permission.PUSH_DAY)

            read(HELPERS, alma).shouldBeJson(
                """{"invitation": {"permissions": ["SEE_PLAN", "SEE_HISTORY", "PUSH_DAY"],
                    "expiresAt": "2026-12-17T08:00:00Z"}, "helper": null}""",
            )
        }

    @Test
    fun `AC-6 an invitation without chosen permissions offers Support`() =
        withServer {
            val alma = signUp("Alma")

            invite(alma)

            read(HELPERS, alma).shouldBeJson(
                """{"invitation": {"permissions": ${ordered(SUPPORT)}, "expiresAt": "2026-12-17T08:00:00Z"},
                    "helper": null}""",
            )
        }

    @Test
    fun `AC-6 an invitation with a bad list of permissions is refused whole and keeps the open one`() =
        withServer {
            val alma = signUp("Alma")
            val open = invite(alma)

            BAD_LISTS.forEach { list ->
                withClue(list) {
                    post(INVITATION, alma, """{"permissions": $list}""")
                        .shouldRefuse(HttpStatusCode.BadRequest, "invalid_request")
                }
            }

            open(open, signUp("Bo"))
        }

    @Test
    fun `AC-6 a new invitation replaces the open one`() =
        withServer {
            val alma = signUp("Alma")
            val bo = signUp("Bo")
            val first = invite(alma)
            val second = invite(alma)

            post(REDEEM, bo, first.body()).shouldRefuse(HttpStatusCode.NotFound, "invalid_invitation")
            open(second, bo)
        }

    @Test
    fun `AC-6 the user can cancel the invitation and cancelling again does nothing`() =
        withServer {
            val alma = signUp("Alma")
            val invitation = invite(alma)

            repeat(2) {
                send(HttpMethod.Delete, INVITATION, bearer = alma.token).status shouldBe HttpStatusCode.NoContent
            }

            read(HELPERS, alma).shouldBeJson(NOTHING)
            post(REDEEM, signUp("Bo"), invitation.body()).shouldRefuse(HttpStatusCode.NotFound, "invalid_invitation")
        }

    // ---------------------------------------------------------------- AC-7

    @Test
    fun `AC-7 the right code shows the nickname of the user and what is offered and connects nobody yet`() =
        withServer {
            val alma = signUp("Alma")
            val bo = signUp("Bo")

            val offer = post(REDEEM, bo, invite(alma, SEE_ONLY).body())

            val id =
                offer
                    .ok()
                    .getValue("invitationId")
                    .jsonPrimitive.content
            offer.shouldBeJson("""{"invitationId": $id, "nickname": "Alma", "permissions": ${ordered(SEE_ONLY)}}""")
            count("helper_connections") shouldBe 0
            getPlan(bo.token).shouldRefuse(HttpStatusCode.Forbidden, "not_connected")
        }

    @Test
    fun `AC-7 a wrong code says only that and the fifth ends the invitation`() =
        withServer {
            val invitation = invite(signUp("Alma"))
            val bo = signUp("Bo")
            val wrong = invitation.body(wrong(invitation.code))

            repeat(4) { post(REDEEM, bo, wrong).shouldRefuse(HttpStatusCode.BadRequest, "wrong_code") }

            post(REDEEM, bo, wrong).shouldRefuse(HttpStatusCode.NotFound, "invalid_invitation")
            post(REDEEM, bo, invitation.body()).shouldRefuse(HttpStatusCode.NotFound, "invalid_invitation")
        }

    @Test
    fun `AC-7 an expired or used or cancelled or unknown invitation gives one and the same answer`() =
        withServer {
            val bo = signUp("Bo")
            val expired = invite(signUp("Eva"))
            clock.advanceBy(Duration.ofHours(48))
            val finn = signUp("Finn")
            val cancelled = invite(finn)
            send(HttpMethod.Delete, INVITATION, bearer = finn.token)
            val used = invite(signUp("Alma"))
            val dina = signUp("Dina")
            post(ANSWER, dina, """{"invitationId": ${open(used, dina)}}""").ok()
            val unknown = Invitation("A".repeat(43), "123456")

            val answers =
                listOf(expired, cancelled, used, unknown).flatMap { invitation ->
                    listOf(invitation.body(), invitation.body(wrong(invitation.code)))
                        .map { post(REDEEM, bo, it) }
                        .map { it.status to it.bodyAsText() }
                }

            answers.toSet() shouldHaveSize 1
            answers.first() shouldBe (HttpStatusCode.NotFound to """{"result":"invalid_invitation"}""")
        }

    @Test
    fun `AC-7 a body without a token and a code as text is refused and counts as no try`() =
        withServer {
            val invitation = invite(signUp("Alma"))
            val bo = signUp("Bo")
            val token = invitation.token

            repeat(2) {
                listOf("", "[]", "{}", """{"token": "$token"}""", """{"token": "$token", "code": null}""").forEach {
                    withClue(it) { post(REDEEM, bo, it).shouldRefuse(HttpStatusCode.BadRequest, "invalid_request") }
                }
            }

            open(invitation, bo)
        }

    // ---------------------------------------------------------------- AC-9

    @Test
    fun `AC-9 a user with a helper cannot invite another and is not told who is in the way`() =
        withServer {
            val alma = signUp("Alma")
            join(alma, signUp("Bo"))

            post(INVITATION, alma, "{}").shouldRefuse(HttpStatusCode.Conflict, "user_has_helper")
        }

    @Test
    fun `AC-9 nobody can be their own helper`() =
        withServer {
            val alma = signUp("Alma")

            post(REDEEM, alma, invite(alma).body()).shouldRefuse(HttpStatusCode.Conflict, "own_helper")
        }

    @Test
    fun `AC-9 a helper who helps someone is refused a second user when typing the code and when answering`() =
        withServer {
            val bo = signUp("Bo")
            val carl = signUp("Carl")
            val offer = open(invite(carl), bo)
            join(signUp("Alma"), bo)

            post(ANSWER, bo, """{"invitationId": $offer}""").shouldRefuse(HttpStatusCode.Conflict, "helper_has_user")
            val again = post(REDEEM, bo, invite(carl).body())

            again.shouldRefuse(HttpStatusCode.Conflict, "helper_has_user")
            listOf("Alma", "Carl").forEach { again.bodyAsText() shouldNotContain it }
            read(HELPERS, carl).ok().getValue("helper").toString() shouldBe "null"
        }
}
