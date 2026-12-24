package app.stow.client.helper

import app.stow.client.auth.LINK_TOKEN
import app.stow.client.auth.SignInLink
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * Slice 005 T-5 (AC-4; plan 005 "Tokens"): the emailed web link is `<server>/helper#token=…`, which the server
 * redirects to `/helper/#token=…`.
 *
 * API (names chosen here): `object HelperLink { fun token(text: String): String? }`, the token of a web sign-in
 * link or a bare token (as in [SignInLink]), else null.
 */
class HelperLinkTest {
    @Test
    fun `AC-4 the token is read from a web sign-in link`() {
        listOf(
            "https://stow.example.org/helper#token=$LINK_TOKEN",
            "https://stow.example.org/helper/#token=$LINK_TOKEN",
            " https://stow.example.org/helper#token=$LINK_TOKEN \n",
            LINK_TOKEN,
        ).forEach { assertEquals(LINK_TOKEN, HelperLink.token(it), it) }
    }

    @Test
    fun `AC-4 other text and addresses hold no token`() {
        listOf(
            "",
            "hej",
            "https://stow.example.org/helper/",
            "https://stow.example.org/helper/#token=",
            "https://stow.example.org/helper/#plan",
            "https://stow.example.org/settings#token=$LINK_TOKEN",
        ).forEach { assertNull(HelperLink.token(it), it) }
    }

    @Test
    fun `AC-4 the phone app does not take a web sign-in link`() {
        assertNull(SignInLink.token("https://stow.example.org/helper#token=$LINK_TOKEN"))
        assertNull(SignInLink.token("https://stow.example.org/helper/#token=$LINK_TOKEN"))
    }

    /** `HelperLink.invitation(text: String): String?` is new for T-9; the link is `InvitationResponse.link`. */
    @Test
    fun `AC-7 an invitation link and a sign-in link are never taken for each other`() {
        listOf("https://stow.example.org/helper", " https://stow.example.org/helper/").forEach { page ->
            assertEquals(LINK_TOKEN, HelperLink.invitation("$page#invitation=$LINK_TOKEN\n"), page)
            assertNull(HelperLink.token("$page#invitation=$LINK_TOKEN"), page)
            assertNull(HelperLink.invitation("$page#token=$LINK_TOKEN"), page)
            assertNull(HelperLink.invitation("$page#invitation="), page)
        }
        assertNull(HelperLink.invitation(LINK_TOKEN), "a bare token is one for sign-in")
        assertNull(HelperLink.invitation("https://stow.example.org/settings#invitation=$LINK_TOKEN"))
    }
}
