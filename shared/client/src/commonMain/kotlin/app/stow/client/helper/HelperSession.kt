package app.stow.client.helper

import app.stow.api.AccountDto
import app.stow.client.auth.LinkResult
import app.stow.client.auth.RedeemResult
import app.stow.client.auth.linkResult
import app.stow.client.auth.redeemResult
import app.stow.client.net.ApiResult
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** What the web app knows about who is signed in. */
sealed interface HelperState {
    /** The server has not answered yet. */
    data object Checking : HelperState

    data object SignedOut : HelperState

    /** The server cannot be reached, so it is not known whether the cookie still signs in. */
    data object Unreachable : HelperState

    data class SignedIn(
        val account: AccountDto,
    ) : HelperState
}

/**
 * The helper's session in the browser (slice 005 AC-4, AC-5), kept in memory only. The token is in a cookie the
 * page cannot read, so the server is asked who is signed in, and only the server can end the session.
 *
 * An answer to a request sent before the last sign-in or sign-out is about an older cookie and changes nothing.
 */
class HelperSession(
    private val api: HelperApi,
) {
    private val mutableState = MutableStateFlow<HelperState>(HelperState.Checking)
    val state: StateFlow<HelperState> = mutableState.asStateFlow()

    /**
     * Sign-in and sign-out take turns, so the last one asked for is the one that holds. So do the requests for the
     * helper's data ([whileSignedInAs]).
     */
    private val changing = Mutex()

    init {
        api.onUnauthorized { mutableState.value = HelperState.SignedOut }
    }

    /** Asks the server whether the cookie still signs in: when the page opens and when the user tries again. */
    suspend fun restore() {
        mutableState.compareAndSet(HelperState.Unreachable, HelperState.Checking)
        val sentWith = api.cookieNumber
        val result = api.me()
        if (sentWith != api.cookieNumber) return
        when (result) {
            is ApiResult.Ok -> {
                mutableState.value = HelperState.SignedIn(result.value)
            }

            ApiResult.Unauthorized -> {
                // The api has already told onUnauthorized.
            }

            is ApiResult.Rejected, ApiResult.TooLarge, ApiResult.NetworkError, ApiResult.ServerError -> {
                mutableState.compareAndSet(HelperState.Checking, HelperState.Unreachable)
            }
        }
    }

    /**
     * Runs [request] for the helper's data while [account] is signed in, and never at the same time as a sign-in or
     * sign-out: one waits for the other. The server sets the cookie again with each answer, so a slow answer could
     * otherwise put an old cookie back. Returns null, without asking, when [account] is no longer signed in.
     */
    internal suspend fun <T : Any> whileSignedInAs(
        account: AccountDto,
        request: suspend () -> T,
    ): T? = changing.withLock { if (state.value == HelperState.SignedIn(account)) request() else null }

    /** Asks for a link that opens the web app. The answer never tells whether the address has an account. */
    suspend fun requestLink(email: String): LinkResult = linkResult(api.requestLink(email))

    /** Signs in with the link [token], and the [nickname] when the server asked for one. */
    suspend fun redeem(
        token: String,
        nickname: String? = null,
    ): RedeemResult =
        changing.withLock {
            val result = api.redeem(token, nickname)
            if (result is ApiResult.Ok) mutableState.value = HelperState.SignedIn(result.value.account)
            redeemResult(result) { it.account }
        }

    /**
     * Ends the session; returns whether it has ended. Only the server can remove the cookie, so without its answer
     * the helper is still signed in.
     */
    suspend fun signOut(): Boolean =
        changing.withLock {
            val ended = api.signOut() is ApiResult.Ok
            if (ended) mutableState.value = HelperState.SignedOut
            ended
        }
}
