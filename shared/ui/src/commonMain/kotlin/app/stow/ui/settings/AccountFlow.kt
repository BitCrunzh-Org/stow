package app.stow.ui.settings

import app.stow.api.AccountDto
import app.stow.client.auth.AccountResult
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Why the account page could not do what was asked (AC-10); each has its own plain Danish sentence. */
enum class AccountProblem { OFFLINE, INVALID_NICKNAME }

/** What the account page shows: the account from the server, once fetched, and the last [problem]. */
data class AccountState(
    val account: AccountDto? = null,
    val problem: AccountProblem? = null,
)

/**
 * The state holder behind the account page (AC-9, AC-10). Wired as
 * `AccountFlow(session::account, session::changeNickname, session::signOut)`. An unauthorized answer shows no
 * problem: the session has already ended and the app shows the sign-in screen (AC-9). Nothing here is logged.
 */
class AccountFlow(
    load: suspend () -> AccountResult,
    changeNickname: suspend (String) -> AccountResult,
    signOut: suspend () -> Unit,
) {
    private val fetch = load
    private val send = changeNickname
    private val end = signOut

    private val mutableState = MutableStateFlow(AccountState())
    val state: StateFlow<AccountState> = mutableState.asStateFlow()

    /** Fetches the email and nickname (AC-10). */
    suspend fun load() = show(fetch())

    /** Changes the nickname (AC-10); when refused or offline the old one stays. */
    suspend fun changeNickname(nickname: String) = show(send(nickname))

    /** Sign out (AC-9). */
    suspend fun signOut() = end()

    private fun show(result: AccountResult) {
        val current = mutableState.value
        mutableState.value =
            when (result) {
                is AccountResult.Ok -> AccountState(account = result.account)
                AccountResult.InvalidNickname -> current.copy(problem = AccountProblem.INVALID_NICKNAME)
                AccountResult.Unavailable -> current.copy(problem = AccountProblem.OFFLINE)
                AccountResult.Unauthorized -> current.copy(problem = null)
            }
    }
}
