package app.stow.ui

import app.stow.client.auth.SignInLink
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Sign-in links the phone opened (AC-7), held until [StowApp] hands the
 * token to `SessionManager.redeem`. One per app (Koin `single`). The token is
 * never logged. The web app holds the link in its address here too, read with
 * its own [readToken] (slice 005 AC-4).
 */
class OpenedLinks(
    private val readToken: (String) -> String? = SignInLink::token,
) {
    private val pending = MutableStateFlow<String?>(null)

    /** The token of the last opened sign-in link not redeemed yet. */
    val token: StateFlow<String?> = pending.asStateFlow()

    /** Keeps the token of [url] when it is a sign-in link (see [readToken]); returns whether it was one. */
    fun open(url: String): Boolean {
        val token = readToken(url) ?: return false
        pending.value = token
        return true
    }

    /** [token] has been handed to the session; a newer link opened meanwhile stays. */
    fun taken(token: String) {
        pending.compareAndSet(token, null)
    }
}
