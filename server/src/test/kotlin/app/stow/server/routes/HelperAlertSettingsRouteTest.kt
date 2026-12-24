package app.stow.server.routes

import app.stow.api.helper.AlertSettingsDto
import app.stow.domain.helper.Permission
import app.stow.server.testing.HelperAlertsServerTest
import app.stow.server.testing.HelperWebTestSupport.send
import app.stow.server.testing.PlanTestSupport.day
import app.stow.server.testing.PlanTestSupport.time
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.ApplicationTestBuilder
import kotlin.test.Test

/**
 * Spec 005 T-22, first part: the helper's alert settings on the server (AC-37, with AC-10, AC-15 and AC-16). What
 * they do to the emails is in `HelperAlertMailJobsTest`.
 *
 * Contract assumed here (for the implementer):
 * - In `app.stow.api.helper`, `@Serializable`, without defaults, so that a field left out is never set back unseen:
 *
 *       data class AlertSettingsDto(
 *           val email: Boolean,
 *           val browser: Boolean,
 *           val daily: Boolean,        // one summary a day at 08:00; false is each alert at once
 *           val quietStart: LocalTime, // whole minutes, in the user's time zone; the same as quietEnd for none
 *           val quietEnd: LocalTime,
 *       )
 *       // HelperPlan, last: val alertSettings: AlertSettingsDto? = null   // null without GET_ALERTS now, as `alerts`
 *
 * - `Routes.HELPER_ALERT_SETTINGS` = `PATCH /api/helper/alert-settings`, behind `helperGate`, with all of an
 *   `AlertSettingsDto`. `204` without a body when they are stored. `400 invalid_request` for any other body, also one
 *   with seconds in a time. `403 not_allowed` without GET_ALERTS now. After a refusal nothing has changed.
 * - Migration V20 adds the settings to `helper_connections`, where every connection starts with the defaults of
 *   `AlertSettings`, and `helper_alerts.mailed_at` (see `HelperAlertMailServerTest`). No column name there may hold
 *   "email": `MigrationsTest` takes that for a stored address (spec 005 AC-6).
 *
 * Readings (where the spec leaves it open, the smallest one):
 * 1. The page gets them with the plan, next to the alerts: it already asks for that every minute and after what the
 *    helper does, and the browser notifications (T-23) need both together.
 * 2. Without "Get alerts" there is nothing to set. What was set is kept for when the permission is back.
 * 3. They belong to the connection: a later one, also with the same helper, starts with the defaults.
 * 4. They are the helper's own, so a change is not in the user's Activity (AC-40) and the user is not shown them.
 */
class HelperAlertSettingsRouteTest : HelperAlertsServerTest() {
    private companion object {
        const val ALERT_SETTINGS = "/api/helper/alert-settings"
        val DEFAULTS =
            AlertSettingsDto(email = true, browser = true, daily = false, quietStart = time(22), quietEnd = time(7))
        val OTHERS =
            AlertSettingsDto(email = false, browser = false, daily = true, quietStart = time(0), quietEnd = time(9, 30))
        const val OTHERS_JSON =
            """{"email": false, "browser": false, "daily": true, "quietStart": "00:00", "quietEnd": "09:30"}"""
    }

    private suspend fun ApplicationTestBuilder.patch(
        by: User,
        json: String = OTHERS_JSON,
    ): HttpResponse = send(HttpMethod.Patch, ALERT_SETTINGS, json, bearer = by.token)

    private suspend fun HttpResponse.shouldBeStored() {
        (status to bodyAsText()) shouldBe (HttpStatusCode.NoContent to "")
    }

    private suspend fun ApplicationTestBuilder.settingsOf(helper: User) = helperPlan(helper.token).alertSettings

    @Test
    fun `AC-37 a new helper has both kinds on and each alert at once with quiet hours from 22 to 7`() =
        withServer {
            settingsOf(helperFor(almaWith(plan))) shouldBe DEFAULTS
        }

    @Test
    fun `AC-37 the helper changes every setting for themselves only and nothing else changes`() =
        withServer {
            val alma = almaWith(plan, medicine())
            val bo = helperFor(alma)
            val dina = helperFor(signUp("Carl"), nickname = "Dina")
            val before = helperPlan(bo.token)

            repeat(2) { patch(bo).shouldBeStored() }

            helperPlan(bo.token) shouldBe before.copy(alertSettings = OTHERS)
            settingsOf(dina) shouldBe DEFAULTS
            withClue("not told to the user") { activityOf(alma).shouldBeEmpty() }
        }

    @Test
    fun `AC-37 an unclear request is refused whole and changes nothing`() =
        withServer {
            val bo = helperFor(almaWith(plan))
            patch(bo).shouldBeStored()
            val bad =
                listOf(
                    "",
                    "[]",
                    "{}",
                    """{"email": true}""",
                    OTHERS_JSON.replace(""""daily": true, """, ""),
                    OTHERS_JSON.replace("\"daily\": true", "\"daily\": null"),
                    OTHERS_JSON.replace("\"daily\": true", "\"daily\": \"sometimes\""),
                    OTHERS_JSON.replace("09:30", "24:00"),
                    OTHERS_JSON.replace("09:30", "9.30"),
                    OTHERS_JSON.replace("09:30", "09:30:15"),
                    OTHERS_JSON.replace("00:00", "00:00:00.5"),
                )

            bad.forEach { withClue(it) { patch(bo, it).shouldRefuse(HttpStatusCode.BadRequest, "invalid_request") } }

            settingsOf(bo) shouldBe OTHERS
        }

    @Test
    fun `AC-10 AC-37 without Get alerts there are no settings to see or change and they are kept`() =
        withServer {
            val alma = almaWith(plan)
            val bo = helperFor(alma)
            patch(bo).shouldBeStored()

            change(alma, SUPPORT - Permission.GET_ALERTS).ok()

            settingsOf(bo) shouldBe null
            patch(bo, OTHERS_JSON.replace("false", "true")).shouldRefuse(HttpStatusCode.Forbidden, "not_allowed")
            change(alma, SUPPORT).ok()
            settingsOf(bo) shouldBe OTHERS
            withClue("the user is no helper") {
                patch(alma).shouldRefuse(HttpStatusCode.Forbidden, "not_connected")
            }
        }

    @Test
    fun `AC-15 AC-16 nothing is changed during a pause or after the end and a new connection has the defaults`() =
        withServer {
            val alma = almaWith(plan)
            val bo = helperFor(alma)
            post(PAUSE, alma, until(day(1))).ok()
            patch(bo).shouldBeJson("""{"result": "paused", "until": "${day(1)}"}""", HttpStatusCode.Forbidden)
            post(PAUSE, alma, RESUME).ok()
            settingsOf(bo) shouldBe DEFAULTS
            patch(bo).shouldBeStored()

            remove(CONNECTION, alma).status shouldBe HttpStatusCode.NoContent
            patch(bo).shouldRefuse(HttpStatusCode.Forbidden, "not_connected")
            join(alma, bo, SUPPORT)

            settingsOf(bo) shouldBe DEFAULTS
        }
}
