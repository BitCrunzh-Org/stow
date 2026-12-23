package app.stow.api

import app.stow.api.ApiFixtures.jsonObjectOf
import app.stow.api.ApiFixtures.roundTrip
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/**
 * Slice 005 T-5 (AC-4; plan 005 "Web session"): `LinkRequest` and
 * `SessionRequest` have `web: Boolean = false`.
 *
 * The phone's bodies stay as they were: a `web` that is false is not written,
 * although `StowJson` writes defaults (so the field needs
 * `@EncodeDefault(NEVER)`). `RequestsTest` already holds the phone's bodies.
 */
class WebSignInRequestsTest {
    @Test
    fun `AC-4 a link request from the web says so`() {
        val request = LinkRequest(email = "hanne@example.test", web = true)

        assertEquals(JsonPrimitive(true), jsonObjectOf(LinkRequest.serializer(), request)["web"])
        assertEquals(request, roundTrip(LinkRequest.serializer(), request))
    }

    @Test
    fun `AC-4 a sign-in request from the web says so`() {
        val request = SessionRequest(token = "link-token-1", nickname = "Hanne", web = true)

        assertEquals(JsonPrimitive(true), jsonObjectOf(SessionRequest.serializer(), request)["web"])
        assertEquals(request, roundTrip(SessionRequest.serializer(), request))
    }

    @Test
    fun `AC-4 requests from a phone that knows no web flag are not from the web`() {
        val link = StowJson.decodeFromString(LinkRequest.serializer(), """{"email":"kim@example.test"}""")
        val session = StowJson.decodeFromString(SessionRequest.serializer(), """{"token":"link-token-1"}""")

        assertFalse(link.web)
        assertFalse(session.web)
    }

    @Test
    fun `AC-4 phone requests are written without a web field`() {
        val link = jsonObjectOf(LinkRequest.serializer(), LinkRequest("kim@example.test"))
        val session = jsonObjectOf(SessionRequest.serializer(), SessionRequest("link-token-1", "Kim"))

        assertFalse("web" in link)
        assertFalse("web" in session)
    }
}
