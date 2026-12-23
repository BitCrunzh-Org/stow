package app.stow.client.sync

import app.stow.client.auth.SessionState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** The platform's background job (Android: WorkManager); see [BackgroundSyncSwitch] and [BackgroundSync]. */
interface SyncSchedule {
    /** Runs [BackgroundSync] about every [BACKGROUND_SYNC_INTERVAL] with a network; keeps a running schedule. */
    fun startPeriodic()

    /** Cancels the periodic and the "soon" runs. */
    fun stop()

    /** One run soon, once there is a network (after a notification's answer, spec 004 AC-13, AC-14). */
    fun requestSoon()
}

/**
 * Turns the periodic background sync on and off with the session (spec 004 AC-21; ADR-0015). At app start it
 * is started when a session is stored ([signedIn]), without waiting for the UI: a process the job woke has no
 * UI and stays [SessionState.SIGNED_OUT], which must never stop the job. It is stopped only when [states] goes
 * from signed in to signed out, and started again on the next sign-in.
 */
class BackgroundSyncSwitch(
    private val states: StateFlow<SessionState>,
    private val signedIn: suspend () -> Boolean,
    private val schedule: SyncSchedule,
) {
    fun start(scope: CoroutineScope): Job =
        scope.launch {
            if (signedIn()) schedule.startPeriodic()
            var last = states.value
            states.collect { state ->
                when {
                    state == last -> Unit
                    state == SessionState.SIGNED_IN -> schedule.startPeriodic()
                    else -> schedule.stop()
                }
                last = state
            }
        }
}
