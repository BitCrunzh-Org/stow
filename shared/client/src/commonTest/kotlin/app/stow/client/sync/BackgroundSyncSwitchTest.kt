package app.stow.client.sync

import app.stow.client.auth.SessionState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * T-14 turning the periodic background sync on and off with the session (spec 004 AC-21; ADR-0015).
 *
 * API (names chosen by these tests), in `app.stow.client.sync`:
 * - `interface SyncSchedule { fun startPeriodic(); fun stop(); fun requestSoon() }`: the Android app backs it
 *   with WorkManager (unique periodic work kept with `KEEP`, a network constraint, [BACKGROUND_SYNC_INTERVAL];
 *   `requestSoon` a one-time network-constrained job; `stop` cancels both).
 * - `class BackgroundSyncSwitch(states: StateFlow<SessionState>, signedIn: suspend () -> Boolean,
 *   schedule: SyncSchedule)` with `fun start(scope: CoroutineScope): Job`; the app starts it in
 *   `StowApplication.onCreate`, with `SessionManager.state` and "a session token is stored".
 *
 * Readings chosen:
 * - At app start the periodic sync is started when a session token is stored, before (and without) the UI
 *   restoring the session: a process woken by the periodic job itself has no UI, so its session state stays
 *   SIGNED_OUT, and that must never stop the job.
 * - It is stopped only when the session goes from signed in to signed out (sign-out, or a 401 that ends the
 *   session), and started again on the next sign-in.
 */
class BackgroundSyncSwitchTest {
    /** WorkManager stand-in: whether the periodic job is scheduled, and the one-time jobs asked for. */
    private class FakeSyncSchedule(
        var periodic: Boolean = false,
    ) : SyncSchedule {
        var soonRequests = 0

        override fun startPeriodic() {
            periodic = true
        }

        override fun stop() {
            periodic = false
        }

        override fun requestSoon() {
            soonRequests++
        }
    }

    @Test
    fun `AC-21 the periodic sync starts at app start when a session is stored`() =
        runTest {
            val states = MutableStateFlow(SessionState.SIGNED_OUT)
            val schedule = FakeSyncSchedule()

            BackgroundSyncSwitch(states, signedIn = { true }, schedule = schedule).start(backgroundScope)
            testScheduler.runCurrent()

            assertTrue(schedule.periodic)
        }

    @Test
    fun `AC-21 a process woken by the background sync without the UI does not stop the periodic sync`() =
        runTest {
            val states = MutableStateFlow(SessionState.SIGNED_OUT)
            val schedule = FakeSyncSchedule(periodic = true)

            BackgroundSyncSwitch(states, signedIn = { true }, schedule = schedule).start(backgroundScope)
            testScheduler.runCurrent()

            assertTrue(schedule.periodic, "the session state was never restored; the stored session still counts")
        }

    @Test
    fun `AC-21 the periodic sync does not start at app start without a session`() =
        runTest {
            val states = MutableStateFlow(SessionState.SIGNED_OUT)
            val schedule = FakeSyncSchedule()

            BackgroundSyncSwitch(states, signedIn = { false }, schedule = schedule).start(backgroundScope)
            testScheduler.runCurrent()

            assertFalse(schedule.periodic)
        }

    @Test
    fun `AC-21 signing in starts the periodic sync`() =
        runTest {
            val states = MutableStateFlow(SessionState.SIGNED_OUT)
            var token: String? = null
            val schedule = FakeSyncSchedule()
            BackgroundSyncSwitch(states, signedIn = { token != null }, schedule = schedule).start(backgroundScope)
            testScheduler.runCurrent()

            token = "session"
            states.value = SessionState.SIGNED_IN
            testScheduler.runCurrent()

            assertTrue(schedule.periodic)
        }

    @Test
    fun `AC-21 signing out stops the periodic sync`() =
        runTest {
            val states = MutableStateFlow(SessionState.SIGNED_OUT)
            var token: String? = "session"
            val schedule = FakeSyncSchedule()
            BackgroundSyncSwitch(states, signedIn = { token != null }, schedule = schedule).start(backgroundScope)
            states.value = SessionState.SIGNED_IN
            testScheduler.runCurrent()

            token = null
            states.value = SessionState.SIGNED_OUT
            testScheduler.runCurrent()

            assertFalse(schedule.periodic)
        }

    @Test
    fun `AC-21 signing in again after a sign-out starts the periodic sync again`() =
        runTest {
            val states = MutableStateFlow(SessionState.SIGNED_OUT)
            var token: String? = "session"
            val schedule = FakeSyncSchedule()
            BackgroundSyncSwitch(states, signedIn = { token != null }, schedule = schedule).start(backgroundScope)
            states.value = SessionState.SIGNED_IN
            testScheduler.runCurrent()
            token = null
            states.value = SessionState.SIGNED_OUT
            testScheduler.runCurrent()

            token = "new session"
            states.value = SessionState.SIGNED_IN
            testScheduler.runCurrent()

            assertTrue(schedule.periodic)
        }
}
