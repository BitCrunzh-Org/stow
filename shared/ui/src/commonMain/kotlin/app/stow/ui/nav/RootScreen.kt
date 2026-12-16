package app.stow.ui.nav

import app.stow.client.auth.SessionState
import app.stow.client.setup.SetupNeed

/** The screen the app shows at its root (plan 003 `nav`: sign-in -> setup -> main). */
enum class RootScreen { SIGN_IN, WAITING, SETUP, MAIN }

/**
 * Which root screen to show (AC-2, AC-11): sign-in while signed out; once
 * signed in, a quiet waiting screen until the first pull is stored, then
 * setup when the plan has no settings yet, else the main screen.
 */
fun rootScreen(
    session: SessionState,
    setup: SetupNeed,
): RootScreen =
    when (session) {
        SessionState.SIGNED_OUT -> {
            RootScreen.SIGN_IN
        }

        SessionState.SIGNED_IN -> {
            when (setup) {
                SetupNeed.WAIT_FOR_PULL -> RootScreen.WAITING
                SetupNeed.RUN_SETUP -> RootScreen.SETUP
                SetupNeed.NOT_NEEDED -> RootScreen.MAIN
            }
        }
    }
