package app.stow.client.net

/**
 * The typed answer of one [StowApi] call (plan 003 `net/StowApi.kt`). The
 * client never throws for an answer or a missing answer; only cancellation
 * passes through.
 */
sealed interface ApiResult<out T> {
    /** A 2xx answer, with its body read where the route has one. */
    data class Ok<T>(
        val value: T,
    ) : ApiResult<T>

    /**
     * A 4xx answer other than 401 and 413, with the server's fixed `result`
     * value kept as text, or [UNREADABLE] when the body had none.
     */
    data class Rejected(
        val code: String,
    ) : ApiResult<Nothing> {
        companion object {
            /** The 4xx answer had no readable `result` value, for example a proxy page. */
            const val UNREADABLE = "unreadable"
        }
    }

    /** A 401, or no session token stored for a call that needs one. */
    data object Unauthorized : ApiResult<Nothing>

    /** A 413: the batch is too large and should be split. */
    data object TooLarge : ApiResult<Nothing>

    /** No answer: the connection failed or timed out. */
    data object NetworkError : ApiResult<Nothing>

    /** A 5xx, an unexpected status, or a 2xx body that could not be read. */
    data object ServerError : ApiResult<Nothing>
}
