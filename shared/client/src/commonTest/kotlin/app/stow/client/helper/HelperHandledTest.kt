package app.stow.client.helper

import app.stow.api.helper.ConnectionState
import app.stow.api.helper.HandledRequest
import app.stow.api.helper.HandledTaskDto
import app.stow.api.helper.HelperAlertDto
import app.stow.api.helper.HelperSlidingDto
import app.stow.api.helper.HelperWaitingDto
import app.stow.client.auth.resultBody
import app.stow.client.helper.HelperPlanFixtures.TODAY
import app.stow.client.helper.HelperPlanFixtures.TOMORROW
import app.stow.client.sync.SYNC_START
import app.stow.domain.helper.AlertKind
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.test.runCurrent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/**
 * Slice 005 T-21, first part (AC-23, AC-36, AC-21): marking a row of Attention Handled.
 *
 * API chosen here: `Routes.HELPER_HANDLED` = "/api/helper/handled" and, on [HelperActionSender],
 * `suspend fun markHandled(handled: HandledRequest): HelperSendResult`. It is asked inside
 * [HelperSession.whileSignedInAs], and the plan is asked for again after every try, as for the actions.
 * - `Done` for a `204`; `NoAccess` when paused, not connected, not allowed or not signed in; `NoAnswer` when nobody
 *   knows whether it arrived. Sending the same again is always safe, so it needs no id.
 *
 * Reading: the row goes when the plan that comes at once after the answer no longer has it, and not before, so a
 * failure leaves it where it is.
 */
class HelperHandledTest {
    private val both = HandledRequest(alerts = listOf(1), waiting = listOf(HandledTaskDto("a", TODAY)))
    private val sliding = HandledRequest(sliding = listOf(HandledTaskDto("b", TODAY)))

    private val ConnectingPage.rows
        get() = HelperAttentionView.rows(assertIs<HelperPlanState.Shown>(plan.state.value).plan).map { it.handled }

    /** The page with a waiting task that has an alert, and one that keeps sliding. */
    private fun page(test: suspend ConnectingPage.() -> Unit) =
        connectingPage {
            base.plan =
                HelperPlanFixtures.plan(listOf(HelperPlanFixtures.task("a"), HelperPlanFixtures.task("b"))).copy(
                    alerts = listOf(HelperAlertDto(1, AlertKind.WAITING, "a", TODAY, title = "A", madeAt = SYNC_START)),
                    waiting = listOf(HelperWaitingDto("a", TODAY, waitingSince = null, overrides = null)),
                    sliding = listOf(HelperSlidingDto("b", TODAY, moves = 3)),
                )
            open(ConnectionState.CONNECTED)
            assertEquals(listOf(both, sliding), rows)
            test()
        }

    @Test
    fun `AC-23 AC-21 a row marked Handled is sent whole and is off the list at once`() =
        page {
            assertEquals(HelperSendResult.Done, sender.markHandled(rows.first()))
            test.runCurrent()

            val sent = server.sent.single()
            assertEquals(HttpMethod.Post to "/api/helper/handled", sent.method to sent.url.encodedPath)
            assertEquals(both, server.body<HandledRequest>())
            assertEquals(listOf(sliding), rows)

            assertEquals(HelperSendResult.Done, sender.markHandled(sliding))
            test.runCurrent()
            assertEquals(emptyList(), rows)
        }

    @Test
    fun `AC-23 without an answer the row stays and can be marked again`() =
        page {
            base.offline = true
            assertEquals(HelperSendResult.NoAnswer, sender.markHandled(both))
            test.runCurrent()
            assertEquals(listOf(both, sliding), rows)
            base.offline = false

            server.loseAnswer = true
            assertEquals(HelperSendResult.NoAnswer, sender.markHandled(both))
            assertEquals(HelperSendResult.Done, sender.markHandled(both))
            test.runCurrent()

            assertEquals(listOf(sliding), rows)
        }

    @Test
    fun `AC-20 when the permission is gone nothing is marked and the plan is asked for at once`() =
        page {
            server.refuseHandled = HttpStatusCode.Forbidden to resultBody("not_allowed")
            base.plan = base.plan.copy(waiting = null, sliding = null)

            assertEquals(HelperSendResult.NoAccess, sender.markHandled(both))
            test.runCurrent()

            assertEquals(listOf(HandledRequest(alerts = listOf(1))), rows)
        }

    @Test
    fun `AC-15 AC-5 during a pause and after signing out nothing is marked`() =
        page {
            server.pausedUntil = TOMORROW
            assertEquals(HelperSendResult.NoAccess, sender.markHandled(both))
            test.runCurrent()
            assertEquals<HelperPlanState>(HelperPlanState.Paused(TOMORROW), plan.state.value)

            session.signOut()
            val before = server.sent.size
            assertEquals(HelperSendResult.NoAccess, sender.markHandled(both))
            assertEquals(before, server.sent.size)
        }
}
