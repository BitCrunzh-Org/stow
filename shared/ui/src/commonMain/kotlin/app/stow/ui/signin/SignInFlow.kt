package app.stow.ui.signin

import app.stow.client.auth.LinkResult
import app.stow.client.auth.Nicknames
import app.stow.client.auth.RedeemResult
import app.stow.client.auth.SignInLink
import app.stow.ui.OpenedLinks
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex

/** Which sign-in screen is shown (AC-5, AC-6). */
enum class SignInStep { EMAIL, CHECK_MAIL, NICKNAME, LINK_EXPIRED }

/** What went wrong on the current step; each has its own plain Danish sentence. */
enum class SignInProblem { INVALID_ADDRESS, TOO_MANY_TRIES, TRY_LATER, NOT_A_LINK, INVALID_NICKNAME }

/**
 * What the sign-in screens show. It holds neither the address nor the
 * token, so nothing shown can tell whether an address has an account (AC-5).
 */
data class SignInState(
    val step: SignInStep = SignInStep.EMAIL,
    val problem: SignInProblem? = null,
    val signedIn: Boolean = false,
)

/**
 * The state holder behind the sign-in screens (plan 003 `signin`; AC-5,
 * AC-6, AC-7). [readToken] finds the token in pasted text: the phone's links
 * or the web app's (slice 005 AC-4).
 *
 * The token of the link being redeemed is kept here only until the server
 * has answered, so a nickname can be sent with the same token. Neither the
 * address nor the token is ever logged.
 */
class SignInFlow(
    private val requestLink: suspend (String) -> LinkResult,
    private val redeem: suspend (String, String?) -> RedeemResult,
    private val isSignedIn: () -> Boolean,
    private val readToken: (String) -> String? = SignInLink::token,
) {
    private val mutableState = MutableStateFlow(SignInState())
    val state: StateFlow<SignInState> = mutableState.asStateFlow()

    /** The token waiting for a nickname (or for a retry after no answer). */
    private var pendingToken: String? = null

    /** Held while a tapped request waits for the server; a second tap meanwhile is dropped, not queued. */
    private val inFlight = Mutex()

    /**
     * Asks for a sign-in link to [email] (AC-5); a blank address is not sent.
     * Dropped while an earlier tap still waits for the server.
     */
    suspend fun sendLink(email: String) {
        val address = email.trim()
        if (address.isEmpty()) {
            showProblem(SignInProblem.INVALID_ADDRESS)
            return
        }
        inFlight.unlessBusy {
            mutableState.value =
                when (requestLink(address)) {
                    LinkResult.SENT -> SignInState(step = SignInStep.CHECK_MAIL)
                    LinkResult.INVALID_ADDRESS -> SignInState(problem = SignInProblem.INVALID_ADDRESS)
                    LinkResult.TOO_MANY_TRIES -> SignInState(problem = SignInProblem.TOO_MANY_TRIES)
                    LinkResult.TRY_LATER -> SignInState(problem = SignInProblem.TRY_LATER)
                }
        }
    }

    /** Goes to the paste field without asking for a new mail (AC-6). */
    fun haveLink() {
        mutableState.value = SignInState(step = SignInStep.CHECK_MAIL)
    }

    /**
     * Redeems a pasted sign-in link or bare token (AC-6); other text is not sent.
     * Dropped while an earlier tap still waits for the server.
     */
    suspend fun paste(text: String) {
        val token = readToken(text)
        if (token == null) {
            showProblem(SignInProblem.NOT_A_LINK)
            return
        }
        inFlight.unlessBusy { show(redeemToken(token, nickname = null)) }
    }

    /** Sends [nickname] with the same token again (AC-6); one the server would refuse ([Nicknames]) is not sent. */
    suspend fun sendNickname(nickname: String) {
        val name = Nicknames.normalise(nickname)
        if (name == null) {
            showProblem(SignInProblem.INVALID_NICKNAME)
            return
        }
        val token = pendingToken
        if (token == null) {
            // Nothing to send the nickname with: back to the paste field.
            haveLink()
            return
        }
        show(redeemToken(token, name))
    }

    /** "Send a new link": back to the email step (AC-6). */
    fun askForNewLink() {
        pendingToken = null
        mutableState.value = SignInState(step = SignInStep.EMAIL)
    }

    /**
     * Redeems the token of a link the phone opened (AC-7) and hands it back
     * with [OpenedLinks.taken]. While already signed in, an answer other than
     * a sign-in changes nothing: the phone re-delivers the old, used link
     * when the app is reopened from recents.
     */
    suspend fun redeemOpened(links: OpenedLinks) {
        val token = links.token.value ?: return
        val result = redeemToken(token, nickname = null)
        if (result is RedeemResult.SignedIn || !isSignedIn()) show(result)
        links.taken(token)
    }

    private suspend fun redeemToken(
        token: String,
        nickname: String?,
    ): RedeemResult {
        pendingToken = token
        val result = redeem(token, nickname)
        if (result is RedeemResult.SignedIn || result is RedeemResult.LinkExpired) pendingToken = null
        return result
    }

    private fun show(result: RedeemResult) {
        val current = mutableState.value
        mutableState.value =
            when (result) {
                is RedeemResult.SignedIn -> current.copy(problem = null, signedIn = true)
                RedeemResult.NicknameRequired -> SignInState(step = SignInStep.NICKNAME)
                RedeemResult.InvalidNickname -> SignInState(SignInStep.NICKNAME, SignInProblem.INVALID_NICKNAME)
                RedeemResult.LinkExpired -> SignInState(step = SignInStep.LINK_EXPIRED)
                RedeemResult.Unavailable -> current.copy(problem = SignInProblem.TRY_LATER)
            }
    }

    private fun showProblem(problem: SignInProblem) {
        mutableState.value = mutableState.value.copy(problem = problem)
    }
}

/** Runs [request] holding this lock, or drops it (not queued) while the lock is already held. */
private inline fun Mutex.unlessBusy(request: () -> Unit) {
    if (!tryLock()) return
    try {
        request()
    } finally {
        unlock()
    }
}
