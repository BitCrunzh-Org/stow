package app.stow.client.helper

import app.stow.api.Routes
import app.stow.client.auth.SignInLink
import app.stow.client.auth.isBareToken
import io.ktor.http.parseQueryString
import io.ktor.http.parseUrl

/**
 * Reads the token from a web sign-in link, `<server>/helper#token=…` (slice 005 AC-4), or a bare token, as
 * [SignInLink] does for the phone's links. After `#` the token is not sent to any server. It is never logged.
 */
object HelperLink {
    /** The token in [text], or null when it holds neither a web sign-in link with a token nor a bare token. */
    fun token(text: String): String? {
        val trimmed = text.trim()
        return if (isBareToken(trimmed)) trimmed else linkToken(trimmed)
    }

    private fun linkToken(text: String): String? =
        parseUrl(text)
            ?.takeIf { it.encodedPath.removeSuffix("/").endsWith(Routes.HELPER) }
            ?.let { parseQueryString(it.encodedFragment)["token"] }
            ?.takeIf { it.isNotBlank() }
}
