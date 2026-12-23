package app.stow.client.auth

import app.stow.api.Routes
import io.ktor.http.parseUrl

/** The server writes 43 base64url characters; anything much shorter is ordinary text, not a token. */
private const val MIN_BARE_TOKEN_LENGTH = 32

private val BARE_TOKEN = Regex("[A-Za-z0-9_-]+")

/** [text] is a sign-in token by itself, not a link. */
internal fun isBareToken(text: String): Boolean = text.length >= MIN_BARE_TOKEN_LENGTH && BARE_TOKEN.matches(text)

/**
 * Reads the sign-in token from text the user pasted (AC-6) or a link the
 * phone opened (AC-7) (plan 003 `auth/SignInLink.kt`).
 *
 * A link counts when its path ends in `/sign-in` and it has a non-empty
 * `token` query parameter. The host is not checked here: which hosts may
 * open the app is the platform link configuration's job (universal links,
 * App Links), and a pasted link is only ever sent to the configured server.
 * A bare token is a run of base64url characters at least
 * [MIN_BARE_TOKEN_LENGTH] long. The token is never logged.
 */
object SignInLink {
    /** The token in [text], or null when it holds neither a sign-in link with a token nor a bare token. */
    fun token(text: String): String? {
        val trimmed = text.trim()
        return if (isBareToken(trimmed)) trimmed else linkToken(trimmed)
    }

    private fun linkToken(text: String): String? =
        parseUrl(text)
            ?.takeIf { it.encodedPath.endsWith(Routes.SIGN_IN) }
            ?.parameters
            ?.get("token")
            ?.takeIf { it.isNotBlank() }
}
