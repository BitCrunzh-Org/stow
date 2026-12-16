package app.stow.ui

import app.stow.client.auth.SignInLink
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Sign-in links the phone opened (AC-7), held until [StowApp] hands the
 * token to `SessionManager.redeem`. One per app (Koin `single`). The token is
 * never logged.
 */
class OpenedLinks {
    private val pending = MutableStateFlow<String?>(null)

    /** The token of the last opened sign-in link not redeemed yet. */
    val token: StateFlow<String?> = pending.asStateFlow()

    /** Keeps the token of [url] when it is a sign-in link (see [SignInLink]); returns whether it was one. */
    fun open(url: String): Boolean {
        val token = SignInLink.token(url) ?: return false
        pending.value = token
        return true
    }

    /** [token] has been handed to the session; a newer link opened meanwhile stays. */
    fun taken(token: String) {
        pending.compareAndSet(token, null)
    }
}
