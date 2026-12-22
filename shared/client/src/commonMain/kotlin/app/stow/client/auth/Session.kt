package app.stow.client.auth

import app.stow.api.AccountDto
import app.stow.api.ResultResponse
import app.stow.api.SessionResponse
import app.stow.client.net.ApiResult
import app.stow.client.net.StowApi
import app.stow.client.store.LocalStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Whether the app shows the sign-in screen ([SIGNED_OUT]) or the plan ([SIGNED_IN]). */
enum class SessionState { SIGNED_OUT, SIGNED_IN }

/** The answer to asking for a sign-in link (AC-5); a key for the Danish text. */
enum class LinkResult { SENT, INVALID_ADDRESS, TOO_MANY_TRIES, TRY_LATER }

/** The answer to signing in with a link token (AC-6); keys for the Danish texts. */
sealed interface RedeemResult {
    data class SignedIn(
        val account: AccountDto,
    ) : RedeemResult

    /** A new account: ask for a nickname and send the same token again with it. */
    data object NicknameRequired : RedeemResult

    /** The server refused the nickname: ask again. */
    data object InvalidNickname : RedeemResult

    /** The link has expired or been used: offer to send a new one. */
    data object LinkExpired : RedeemResult

    /** No answer or a server failure: try again later. */
    data object Unavailable : RedeemResult
}

/** The answer to reading or changing the account (AC-10). */
sealed interface AccountResult {
    data class Ok(
        val account: AccountDto,
    ) : AccountResult

    data object InvalidNickname : AccountResult

    /** The session ended; the app shows the sign-in screen (AC-9). */
    data object Unauthorized : AccountResult

    data object Unavailable : AccountResult
}

/** The server's fixed `result` value for a 429 from `POST /auth/link`. */
private const val TOO_MANY_REQUESTS = "too_many_requests"

/**
 * The session (plan 003 `auth/Session.kt`; AC-5, AC-6, AC-9, AC-10).
 *
 * - A 401 ([onUnauthorized]) shows the sign-in screen and clears the dead
 *   token, but keeps the local plan, the queue and the notices.
 * - A sign-in for the account in [LocalStore.syncState] carries on; for any
 *   other account (or none stored) the store is wiped and the new email
 *   stored before the token is kept and the state says signed in.
 * - Sign out tries `POST /auth/sign-out` and then deletes the token and the
 *   whole store whatever the answer, so it also works offline.
 * - A 401 on any `/api` call made through [api], by whoever made it, ends the session the same way, but
 *   only when it answers a request sent with the token stored now: a late 401 for an older session is
 *   ignored (review note on PR 124). Changes to the stored token take turns under one lock, so the check
 *   and the clear cannot be split by a new sign-in.
 * - A nickname change is checked against the server's rule ([Nicknames]) before it is sent.
 *
 * Tokens, emails and nicknames are never logged.
 */
class SessionManager(
    private val api: StowApi,
    private val tokens: TokenStore,
    private val store: LocalStore,
) {
    private val mutableState = MutableStateFlow(SessionState.SIGNED_OUT)
    val state: StateFlow<SessionState> = mutableState.asStateFlow()

    private val guard = TokenGuard(tokens, mutableState)

    init {
        api.onUnauthorized(guard::signOutIfStored)
    }

    /** Reads the token store at app start: signed in when a session token is stored (AC-2, AC-9). */
    suspend fun restore(): SessionState {
        val restored = if (tokens.get() != null) SessionState.SIGNED_IN else SessionState.SIGNED_OUT
        mutableState.value = restored
        return restored
    }

    /** `POST /auth/link` (AC-5). The answer never tells whether the address has an account. */
    suspend fun requestLink(email: String): LinkResult =
        when (val result = api.requestLink(email)) {
            is ApiResult.Ok -> {
                LinkResult.SENT
            }

            is ApiResult.Rejected -> {
                if (result.code == TOO_MANY_REQUESTS) LinkResult.TOO_MANY_TRIES else LinkResult.INVALID_ADDRESS
            }

            ApiResult.TooLarge -> {
                LinkResult.INVALID_ADDRESS
            }

            ApiResult.Unauthorized, ApiResult.NetworkError, ApiResult.ServerError -> {
                LinkResult.TRY_LATER
            }
        }

    /**
     * `POST /auth/session` (AC-6) with the link [token], and the [nickname]
     * when the server asked for one. Any other 4xx than the nickname answers
     * is shown as an expired link, so the user can ask for a new one.
     */
    suspend fun redeem(
        token: String,
        nickname: String? = null,
    ): RedeemResult =
        when (val result = api.redeem(token, nickname)) {
            is ApiResult.Ok -> {
                signedIn(result.value)
                RedeemResult.SignedIn(result.value.account)
            }

            is ApiResult.Rejected -> {
                when (result.code) {
                    ResultResponse.NICKNAME_REQUIRED -> RedeemResult.NicknameRequired
                    ResultResponse.INVALID_NICKNAME -> RedeemResult.InvalidNickname
                    else -> RedeemResult.LinkExpired
                }
            }

            ApiResult.Unauthorized, ApiResult.TooLarge -> {
                RedeemResult.LinkExpired
            }

            ApiResult.NetworkError, ApiResult.ServerError -> {
                RedeemResult.Unavailable
            }
        }

    /** The server answered 401 to an `/api` call (AC-9): sign-in screen; the plan and the queue stay. */
    suspend fun onUnauthorized() = guard.signOut()

    /** Sign out (AC-9): tells the server when it can, then deletes the token and everything stored. */
    suspend fun signOut() {
        if (tokens.get() != null) api.signOut()
        guard.signOut()
        store.wipe()
    }

    /** `GET /api/me` (AC-10). */
    suspend fun account(): AccountResult = accountResult(api.me())

    /** `PATCH /api/me` (AC-10) with the trimmed [nickname]; one the server would refuse is not sent. */
    suspend fun changeNickname(nickname: String): AccountResult {
        val name = Nicknames.normalise(nickname) ?: return AccountResult.InvalidNickname
        return accountResult(api.changeNickname(name))
    }

    private suspend fun accountResult(result: ApiResult<AccountDto>): AccountResult =
        when (result) {
            is ApiResult.Ok -> {
                AccountResult.Ok(result.value)
            }

            is ApiResult.Rejected -> {
                if (result.code == ResultResponse.INVALID_NICKNAME) {
                    AccountResult.InvalidNickname
                } else {
                    AccountResult.Unavailable
                }
            }

            ApiResult.Unauthorized -> {
                // The api has already told onUnauthorized (AC-9).
                AccountResult.Unauthorized
            }

            ApiResult.TooLarge, ApiResult.NetworkError, ApiResult.ServerError -> {
                AccountResult.Unavailable
            }
        }

    private suspend fun signedIn(session: SessionResponse) {
        val email = session.account.email
        if (store.syncState().accountEmail != email) {
            // Another account's plan must be gone before anything is shown (AC-9).
            store.wipe()
            store.setAccountEmail(email)
        }
        guard.signIn(session.token)
    }
}

/**
 * Changes the stored token and the session state together, one change at a time, so a late 401 can compare
 * the token it was sent with and clear it without a new sign-in slipping in between (review note on PR 124).
 * Tokens are never logged.
 */
private class TokenGuard(
    private val tokens: TokenStore,
    private val state: MutableStateFlow<SessionState>,
) {
    private val lock = Mutex()

    suspend fun signIn(token: String) =
        lock.withLock {
            tokens.set(token)
            state.value = SessionState.SIGNED_IN
        }

    suspend fun signOut() = lock.withLock { clear() }

    /**
     * A 401 for a request sent with [sentWith] (AC-9): ends the session only while that is still the stored
     * token. A late answer to a request made before the user signed in again leaves the new session alone.
     */
    suspend fun signOutIfStored(sentWith: String?) =
        lock.withLock {
            if (tokens.get() == sentWith) clear()
        }

    private suspend fun clear() {
        tokens.clear()
        state.value = SessionState.SIGNED_OUT
    }
}
