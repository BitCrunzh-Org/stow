package app.stow.client.auth

import app.stow.api.AccountDto
import app.stow.api.ResultResponse
import app.stow.client.net.ApiResult

// What the server's answers to signing in mean, for the phone ([SessionManager]) and the web app alike.

/** The server's fixed `result` value for a 429 from `POST /auth/link`. */
private const val TOO_MANY_REQUESTS = "too_many_requests"

/** The answer to `POST /auth/link` (AC-5). */
internal fun linkResult(result: ApiResult<Unit>): LinkResult =
    when (result) {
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
 * The answer to `POST /auth/session` (AC-6), with [account] reading the account of a sign-in. Any other 4xx than
 * the ones named here is shown as an expired link, so the user can ask for a new one. A request turned away for
 * its origin has not used the link up (slice 005 AC-5), so that is not called expired.
 */
internal fun <T> redeemResult(
    result: ApiResult<T>,
    account: (T) -> AccountDto,
): RedeemResult =
    when (result) {
        is ApiResult.Ok -> {
            RedeemResult.SignedIn(account(result.value))
        }

        is ApiResult.Rejected -> {
            when (result.code) {
                ResultResponse.NICKNAME_REQUIRED -> RedeemResult.NicknameRequired
                ResultResponse.INVALID_NICKNAME -> RedeemResult.InvalidNickname
                ResultResponse.WRONG_ORIGIN -> RedeemResult.Unavailable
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
