package app.stow.ui.helpers

import app.stow.api.Routes
import app.stow.api.StowJson
import app.stow.api.helper.HelperActivityDto
import app.stow.api.helper.HelperActivityKind
import app.stow.api.helper.HelperActivityResponse
import app.stow.api.helper.HelperAlertDto
import app.stow.api.helper.SentAlertDto
import app.stow.api.helper.SentAlertsResponse
import app.stow.domain.helper.AlertEnd
import app.stow.domain.helper.AlertKind
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpStatusCode
import kotlinx.datetime.LocalDate
import kotlin.time.Instant

/** 00:10 on [MONDAY] in Copenhagen; still Sunday in UTC. */
internal val JUST_NOW: Instant = Instant.parse("2026-12-13T23:10:00Z")

/** Something Bo did [JUST_NOW]; a higher [id] is a later change. */
internal fun did(
    id: Long,
    kind: HelperActivityKind,
    title: String? = "Vasketøj",
    day: LocalDate? = null,
) = HelperActivityDto(id, kind, title, JUST_NOW, nickname = "Bo", day = day)

/** Bo was told [JUST_NOW] that a task waits; a higher [id] is a later alert. */
internal fun told(
    id: Long,
    title: String = "Vasketøj",
) = SentAlertDto(
    HelperAlertDto(id, AlertKind.WAITING, "task-$id", MONDAY, title = title, madeAt = JUST_NOW),
    nickname = "Bo",
)

/** No word of it is wider than the phone at 200 percent: the JVM measures a broken word in two ways. */
private const val LONG_TITLE = "Hente medicin på apoteket ved siden af biblioteket"
internal const val LONG_NAME = "Anne-Margrethe fra bostøtten"

internal val LONG_ACTIVITY =
    did(1, HelperActivityKind.EDITED_ONCE, LONG_TITLE, MONDAY).copy(nickname = LONG_NAME)

internal val LONG_ALERT: SentAlertDto =
    told(1, LONG_TITLE).let {
        it.copy(alert = it.alert.copy(closedAt = JUST_NOW, end = AlertEnd.DONE), nickname = LONG_NAME)
    }

/** Activity and Alerts sent on [HelpersPageServer], newest first and in pages of [pageSize]. */
internal class PageLists {
    @Volatile var activity = emptyList<HelperActivityDto>()

    @Volatile var alerts = emptyList<SentAlertDto>()

    @Volatile var pageSize = 50

    /** Which of the two have been asked for. */
    @Volatile var asked = emptySet<String>()

    fun answer(request: HttpRequestData): Pair<HttpStatusCode, String> {
        val path = request.url.encodedPath
        val before = request.url.parameters["before"]?.toLong() ?: Long.MAX_VALUE
        asked = asked + path
        val json =
            if (path == Routes.HELPERS_ACTIVITY) {
                val found = activity.filter { it.id < before }
                val page = found.take(pageSize)
                StowJson.encodeToString(HelperActivityResponse(page, page.lastOrNull()?.id.takeIf { page != found }))
            } else {
                val found = alerts.filter { it.alert.id < before }
                val page = found.take(pageSize)
                StowJson.encodeToString(
                    SentAlertsResponse(
                        page,
                        page
                            .lastOrNull()
                            ?.alert
                            ?.id
                            .takeIf { page != found },
                    ),
                )
            }
        return HttpStatusCode.OK to json
    }
}
