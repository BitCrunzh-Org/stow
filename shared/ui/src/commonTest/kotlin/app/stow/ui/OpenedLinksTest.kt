package app.stow.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * T-17 (AC-7): a sign-in link the phone opened keeps its token until the app
 * hands it to `SessionManager.redeem`.
 */
class OpenedLinksTest {
    private val base = "https://stow.example"
    private val first = "first-token-AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"
    private val second = "second-token-BBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBB"

    private fun signInUrl(token: String) = "$base/sign-in?token=$token"

    @Test
    fun `AC-7 an opened sign-in link is accepted and keeps its token`() {
        val links = OpenedLinks()

        assertTrue(links.open(signInUrl(first)))
        assertEquals(first, links.token.value)
    }

    @Test
    fun `AC-7 an opened link that is not a sign-in link is refused and leaves the token as it was`() {
        val links = OpenedLinks()
        links.open(signInUrl(first))

        assertFalse(links.open("$base/tasks?id=1"))
        assertEquals(first, links.token.value)
    }

    @Test
    fun `AC-7 a sign-in link without a token is refused`() {
        val links = OpenedLinks()

        assertFalse(links.open("$base/sign-in"))
        assertNull(links.token.value)
    }

    @Test
    fun `AC-7 no token is pending before any link is opened`() {
        assertNull(OpenedLinks().token.value)
    }

    @Test
    fun `AC-7 a token handed to the session is cleared`() {
        val links = OpenedLinks()
        links.open(signInUrl(first))

        links.taken(first)

        assertNull(links.token.value)
    }

    @Test
    fun `AC-7 handing over an old token keeps a newer link opened meanwhile`() {
        val links = OpenedLinks()
        links.open(signInUrl(first))
        links.open(signInUrl(second))

        links.taken(first)

        assertEquals(second, links.token.value)
    }
}
