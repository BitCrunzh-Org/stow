package app.stow.ui.settings

import app.stow.api.PlanSettingsDto
import app.stow.api.TimeRangeDto
import app.stow.domain.PreferredTime

// These settings with one of the planner settings changed, kept within what the server takes. For the user's own
// settings and for those a helper changes.

private const val MAX_MINUTES = 1440
private const val MAX_DAYS = 366

internal fun PlanSettingsDto.withGracePeriod(minutes: Int) = copy(gracePeriodMinutes = minutes.coerceIn(0, MAX_MINUTES))

internal fun PlanSettingsDto.withLookAheadDays(days: Int) = copy(lookAheadDays = days.coerceIn(0, MAX_DAYS))

/** [days] null is off. */
internal fun PlanSettingsDto.withCancelNearNextRepeat(days: Int?) =
    copy(
        cancelNearNextRepeatDays = days?.coerceIn(0, MAX_DAYS),
    )

internal fun PlanSettingsDto.withAskAfterMoves(moves: Int) = copy(askAfterMoves = moves.coerceIn(0, MAX_DAYS))

internal fun PlanSettingsDto.withLateMarkingDays(days: Int) = copy(lateMarkingDays = days.coerceIn(0, MAX_DAYS))

/** Any has no hours, so it changes nothing. */
internal fun PlanSettingsDto.withTimeOfDay(
    part: PreferredTime,
    range: TimeRangeDto,
): PlanSettingsDto =
    copy(
        timesOfDay =
            when (part) {
                PreferredTime.MORNING -> timesOfDay.copy(morning = range)
                PreferredTime.AFTERNOON -> timesOfDay.copy(afternoon = range)
                PreferredTime.EVENING -> timesOfDay.copy(evening = range)
                PreferredTime.ANY -> timesOfDay
            },
    )
