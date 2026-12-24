package app.stow.client.helpers

import app.stow.api.ResultResponse
import app.stow.api.helper.HelperPlan
import app.stow.api.helper.PausedResponse
import app.stow.client.auth.SessionManager
import app.stow.client.net.ApiResult
import app.stow.client.net.StowApi
import app.stow.client.net.readBody
import io.ktor.client.statement.HttpResponse
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.LocalDate

/** What the user is shown of what their helper sees (slice 005 AC-12). */
sealed interface SeenByHelperState {
    /** No answer yet, or the page is not open. */
    data object Asking : SeenByHelperState

    /** The last request got no usable answer. */
    data object NoContact : SeenByHelperState

    /** The helper is paused and sees nothing (AC-15). */
    data class Paused(
        val until: LocalDate,
    ) : SeenByHelperState

    /** There is no helper any more, or one who still waits. */
    data object NotConnected : SeenByHelperState

    /** The same answer from the server as the helper gets. */
    data class Shown(
        val plan: HelperPlan,
    ) : SeenByHelperState
}

/**
 * What the helper sees of the plan, for the user to look at (slice 005 AC-12). It is held in memory only, while the
 * page is open, and used from one thread. Requests take turns, and each goes out in the name of the account it was
 * asked for in, or not at all (AC-45).
 */
class SeenByHelper internal constructor(
    private val api: StowApi,
    private val sessions: SessionManager,
) {
    private val mutableState = MutableStateFlow<SeenByHelperState>(SeenByHelperState.Asking)
    val state: StateFlow<SeenByHelperState> = mutableState.asStateFlow()

    private val turn = Mutex()
    private var shownFor = sessions.sessionNumber.value

    /** Goes up when the page closes, so that an answer to what was asked before that is not shown. */
    private var closings = 0

    /**
     * Asks the server: each time the page comes into view, and to try again. What is there stays until the answer,
     * and goes also when none comes, as an old plan is not what the helper sees now.
     */
    suspend fun open() {
        val session = session()
        val opening = closings
        val isWanted = { session == session() && opening == closings }
        turn.withLock {
            if (!isWanted()) return
            val result = sessions.bind(api, session)?.helperPreview()
            if (isWanted()) result?.asState()?.let { mutableState.value = it }
        }
    }

    /** Drops what is held, when the page closes. */
    fun close() {
        closings++
        mutableState.value = SeenByHelperState.Asking
    }

    internal suspend fun followSession() {
        sessions.sessionNumber.collect { session() }
    }

    /** The number of the session now. What was held for another one is dropped first. */
    private fun session(): Long {
        val number = sessions.sessionNumber.value
        if (number != shownFor) {
            shownFor = number
            mutableState.value = SeenByHelperState.Asking
        }
        return number
    }
}

/** Null after a 401: the api has told the session, whose end clears what is held. */
private fun ApiResult<SeenByHelperState>.asState(): SeenByHelperState? =
    when (this) {
        is ApiResult.Ok -> {
            value
        }

        is ApiResult.Rejected -> {
            if (code == ResultResponse.NOT_CONNECTED) SeenByHelperState.NotConnected else SeenByHelperState.NoContact
        }

        ApiResult.Unauthorized -> {
            null
        }

        ApiResult.TooLarge, ApiResult.NetworkError, ApiResult.ServerError -> {
            SeenByHelperState.NoContact
        }
    }

internal suspend fun readPreview(response: HttpResponse): ApiResult<SeenByHelperState> {
    val plan = readBody(response, HelperPlan.serializer()) ?: return ApiResult.ServerError
    return ApiResult.Ok(SeenByHelperState.Shown(plan))
}

/** The refusal during a pause, which alone has a day beside its code; null for any other answer. */
internal suspend fun readPausedPreview(response: HttpResponse): ApiResult<SeenByHelperState>? {
    if (response.status != HttpStatusCode.Conflict) return null
    val paused = readBody(response, PausedResponse.serializer())?.takeIf { it.result == PausedResponse.PAUSED }
    return paused?.let { ApiResult.Ok(SeenByHelperState.Paused(it.until)) }
}
