package app.stow.client.sync

import app.stow.api.Action
import app.stow.api.PlanSettingsDto
import app.stow.client.store.LocalStore
import app.stow.domain.Now
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.FixedOffsetTimeZone
import kotlinx.datetime.IllegalTimeZoneException
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

/**
 * Keeps the plan settings' zone on the phone's zone (plan 003
 * `sync/TimeZoneWatch.kt`; AC-19). The app shell calls [check] on start and
 * on coming to the foreground.
 *
 * The zone compared is that of the plan settings the user sees: the stored
 * copy with the unsent settings changes on top. Before the first plan
 * settings nothing is sent, so first start's `UpdatePlanSettings` comes first
 * (AC-11). A phone zone that is only a fixed offset (no IANA name) is not
 * sent, as the server takes IANA region ids only.
 */
class TimeZoneWatch(
    private val store: LocalStore,
    private val enqueue: suspend (Action) -> Action,
    private val phoneZone: () -> TimeZone = { TimeZone.currentSystemDefault() },
) {
    private val lock = Mutex()

    /** Enqueues one `UpdatePlanSettings` with the phone's zone when it differs from the settings' zone. */
    suspend fun check() {
        lock.withLock {
            val settings = store.shownSettings() ?: return
            val zone = phoneZone()
            if (zone is FixedOffsetTimeZone || zone.id == settings.timeZone) return
            // The id is replaced by the queue.
            enqueue(Action.UpdatePlanSettings(clientActionId = "", settings = settings.copy(timeZone = zone.id)))
        }
    }
}

/**
 * "Now" for the views (AC-19): the local date and time at [at] in the plan
 * settings' zone, or in [phoneZone] while there are no plan settings or
 * their zone is unknown to this phone.
 */
fun planNow(
    at: Instant,
    settings: PlanSettingsDto?,
    phoneZone: TimeZone,
): Now {
    val zone = settings?.let { zoneOrNull(it.timeZone) } ?: phoneZone
    val local = at.toLocalDateTime(zone)
    return Now(local.date, local.time)
}

private fun zoneOrNull(id: String): TimeZone? =
    try {
        TimeZone.of(id)
    } catch (_: IllegalTimeZoneException) {
        null
    }

/**
 * The plan settings the user sees: the last unsent (or applied, not yet
 * pulled) `UpdatePlanSettings`, else the stored server copy's settings.
 */
internal suspend fun LocalStore.shownSettings(): PlanSettingsDto? {
    val unsent = (appliedActions() + pendingActions()).sortedBy { it.seq }.map { it.action }
    val latest = unsent.filterIsInstance<Action.UpdatePlanSettings>().lastOrNull()
    return latest?.settings ?: serverCopy().settings
}
