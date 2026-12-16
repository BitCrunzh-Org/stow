package app.stow.ui.nav

import app.stow.client.auth.SessionState
import app.stow.client.setup.SetupNeed
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * T-17 app start (AC-2, with AC-11): which screen the app shows at start and
 * after the session or first start changes. A plain function, so `StowApp()`
 * on Android (and iOS, AC-3) only renders what it says; the main screen then
 * opens on `startView(settings)` (T-16).
 *
 * API (plan 003 `shared/ui` `nav`, "root: sign-in -> setup -> main"; names
 * chosen by these tests):
 * - `enum class RootScreen { SIGN_IN, WAITING, SETUP, MAIN }`
 * - `rootScreen(session: SessionState, setup: SetupNeed): RootScreen`
 *
 * Reading of the spec: while signed in but the first pull is not stored yet,
 * the app cannot know whether setup is needed, and AC-11 says setup comes
 * before any other screen, so it shows a quiet WAITING screen, not the plan.
 */
class RootScreenTest {
    @Test
    fun `AC-2 the app starts on the sign-in screen when no session is stored`() {
        assertEquals(RootScreen.SIGN_IN, rootScreen(SessionState.SIGNED_OUT, SetupNeed.WAIT_FOR_PULL))
    }

    @Test
    fun `AC-2 the sign-in screen wins over a stored plan when signed out`() {
        assertEquals(RootScreen.SIGN_IN, rootScreen(SessionState.SIGNED_OUT, SetupNeed.NOT_NEEDED))
        assertEquals(RootScreen.SIGN_IN, rootScreen(SessionState.SIGNED_OUT, SetupNeed.RUN_SETUP))
    }

    @Test
    fun `AC-2 the app starts on the main screen when a session is stored and set up`() {
        assertEquals(RootScreen.MAIN, rootScreen(SessionState.SIGNED_IN, SetupNeed.NOT_NEEDED))
    }

    @Test
    fun `AC-11 a signed-in plan without plan settings shows setup before any other screen`() {
        assertEquals(RootScreen.SETUP, rootScreen(SessionState.SIGNED_IN, SetupNeed.RUN_SETUP))
    }

    @Test
    fun `AC-11 the app waits for the first pull before choosing setup or the plan`() {
        assertEquals(RootScreen.WAITING, rootScreen(SessionState.SIGNED_IN, SetupNeed.WAIT_FOR_PULL))
    }
}
