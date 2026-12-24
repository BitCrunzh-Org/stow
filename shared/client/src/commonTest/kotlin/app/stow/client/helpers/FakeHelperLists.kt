package app.stow.client.helpers

import app.stow.api.Routes
import app.stow.api.StowJson
import app.stow.api.helper.HelperActivityDto
import app.stow.api.helper.HelperActivityKind
import app.stow.api.helper.HelperActivityResponse
import app.stow.api.helper.HelperAlertDto
import app.stow.api.helper.SentAlertDto
import app.stow.api.helper.SentAlertsResponse
import app.stow.client.sync.SYNC_START
import app.stow.domain.helper.AlertKind
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import kotlin.time.Duration.Companion.minutes

/** Bo added a task; a higher [id] is a later change. */
fun activity(id: Long): HelperActivityDto {
    val madeAt = SYNC_START + id.toInt().minutes
    return HelperActivityDto(id, HelperActivityKind.ADDED, "Opgave $id", madeAt, nickname = "Bo")
}

/** Bo was told that a task waits; a higher [id] is a later alert. */
fun sentAlert(id: Long): SentAlertDto {
    val madeAt = SYNC_START + id.toInt().minutes
    return SentAlertDto(
        HelperAlertDto(id, AlertKind.WAITING, "task-$id", HELPERS_TODAY, title = "Opgave $id", madeAt = madeAt),
        nickname = "Bo",
    )
}

/** One request for a page of a list: what it asked for and the session token it came with. */
data class AskedPage(
    val path: String,
    val before: Long?,
    val token: String?,
)

/** Activity and Alerts sent on [FakeHelpersServer], in pages as `HelperActivityRoute` gives them, but smaller. */
class FakeHelperLists {
    /** Newest first. */
    var activity = emptyList<HelperActivityDto>()
    var alerts = emptyList<SentAlertDto>()

    /** Neither list can be read, while everything else can. */
    var readsFail = false
    val asked = mutableListOf<AskedPage>()

    /** [path] when it is that of one of the lists. */
    fun pathOf(path: String): String? = path.takeIf { it == Routes.HELPERS_ACTIVITY || it == Routes.HELPERS_ALERTS }

    fun answer(request: HttpRequestData): Pair<HttpStatusCode, String> {
        val path = request.url.encodedPath
        val before = request.url.parameters["before"]?.toLong()
        asked += AskedPage(path, before, request.headers[HttpHeaders.Authorization]?.removePrefix("Bearer "))
        return when {
            readsFail -> {
                HttpStatusCode.ServiceUnavailable to ""
            }

            path == Routes.HELPERS_ACTIVITY -> {
                val (page, next) = activity.page(before) { it.id }
                HttpStatusCode.OK to StowJson.encodeToString(HelperActivityResponse(page, next))
            }

            else -> {
                val (page, next) = alerts.page(before) { it.alert.id }
                HttpStatusCode.OK to StowJson.encodeToString(SentAlertsResponse(page, next))
            }
        }
    }

    private fun <T> List<T>.page(
        before: Long?,
        idOf: (T) -> Long,
    ): Pair<List<T>, Long?> {
        val found = filter { before == null || idOf(it) < before }
        val page = found.take(PAGE_SIZE)
        return page to if (found.size > PAGE_SIZE) idOf(page.last()) else null
    }

    companion object {
        const val PAGE_SIZE = 2
    }
}
