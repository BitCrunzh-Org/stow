package app.stow.client.helper

import app.stow.api.RejectReason
import app.stow.api.StowJson
import app.stow.api.helper.AlertSettingsDto
import app.stow.api.helper.ConnectionState
import app.stow.api.helper.PausedResponse
import app.stow.client.auth.resultBody
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.test.runCurrent
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/**
 * Slice 005 T-22, second part (AC-37, AC-10, AC-15, AC-21): sending the helper's own alert settings. What the server
 * does with them is in its `HelperAlertSettingsRouteTest`.
 *
 * API chosen here:
 * - `data class HelperSettingsChange.Alerts(opened: AlertSettingsDto, chosen: AlertSettingsDto)` with
 *   `fun onto(now: AlertSettingsDto): AlertSettingsDto`, as `Reminders`
 * - [HelperActionSender.sendSettings] takes it too: it asks for the plan, puts the change onto its `alertSettings` and
 *   sends them whole with `PATCH /api/helper/alert-settings`, not as an action. `NoAccess` without them in the plan
 *
 * Readings:
 * - They are the helper's own settings and not in the user's plan settings, but they are saved in the same way: they
 *   too are sent whole and have no version, and the helper may have the page open in two places.
 * - The browser choice comes with T-23. Until then it goes back just as the newest plan told it.
 * - Sending the same again is safe, so it needs no id.
 */
class HelperAlertSettingsTest {
    private val stored =
        AlertSettingsDto(
            email = true,
            browser = false,
            daily = false,
            quietStart = LocalTime(22, 0),
            quietEnd = LocalTime(7, 0),
        )
    private val daily = HelperSettingsChange.Alerts(stored, stored.copy(daily = true))

    private val ConnectingPage.shown
        get() = assertIs<HelperPlanState.Shown>(plan.state.value).plan.alertSettings

    private fun page(test: suspend ConnectingPage.() -> Unit) =
        connectingPage {
            base.plan = base.plan.copy(alertSettings = stored)
            open(ConnectionState.CONNECTED)
            test()
        }

    @Test
    fun `AC-37 each alert setting is put onto the newest settings on its own`() {
        val edits =
            listOf<(AlertSettingsDto) -> AlertSettingsDto>(
                { it.copy(email = false) },
                { it.copy(browser = true) },
                { it.copy(daily = true) },
                { it.copy(quietStart = LocalTime(0, 0), quietEnd = LocalTime(9, 30)) },
            )
        edits.forEachIndexed { index, edit ->
            val now = (edits - edit).fold(stored) { settings, other -> other(settings) }
            assertEquals(edit(now), HelperSettingsChange.Alerts(stored, edit(stored)).onto(now), "edit no. $index")
        }
    }

    @Test
    fun `AC-37 AC-21 a change is sent whole onto the newest settings and is in the plan at once`() =
        page {
            // Changed on another page since this one asked.
            val newer = stored.copy(browser = true, quietEnd = LocalTime(9, 0))
            base.plan = base.plan.copy(alertSettings = newer)

            assertEquals(HelperSendResult.Done, sender.sendSettings(daily))
            test.runCurrent()

            val sent = server.sent.single()
            assertEquals(HttpMethod.Patch to "/api/helper/alert-settings", sent.method to sent.url.encodedPath)
            assertEquals(newer.copy(daily = true), server.body<AlertSettingsDto>())
            assertEquals(newer.copy(daily = true), shown)
        }

    @Test
    fun `AC-10 AC-15 AC-37 each refusal says whether the helper may try again and changes nothing`() =
        page {
            val paused = PausedResponse(PausedResponse.PAUSED, HelperPlanFixtures.TOMORROW)
            val notTaken = HelperSendResult.Refused(RejectReason.NOT_APPLICABLE)
            val refusals =
                listOf(
                    Triple(HttpStatusCode.Forbidden, resultBody("not_allowed"), HelperSendResult.NoAccess),
                    Triple(HttpStatusCode.Forbidden, resultBody("not_connected"), HelperSendResult.NoAccess),
                    Triple(HttpStatusCode.Forbidden, StowJson.encodeToString(paused), HelperSendResult.NoAccess),
                    Triple(HttpStatusCode.BadRequest, resultBody("invalid_request"), notTaken),
                    Triple(HttpStatusCode.ServiceUnavailable, "", HelperSendResult.NoAnswer),
                    // Last, as it signs the page out.
                    Triple(HttpStatusCode.Unauthorized, resultBody("unauthorized"), HelperSendResult.NoAccess),
                )
            refusals.forEach { (status, body, expected) ->
                server.refuseAlertSettings = status to body
                assertEquals(expected, sender.sendSettings(daily), "$status $body")
            }
            assertEquals(refusals.size, server.sent.size)
            assertEquals(stored, base.plan.alertSettings)
        }

    @Test
    fun `AC-37 a change tried again after a lost answer is done and sent once`() =
        page {
            server.loseAnswer = true
            assertEquals(HelperSendResult.NoAnswer, sender.sendSettings(daily))
            test.runCurrent()
            assertEquals(stored.copy(daily = true), shown)

            assertEquals(HelperSendResult.Done, sender.sendSettings(daily))
            assertEquals(1, server.sent.size)
        }

    @Test
    fun `AC-10 AC-37 without the settings in the plan nothing is sent`() =
        page {
            base.plan = base.plan.copy(alertSettings = null)

            assertEquals(HelperSendResult.NoAccess, sender.sendSettings(daily))
            test.runCurrent()

            assertEquals(emptyList(), server.sent.map { it.url.encodedPath })
            assertEquals(null, shown)
        }
}
