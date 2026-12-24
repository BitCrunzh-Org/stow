package app.stow.client.helpers

import app.stow.client.auth.SessionManager
import app.stow.client.net.ApiResult
import app.stow.client.net.StowApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** What is known of a [PagedList]. */
data class PagedListState<T>(
    /** Newest first; null before the first answer. */
    val entries: List<T>? = null,
    /** Whether the server has older ones. */
    val hasMore: Boolean = false,
    /** The last request got no usable answer. */
    val noContact: Boolean = false,
)

/** One page as the server gives it; [next] is what to ask for the page after it with, null on the last. */
internal class Page<T>(
    val entries: List<T>,
    val next: Long?,
)

/**
 * A list the server gives a page at a time, newest first (slice 005 AC-40). It is held in memory only, for one
 * session, and used from one thread. Requests take turns, so none is left out or there twice, and each goes out in
 * the name of the account it was asked for in, or not at all (AC-45).
 */
class PagedList<T> internal constructor(
    private val api: StowApi,
    private val sessions: SessionManager,
    private val ask: suspend StowApi.(before: Long?) -> ApiResult<Page<T>>,
) {
    private val mutableState = MutableStateFlow(PagedListState<T>())
    val state: StateFlow<PagedListState<T>> = mutableState.asStateFlow()

    private val turn = Mutex()
    private var shownFor = sessions.sessionNumber.value
    private var next: Long? = null

    /** The session in which the next page has been asked for and has not come yet. */
    private var adding: Long? = null

    /** Asks for the newest, which take the place of all that is there: when the list is opened, and to try again. */
    suspend fun open() {
        val session = session()
        turn.withLock { if (session == session()) load(session, before = null) }
    }

    /** Adds the next page, if there is one. A double tap adds one. */
    suspend fun more() {
        val session = session()
        if (adding == session) return
        adding = session
        try {
            turn.withLock { if (session == session()) next?.let { load(session, before = it) } }
        } finally {
            if (adding == session) adding = null
        }
    }

    internal suspend fun followSession() {
        sessions.sessionNumber.collect { session() }
    }

    /** The number of the session now. What was held for another one is dropped first. */
    private fun session(): Long {
        val number = sessions.sessionNumber.value
        if (number != shownFor) {
            shownFor = number
            next = null
            mutableState.value = PagedListState()
        }
        return number
    }

    private suspend fun load(
        session: Long,
        before: Long?,
    ) {
        val result = sessions.bind(api, session)?.ask(before)
        if (session != session()) return
        when (result) {
            is ApiResult.Ok -> {
                val newer = if (before == null) emptyList() else state.value.entries.orEmpty()
                next = result.value.next
                mutableState.value = PagedListState(newer + result.value.entries, hasMore = next != null)
            }

            // The api has told the session, whose end clears the list.
            null, ApiResult.Unauthorized -> {}

            is ApiResult.Rejected, ApiResult.TooLarge, ApiResult.NetworkError, ApiResult.ServerError -> {
                mutableState.value = state.value.copy(noContact = true)
            }
        }
    }
}

internal fun <T, R> ApiResult<T>.map(change: (T) -> R): ApiResult<R> =
    when (this) {
        is ApiResult.Ok -> ApiResult.Ok(change(value))
        is ApiResult.Rejected -> this
        ApiResult.Unauthorized -> ApiResult.Unauthorized
        ApiResult.TooLarge -> ApiResult.TooLarge
        ApiResult.NetworkError -> ApiResult.NetworkError
        ApiResult.ServerError -> ApiResult.ServerError
    }
