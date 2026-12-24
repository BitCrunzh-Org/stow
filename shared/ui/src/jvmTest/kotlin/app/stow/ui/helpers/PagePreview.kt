package app.stow.ui.helpers

import app.stow.api.ResultResponse
import app.stow.api.StowJson
import app.stow.api.helper.AlertSettingsDto
import app.stow.api.helper.ConnectedHelperDto
import app.stow.api.helper.HelperAlertDto
import app.stow.api.helper.HelperEndedDto
import app.stow.api.helper.HelperPlan
import app.stow.api.helper.HelperSlidingDto
import app.stow.api.helper.HelperSlidingQuestionDto
import app.stow.api.helper.PausedResponse
import app.stow.domain.helper.AlertKind
import app.stow.domain.helper.Permission
import app.stow.domain.helper.PermissionPreset
import app.stow.ui.helper.HelperScreenFixtures
import app.stow.ui.next.NextFixtures
import io.ktor.http.HttpStatusCode
import kotlinx.datetime.LocalTime

internal val ALL_PERMISSIONS = PermissionPreset.FULL_SUPPORT.permissions + Permission.PUSH_DAY

/** What Bo gets with [ALL_PERMISSIONS]: something in every area, and every button that a helper can have. */
internal val SEEN_PLAN: HelperPlan =
    HelperScreenFixtures.plan.copy(
        permissions = ALL_PERMISSIONS.sorted(),
        planSettings = NextFixtures.copyOf().settings,
        alerts =
            with(HelperScreenFixtures.call) {
                listOf(HelperAlertDto(4, AlertKind.WAITING, id, MONDAY, title = title, madeAt = JUST_NOW))
            },
        sliding = listOf(HelperSlidingDto(HelperScreenFixtures.tidy.id, MONDAY, 3)),
        slidingQuestions = listOf(HelperSlidingQuestionDto(HelperScreenFixtures.tidy.id, MONDAY, MONDAY)),
        statistics = listOf(HelperEndedDto(HelperScreenFixtures.walk.id, MONDAY, true, 1)),
        alertSettings = AlertSettingsDto(true, false, false, LocalTime(22, 0), LocalTime(7, 0)),
    )

/** What Bo gets with See only: neither history nor anything to change. */
internal val SEEN_BY_ONE_WHO_ONLY_SEES: HelperPlan =
    HelperScreenFixtures.withoutHistory.copy(
        permissions = PermissionPreset.SEE_ONLY.permissions.sorted(),
        reminderSettings = null,
    )

/** What the helper sees, on [HelpersPageServer]. */
internal class PagePreview {
    @Volatile var plan = SEEN_PLAN

    /** As the real server answers for [helper] now. */
    fun answer(helper: ConnectedHelperDto?): Pair<HttpStatusCode, String> {
        val pausedUntil = helper?.pausedUntil
        return when {
            helper == null || helper.waiting -> {
                HttpStatusCode.Conflict to """{"result":"${ResultResponse.NOT_CONNECTED}"}"""
            }

            pausedUntil != null -> {
                val paused = PausedResponse(PausedResponse.PAUSED, pausedUntil)
                HttpStatusCode.Conflict to StowJson.encodeToString(paused)
            }

            else -> {
                HttpStatusCode.OK to StowJson.encodeToString(plan)
            }
        }
    }
}
