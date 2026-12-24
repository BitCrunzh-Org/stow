package app.stow.client.helper

import app.stow.api.Routes
import app.stow.client.auth.SignInLink
import app.stow.client.auth.isBareToken
import io.ktor.http.parseQueryString
import io.ktor.http.parseUrl

/**
 * Reads the tokens in the links that open the web app. After `#` a token is not sent to any server. It is never
 * logged.
 */
object HelperLink {
    /**
     * The token in [text] from a web sign-in link, `<server>/helper#token=…` (slice 005 AC-4), or a bare token, as
     * [SignInLink] does for the phone's links; null when it holds neither.
     */
    fun token(text: String): String? {
        val trimmed = text.trim()
        return if (isBareToken(trimmed)) trimmed else linkToken(trimmed, "token")
    }

    /**
     * The token in [text] from an invitation link, `<server>/helper#invitation=…` (slice 005 AC-7), else null. A
     * bare token is always one for sign-in.
     */
    fun invitation(text: String): String? = linkToken(text.trim(), "invitation")

    private fun linkToken(
        text: String,
        name: String,
    ): String? =
        parseUrl(text)
            ?.takeIf { it.encodedPath.removeSuffix("/").endsWith(Routes.HELPER) }
            ?.let { parseQueryString(it.encodedFragment)[name] }
            ?.takeIf { it.isNotBlank() }
}
