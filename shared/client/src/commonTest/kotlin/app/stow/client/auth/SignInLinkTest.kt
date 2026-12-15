package app.stow.client.auth

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * T-10 sign-in link parsing (plan 003 `auth/SignInLink.kt`; OQ-1 (a) #70).
 * The emailed link is `<base>/sign-in?token=…`. The same parser reads a link
 * the user pastes into the app (AC-6), a bare token pasted on its own (AC-6),
 * and a link the phone opened through universal links or App Links (AC-7).
 * The server writes tokens as 43 base64url characters (slice 002).
 *
 * Required API:
 * - `object SignInLink { fun token(text: String): String? }` — the token in
 *   [text], or null when [text] holds neither a sign-in link with a token nor
 *   a bare token.
 */
class SignInLinkTest {
    private val token = "AbCdEfGhIjKlMnOpQrStUvWxYz0123456789-_AbCdE"

    @Test
    fun `AC-6 reads the token from a pasted sign-in link`() {
        assertEquals(token, SignInLink.token("https://stow.example.org/sign-in?token=$token"))
    }

    @Test
    fun `AC-6 reads the token from a pasted link with spaces and a line break around it`() {
        assertEquals(token, SignInLink.token("  https://stow.example.org/sign-in?token=$token\n"))
    }

    @Test
    fun `AC-6 takes a pasted bare token as it is`() {
        assertEquals(token, SignInLink.token(token))
    }

    @Test
    fun `AC-6 takes a pasted bare token with spaces around it`() {
        assertEquals(token, SignInLink.token(" $token \n"))
    }

    @Test
    fun `AC-6 finds the token among other query parameters of the link`() {
        assertEquals(token, SignInLink.token("https://stow.example.org/sign-in?utm=mail&token=$token"))
    }

    @Test
    fun `AC-7 reads the token from a link the phone opened`() {
        val opened = "https://stow.example.org/sign-in?token=$token"

        assertEquals(token, SignInLink.token(opened))
    }

    @Test
    fun `AC-6 finds no token in empty or blank text`() {
        assertNull(SignInLink.token(""))
        assertNull(SignInLink.token("   \n"))
    }

    @Test
    fun `AC-6 finds no token in a sign-in link without one`() {
        assertNull(SignInLink.token("https://stow.example.org/sign-in"))
        assertNull(SignInLink.token("https://stow.example.org/sign-in?token="))
        assertNull(SignInLink.token("https://stow.example.org/sign-in?other=$token"))
    }

    @Test
    fun `AC-7 finds no token in a link to another page of the server`() {
        assertNull(SignInLink.token("https://stow.example.org/settings?token=$token"))
    }

    @Test
    fun `AC-6 finds no token in ordinary text`() {
        assertNull(SignInLink.token("please sign me in"))
    }
}
