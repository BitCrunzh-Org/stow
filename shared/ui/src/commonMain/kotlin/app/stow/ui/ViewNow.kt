package app.stow.ui

import app.stow.client.sync.ShownPlan
import app.stow.client.sync.planNow
import app.stow.domain.Now
import kotlinx.coroutines.flow.StateFlow
import kotlinx.datetime.IllegalTimeZoneException
import kotlinx.datetime.TimeZone
import kotlin.time.Clock

/**
 * "Now" for a view (AC-19): [planNow] at the [clock]'s time in the shown [plan]'s settings zone, or in the
 * phone's current zone while there are none. Both zones are read again on every call, so the view follows a
 * change of zone (sent by `TimeZoneWatch`) without a restart.
 */
internal fun viewNow(
    clock: Clock,
    plan: StateFlow<ShownPlan?>,
    phoneZone: () -> TimeZone = { TimeZone.currentSystemDefault() },
): () -> Now = { planNow(clock.now(), plan.value?.settings, phoneZone()) }

/** The zone [viewNow] works in, read again on every call: the plan settings' zone, else the phone's. */
internal fun viewZone(
    plan: StateFlow<ShownPlan?>,
    phoneZone: () -> TimeZone = { TimeZone.currentSystemDefault() },
): () -> TimeZone =
    {
        plan.value?.settings?.let { zoneOrNull(it.timeZone) } ?: phoneZone()
    }

private fun zoneOrNull(id: String): TimeZone? =
    try {
        TimeZone.of(id)
    } catch (_: IllegalTimeZoneException) {
        null
    }
