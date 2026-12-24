package app.stow.server.routes

import app.stow.api.helper.AlertSettingsDto
import app.stow.api.helper.toDomain
import app.stow.server.helper.HelperAlertSettings
import app.stow.server.helper.helperConnection
import io.ktor.server.routing.Route
import io.ktor.server.routing.patch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalTime

/**
 * `PATCH /api/helper/alert-settings` with a whole [AlertSettingsDto] (spec 005
 * AC-37):
 *
 * - `204` when it is stored.
 * - `400 invalid_request` for any other body, also one with seconds in a time.
 * - `403 not_allowed`, and nothing changes, without "Get alerts" now.
 *
 * Must be inside `helperGate`, which gives the connection.
 */
fun Route.helperAlertSettingsRoute(settings: HelperAlertSettings) {
    patch("/alert-settings") {
        val request = readBody(call, AlertSettingsDto.serializer())
        if (request == null || !request.quietStart.isWholeMinute() || !request.quietEnd.isWholeMinute()) {
            call.respondInvalidRequest()
            return@patch
        }
        val connection = call.helperConnection
        call.respondOwn(withContext(Dispatchers.IO) { settings.change(connection, request.toDomain()) })
    }
}

private fun LocalTime.isWholeMinute(): Boolean = this == LocalTime(hour, minute)
