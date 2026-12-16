package app.stow.ui.settings

import app.stow.api.AccountDto
import app.stow.client.auth.AccountResult
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * T-28 part 2 the account page's state (spec 003 AC-10, AC-9 sign out, AC-41 "the account and Sign out").
 *
 * API (plan 003 `shared/ui` `settings`; names chosen by these tests), package `app.stow.ui.settings`:
 * - `class AccountFlow(load: suspend () -> AccountResult, changeNickname: suspend (String) -> AccountResult,
 *    signOut: suspend () -> Unit)` with `val state: StateFlow<AccountState>`, `suspend fun load()`,
 *   `suspend fun changeNickname(nickname: String)` and `suspend fun signOut()`; the app passes
 *   `SessionManager::account`, `SessionManager::changeNickname` and `SessionManager::signOut`
 * - `data class AccountState(val account: AccountDto? = null, val problem: AccountProblem? = null)`
 * - `enum class AccountProblem { OFFLINE, INVALID_NICKNAME }`
 *
 * `AccountResult.Unauthorized` shows no problem: the session manager has already ended the session and the app
 * shows the sign-in screen (AC-9).
 */
class AccountFlowTest {
    private val kim = AccountDto(email = "kim@example.org", nickname = "Kim")
    private val sent = mutableListOf<String>()
    private var signOuts = 0

    private fun flow(
        load: AccountResult = AccountResult.Ok(kim),
        change: (String) -> AccountResult = { AccountResult.Ok(kim.copy(nickname = it)) },
    ): AccountFlow {
        val changeNickname: suspend (String) -> AccountResult = { nickname ->
            sent += nickname
            change(nickname)
        }
        return AccountFlow(load = { load }, changeNickname = changeNickname, signOut = { signOuts++ })
    }

    @Test
    fun `AC-10 shows the email and nickname from the server`() =
        runBlocking<Unit> {
            val flow = flow()

            flow.load()

            assertEquals(AccountState(account = kim), flow.state.value)
        }

    @Test
    fun `AC-10 says the account needs network when it cannot be fetched`() =
        runBlocking<Unit> {
            val flow = flow(load = AccountResult.Unavailable)

            flow.load()

            assertEquals(AccountState(account = null, problem = AccountProblem.OFFLINE), flow.state.value)
        }

    @Test
    fun `AC-10 shows the new nickname after a change`() =
        runBlocking<Unit> {
            val flow = flow()
            flow.load()

            flow.changeNickname("Kim B")

            assertEquals(listOf("Kim B"), sent)
            assertEquals(AccountState(account = kim.copy(nickname = "Kim B")), flow.state.value)
        }

    @Test
    fun `AC-10 says the nickname is not allowed and keeps the old one when it is refused`() =
        runBlocking<Unit> {
            val flow = flow(change = { AccountResult.InvalidNickname })
            flow.load()

            flow.changeNickname("")

            assertEquals(AccountState(account = kim, problem = AccountProblem.INVALID_NICKNAME), flow.state.value)
        }

    @Test
    fun `AC-10 says a nickname change needs network when offline and keeps the old one`() =
        runBlocking<Unit> {
            val flow = flow(change = { AccountResult.Unavailable })
            flow.load()

            flow.changeNickname("Kim B")

            assertEquals(AccountState(account = kim, problem = AccountProblem.OFFLINE), flow.state.value)
        }

    @Test
    fun `AC-10 a good change after a problem clears the problem`() =
        runBlocking<Unit> {
            var answer: AccountResult = AccountResult.Unavailable
            val flow = flow(change = { answer })
            flow.load()
            flow.changeNickname("Kim B")
            answer = AccountResult.Ok(kim.copy(nickname = "Kim B"))

            flow.changeNickname("Kim B")

            assertEquals(AccountState(account = kim.copy(nickname = "Kim B")), flow.state.value)
        }

    @Test
    fun `AC-9 sign out in settings ends the session`() =
        runBlocking<Unit> {
            val flow = flow()

            flow.signOut()

            assertEquals(1, signOuts)
        }
}
