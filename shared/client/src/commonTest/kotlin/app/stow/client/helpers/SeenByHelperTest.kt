package app.stow.client.helpers

import app.stow.api.ResultResponse
import app.stow.api.Routes
import app.stow.api.StowJson
import app.stow.api.helper.PausedResponse
import app.stow.client.auth.ALEX
import app.stow.client.auth.KIM
import app.stow.client.auth.LINK_TOKEN
import app.stow.client.auth.SessionState
import app.stow.client.auth.resultBody
import app.stow.client.helper.HelperPlanFixtures
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.time.Duration.Companion.hours

/**
 * Slice 005 T-19, third part (AC-12, with AC-15, AC-16 and AC-45): "See what <helper> sees" in the logic of the
 * user's phone. What is shown is tested in `SeenByHelperScreenTest` (`shared/ui`), and the route in
 * `HelperPreviewRouteTest` (`server`).
 *
 * API, added to what [HelpersTest] describes, package `app.stow.client.helpers`:
 * - `val Helpers.seen: SeenByHelper`, which follows the session through `Helpers.start` too
 * - `class SeenByHelper` with `val state: StateFlow<SeenByHelperState>`, `suspend fun open()` (asks the server, each
 *   time the page comes into view and for "try again") and `fun close()` (drops what is held, when the page closes)
 * - `sealed interface SeenByHelperState`: `data object Asking` (also when nothing is open), `data object NoContact`,
 *   `data class Paused(val until: LocalDate)`, `data object NotConnected` and `data class Shown(val plan: HelperPlan)`
 *
 * Readings:
 * - It asks only when it is told to: no polling.
 * - While it asks again, what was there stays. Any answer takes its place, and so does no answer: an old plan is not
 *   what the helper sees now.
 * - An answer that cannot be read, or a refusal it does not know, is no contact.
 * - An answer that comes after `close()`, or in another session, is not shown.
 * - It is only in memory, and changes nothing in [HelpersState].
 */
class SeenByHelperTest {
    private val plan = HelperPlanFixtures.plan(listOf(HelperPlanFixtures.task("laundry")))
    private val later = HelperPlanFixtures.plan(listOf(HelperPlanFixtures.task("shopping")))
    private val until = LocalDate(2026, 12, 21)
    private val paused =
        HttpStatusCode.Conflict to StowJson.encodeToString(PausedResponse(PausedResponse.PAUSED, until))
    private val notConnected = HttpStatusCode.Conflict to resultBody(ResultResponse.NOT_CONNECTED)

    /** Bo helps Kim and would get [plan]. */
    private fun seenTest(test: suspend HelpersPhone.(SeenByHelper) -> Unit) =
        helpersTest {
            open(bo())
            server.preview.answer = FakePreview.of(plan)
            test(helpers.seen)
        }

    @Test
    fun `AC-12 AC-15 AC-16 the user gets just what the helper gets or why there is nothing`() =
        seenTest { seen ->
            assertEquals(SeenByHelperState.Asking, seen.state.value)

            val expected =
                mapOf(
                    FakePreview.of(plan) to SeenByHelperState.Shown(plan),
                    paused to SeenByHelperState.Paused(until),
                    FakePreview.of(later) to SeenByHelperState.Shown(later),
                    notConnected to SeenByHelperState.NotConnected,
                )
            expected.forEach { (answer, state) ->
                server.preview.answer = answer
                seen.open()
                assertEquals(state, seen.state.value)
            }
        }

    @Test
    fun `AC-12 without a usable answer nothing old is shown and it can be asked for again`() =
        seenTest { seen ->
            val unusable =
                listOf(
                    HttpStatusCode.ServiceUnavailable to "",
                    HttpStatusCode.OK to "<html>",
                    HttpStatusCode.Conflict to resultBody("something_new"),
                    HttpStatusCode.Conflict to "<html>",
                )
            unusable.forEach { answer ->
                server.preview.answer = FakePreview.of(plan)
                seen.open()
                assertEquals(SeenByHelperState.Shown(plan), seen.state.value)

                server.preview.answer = answer
                seen.open()
                assertEquals<SeenByHelperState>(SeenByHelperState.NoContact, seen.state.value, "$answer")
            }

            server.preview.answer = FakePreview.of(plan)
            server.offline = true
            seen.open()
            assertEquals<SeenByHelperState>(SeenByHelperState.NoContact, seen.state.value)
            server.offline = false
            seen.open()
            assertEquals<SeenByHelperState>(SeenByHelperState.Shown(plan), seen.state.value)
        }

    @Test
    fun `AC-12 what is shown stays until the new answer comes`() =
        seenTest { seen ->
            seen.open()
            server.preview.answer = FakePreview.of(later)
            val slow = CompletableDeferred<Unit>().also { server.gate = it }
            test.launch { seen.open() }
            test.runCurrent()
            assertEquals<SeenByHelperState>(SeenByHelperState.Shown(plan), seen.state.value)

            slow.complete(Unit)
            test.runCurrent()
            assertEquals<SeenByHelperState>(SeenByHelperState.Shown(later), seen.state.value)
        }

    @Test
    fun `AC-12 looking asks for the preview once and changes nothing`() =
        seenTest { seen ->
            val before = state
            server.reads.clear()

            seen.open()
            test.advanceTimeBy(1.hours)
            test.runCurrent()

            assertEquals(listOf(Routes.HELPERS_PREVIEW), server.reads)
            assertEquals(emptyList(), server.sent)
            assertEquals(before, state)
        }

    @Test
    fun `AC-12 AC-45 it is gone when the page closes also when the answer comes after that`() =
        seenTest { seen ->
            seen.open()
            seen.close()
            assertEquals<SeenByHelperState>(SeenByHelperState.Asking, seen.state.value)

            whileSlow({ seen.open() }, { seen.close() })
            assertEquals<SeenByHelperState>(SeenByHelperState.Asking, seen.state.value)

            seen.open()
            assertEquals<SeenByHelperState>(SeenByHelperState.Shown(plan), seen.state.value)
        }

    @Test
    fun `AC-45 it goes with the session and what comes too late is not shown to the next one`() =
        seenTest { seen ->
            seen.open()
            session.signOut()
            test.runCurrent()
            assertEquals<SeenByHelperState>(SeenByHelperState.Asking, seen.state.value)

            session.redeem(LINK_TOKEN)
            whileSlow({ seen.open() }, { session.signOut() })
            assertEquals<SeenByHelperState>(SeenByHelperState.Asking, seen.state.value)

            session.redeem(LINK_TOKEN)
            seen.open()
            assertEquals<SeenByHelperState>(SeenByHelperState.Shown(plan), seen.state.value)
            server.unauthorized = true
            seen.open()
            test.runCurrent()
            assertEquals(SessionState.SIGNED_OUT, session.state.value)
            assertEquals<SeenByHelperState>(SeenByHelperState.Asking, seen.state.value)
        }

    @Test
    fun `AC-45 it is not asked for in the name of another account that signs in at that moment`() =
        seenTest { seen ->
            server.account = KIM
            session.redeem(LINK_TOKEN)
            test.runCurrent()
            signInBeforeTokenIsRead(ALEX)

            seen.open()
            test.runCurrent()

            assertEquals(SessionState.SIGNED_IN, session.state.value)
            assertFalse(tokenOf(ALEX) in server.preview.askedWith, "${server.preview.askedWith}")
            assertEquals<SeenByHelperState>(SeenByHelperState.Asking, seen.state.value)
        }
}
