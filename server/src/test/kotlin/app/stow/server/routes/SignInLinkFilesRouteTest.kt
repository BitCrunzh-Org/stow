package app.stow.server.routes

import app.stow.server.config.ServerConfig
import app.stow.server.db.Migrations
import app.stow.server.module
import app.stow.server.testing.FakeMailer
import app.stow.server.testing.LogCapture
import app.stow.server.testing.MutableClock
import app.stow.server.testing.SessionTestSupport.linkToken
import app.stow.server.testing.SessionTestSupport.redeem
import app.stow.server.testing.SessionTestSupport.signIn
import app.stow.server.testing.TestDatabase
import app.stow.server.testing.TestEnv
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotBeBlank
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.string.shouldStartWith
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.config.MapApplicationConfig
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.BeforeAll
import java.net.URLEncoder
import java.time.Instant
import kotlin.test.BeforeTest
import kotlin.test.Test

/**
 * T-30 (AC-7, AC-51; ADR-0009; OQ-1 a; design §8): the files that let the
 * emailed link `<base>/sign-in?token=…` open the app (iOS universal links,
 * Android App Links), and the `/sign-in` page for a device without the app.
 *
 * Contract assumed here (for the implementer); the settings are the ones in
 * `ServerConfigSignInLinkFilesTest`:
 *
 * `GET /.well-known/apple-app-site-association`
 * - With both `appleTeamId` and `iosBundleId` set: `200`, served directly (no
 *   redirect), `Content-Type: application/json`, no session needed. The body
 *   is an AASA file whose `applinks.details` has one entry for the app ID
 *   `<team id>.<bundle id>` (as `appIDs: [..]` or the older `appID`) that
 *   covers the `/sign-in` path (in `components` as `{"/": "/sign-in…"}` or in
 *   the older `paths`).
 * - With either missing: `404`.
 *
 * `GET /.well-known/assetlinks.json`
 * - With both `androidPackageName` and `androidCertSha256` set: `200`, no
 *   redirect, `Content-Type: application/json`, no session needed. Body:
 *   `[{"relation": ["delegate_permission/common.handle_all_urls"],
 *      "target": {"namespace": "android_app", "package_name": <package>,
 *                 "sha256_cert_fingerprints": [<fingerprint>]}}]`.
 * - With either missing: `404`.
 *
 * `GET /sign-in` (with or without `?token=`)
 * - `200`, `Content-Type: text/html`, no session needed: a small fixed page
 *   (kotlinx.html) that says to open the link on the phone or paste it into
 *   the app (AC-7). The body is the same whatever the token: valid, unknown
 *   or missing. It never contains the token and shows nothing about the
 *   account (AC-7, AC-51).
 * - It does not redeem the link: the token still works in the app afterwards
 *   (the page tells the user to paste it there), no session starts and no
 *   cookie is set.
 * - It sends the token to no third party (AC-51): the page loads nothing and
 *   links nowhere outside the server's own address.
 * - The token is never written to the logs (design §8.5).
 *
 * Every test starts from an empty, migrated database.
 */
class SignInLinkFilesRouteTest {
    companion object {
        /** Starts the test database before any test runs (see `AuthLinkRouteTest`). */
        @BeforeAll
        @JvmStatic
        fun startTestDatabase() {
            TestDatabase.target
        }

        const val AASA = "/.well-known/apple-app-site-association"
        const val ASSET_LINKS = "/.well-known/assetlinks.json"
        const val SIGN_IN = "/sign-in"

        const val APPLE_TEAM_ID = "STOW_APPLE_TEAM_ID"
        const val IOS_BUNDLE_ID = "STOW_IOS_BUNDLE_ID"
        const val ANDROID_PACKAGE_NAME = "STOW_ANDROID_PACKAGE_NAME"
        const val ANDROID_CERT_SHA256 = "STOW_ANDROID_CERT_SHA256"

        const val TEAM_ID = "ABCDE12345"
        const val BUNDLE_ID = "app.stow.ios"
        const val PACKAGE = "app.stow.android"
        const val FINGERPRINT =
            "14:6D:E9:83:C5:73:06:50:D8:EE:B9:95:2F:34:FC:64:16:A0:83:42:E6:1D:BE:A8:8A:04:96:B2:3F:CF:44:E5"

        val APPLE = mapOf(APPLE_TEAM_ID to TEAM_ID, IOS_BUNDLE_ID to BUNDLE_ID)
        val ANDROID = mapOf(ANDROID_PACKAGE_NAME to PACKAGE, ANDROID_CERT_SHA256 to FINGERPRINT)

        const val EMAIL = "kim.larsen@example.test"
        const val NICKNAME = "Kimmo"

        /** A token-shaped value no link was made for. */
        const val UNKNOWN_TOKEN = "Zm9vYmFyYmF6cXV4cXV1eHF1dXhxdXV4cXV1eHF1dXg"
    }

    private val baseUrl = TestEnv.valid().getValue(TestEnv.PUBLIC_BASE_URL)
    private val clock = MutableClock(Instant.parse("2026-12-15T08:00:00Z"))
    private val mailer = FakeMailer()

    @BeforeTest
    fun freshDatabase() {
        TestDatabase.dropAllTables()
        Migrations.migrate(TestDatabase.dataSource())
    }

    // ---- helpers ----

    private fun withServer(
        settings: Map<String, String> = emptyMap(),
        block: suspend ApplicationTestBuilder.() -> Unit,
    ) = testApplication {
        environment { config = MapApplicationConfig() }
        application { module(ServerConfig.fromEnv(TestEnv.forTestDatabase() + settings), clock, mailer, null) }
        block()
    }

    /** A client that shows redirects instead of following them. */
    private fun ApplicationTestBuilder.noRedirects(): HttpClient = createClient { followRedirects = false }

    private suspend fun HttpResponse.jsonBody(): JsonElement = Json.parseToJsonElement(bodyAsText())

    private fun JsonElement.strings(): List<String> = jsonArray.map { it.jsonPrimitive.content }

    private fun signInPath(token: String) = "$SIGN_IN?token=${URLEncoder.encode(token, Charsets.UTF_8)}"

    /** The `applinks.details` entry for `<team>.<bundle>`, whichever AASA format is used. */
    private fun JsonElement.aasaDetailFor(appId: String): JsonObject? =
        jsonObject["applinks"]
            ?.jsonObject
            ?.get("details")
            ?.jsonArray
            ?.map { it.jsonObject }
            ?.firstOrNull { detail ->
                val ids = detail["appIDs"]?.strings().orEmpty() + listOfNotNull(detail["appID"]?.jsonPrimitive?.content)
                appId in ids
            }

    /** The path patterns an AASA detail entry covers, from `components` (`"/"`) or the older `paths`. */
    private fun JsonObject.aasaPaths(): List<String> =
        get("components")?.jsonArray?.mapNotNull { it.jsonObject["/"]?.jsonPrimitive?.content }.orEmpty() +
            get("paths")?.strings().orEmpty()

    /** The values of every `src`, `href` and `action` attribute in [html]. */
    private fun resourceUrls(html: String): List<String> =
        Regex("""(?i)\b(?:src|href|action)\s*=\s*["']?([^"'\s>]+)""").findAll(html).map { it.groupValues[1] }.toList()

    // ---- apple-app-site-association ----

    @Test
    fun `AC-51 serves the apple-app-site-association file for the configured app`() =
        withServer(APPLE) {
            val response = noRedirects().get(AASA)

            response.status shouldBe HttpStatusCode.OK
            val detail = response.jsonBody().aasaDetailFor("$TEAM_ID.$BUNDLE_ID")
            withClue("applinks.details must name the app $TEAM_ID.$BUNDLE_ID: ${response.bodyAsText()}") {
                (detail != null) shouldBe true
            }
        }

    @Test
    fun `AC-51 the apple-app-site-association file covers the sign-in path`() =
        withServer(APPLE) {
            val response = client.get(AASA)
            response.status shouldBe HttpStatusCode.OK
            val detail = requireNotNull(response.jsonBody().aasaDetailFor("$TEAM_ID.$BUNDLE_ID"))

            val paths = detail.aasaPaths()
            withClue("the app's entry must cover $SIGN_IN, found $paths") {
                paths.any { it.startsWith(SIGN_IN) } shouldBe true
            }
        }

    @Test
    fun `AC-51 the apple-app-site-association file is JSON without a redirect`() =
        withServer(APPLE) {
            val response = noRedirects().get(AASA)

            response.status shouldBe HttpStatusCode.OK
            response.headers[HttpHeaders.Location].shouldBeNull()
            response.contentType()?.withoutParameters() shouldBe ContentType.Application.Json
        }

    @Test
    fun `AC-51 the apple-app-site-association file answers 404 without the Apple settings`() =
        withServer {
            client.get(AASA).status shouldBe HttpStatusCode.NotFound
        }

    @Test
    fun `AC-51 the apple-app-site-association file answers 404 when only one Apple setting is set`() {
        listOf(mapOf(APPLE_TEAM_ID to TEAM_ID), mapOf(IOS_BUNDLE_ID to BUNDLE_ID)).forEach { partial ->
            withServer(partial + ANDROID) {
                withClue("with only $partial") { client.get(AASA).status shouldBe HttpStatusCode.NotFound }
            }
        }
    }

    // ---- assetlinks.json ----

    @Test
    fun `AC-51 serves assetlinks json for the configured Android app`() =
        withServer(ANDROID) {
            val response = noRedirects().get(ASSET_LINKS)

            response.status shouldBe HttpStatusCode.OK
            val statements = response.jsonBody() as JsonArray
            statements shouldHaveSize 1
            val statement = statements.single().jsonObject
            statement.getValue("relation").strings() shouldContain "delegate_permission/common.handle_all_urls"
            val target = statement.getValue("target").jsonObject
            target.getValue("namespace").jsonPrimitive.content shouldBe "android_app"
            target.getValue("package_name").jsonPrimitive.content shouldBe PACKAGE
            target.getValue("sha256_cert_fingerprints").strings() shouldContainExactly listOf(FINGERPRINT)
        }

    @Test
    fun `AC-51 assetlinks json is JSON without a redirect`() =
        withServer(ANDROID) {
            val response = noRedirects().get(ASSET_LINKS)

            response.status shouldBe HttpStatusCode.OK
            response.headers[HttpHeaders.Location].shouldBeNull()
            response.contentType()?.withoutParameters() shouldBe ContentType.Application.Json
        }

    @Test
    fun `AC-51 assetlinks json answers 404 without the Android settings`() =
        withServer {
            client.get(ASSET_LINKS).status shouldBe HttpStatusCode.NotFound
        }

    @Test
    fun `AC-51 assetlinks json answers 404 when only one Android setting is set`() {
        listOf(mapOf(ANDROID_PACKAGE_NAME to PACKAGE), mapOf(ANDROID_CERT_SHA256 to FINGERPRINT)).forEach { partial ->
            withServer(partial + APPLE) {
                withClue("with only $partial") { client.get(ASSET_LINKS).status shouldBe HttpStatusCode.NotFound }
            }
        }
    }

    @Test
    fun `AC-51 each link file is served from its own settings`() =
        withServer(APPLE) {
            client.get(AASA).status shouldBe HttpStatusCode.OK
            client.get(ASSET_LINKS).status shouldBe HttpStatusCode.NotFound
        }

    // ---- /sign-in page ----

    @Test
    fun `AC-7 the sign-in page is an HTML page without sign-in`() =
        withServer {
            val response = noRedirects().get(signInPath(UNKNOWN_TOKEN))

            response.status shouldBe HttpStatusCode.OK
            response.contentType()?.withoutParameters() shouldBe ContentType.Text.Html
            val visibleText = response.bodyAsText().replace(Regex("<[^>]*>"), " ").trim()
            withClue("the page must say what to do (open on the phone or paste into the app)") {
                visibleText.shouldNotBeBlank()
            }
        }

    @Test
    fun `AC-51 the sign-in page works without the link file settings`() =
        withServer {
            client.get(SIGN_IN).status shouldBe HttpStatusCode.OK
        }

    @Test
    fun `AC-7 the sign-in page never echoes the token`() =
        withServer {
            signIn(EMAIL, clock, NICKNAME)
            val token = linkToken(EMAIL, clock)

            val response = client.get(signInPath(token))

            response.status shouldBe HttpStatusCode.OK
            val body = response.bodyAsText()
            body shouldNotContain token
            body shouldNotContain URLEncoder.encode(token, Charsets.UTF_8)
            response.headers.entries().forEach { (name, values) ->
                withClue("header $name") { values.joinToString() shouldNotContain token }
            }
        }

    @Test
    fun `AC-7 the sign-in page shows nothing about the account`() =
        withServer {
            signIn(EMAIL, clock, NICKNAME)
            val token = linkToken(EMAIL, clock)

            val response = client.get(signInPath(token))

            response.status shouldBe HttpStatusCode.OK
            val body = response.bodyAsText()
            body shouldNotContain EMAIL
            body shouldNotContain NICKNAME
            body shouldNotContain "kim.larsen"
        }

    @Test
    fun `AC-51 the sign-in page is the same for a valid, an unknown and a missing token`() =
        withServer {
            signIn(EMAIL, clock, NICKNAME)
            val validResponse = client.get(signInPath(linkToken(EMAIL, clock)))
            validResponse.status shouldBe HttpStatusCode.OK
            val valid = validResponse.bodyAsText()
            val unknown = client.get(signInPath(UNKNOWN_TOKEN)).bodyAsText()
            val missing = client.get(SIGN_IN).bodyAsText()

            unknown shouldBe valid
            missing shouldBe valid
        }

    @Test
    fun `AC-7 opening the sign-in page leaves the link usable for paste-in`() =
        withServer {
            val token = linkToken(EMAIL, clock)

            client.get(signInPath(token)).status shouldBe HttpStatusCode.OK

            redeem(token, NICKNAME).status shouldBe HttpStatusCode.OK
        }

    @Test
    fun `AC-7 the sign-in page starts no session and sets no cookie`() =
        withServer {
            signIn(EMAIL, clock, NICKNAME)
            val token = linkToken(EMAIL, clock)

            val response = client.get(signInPath(token))

            response.status shouldBe HttpStatusCode.OK
            response.headers
                .getAll(HttpHeaders.SetCookie)
                .orEmpty()
                .shouldBeEmpty()
        }

    @Test
    fun `AC-51 the sign-in page sends the token to no third party`() =
        withServer {
            val response = client.get(signInPath(UNKNOWN_TOKEN))
            response.status shouldBe HttpStatusCode.OK
            val html = response.bodyAsText()

            val external =
                resourceUrls(html).filter { url ->
                    val absolute = url.startsWith("//") || Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:").containsMatchIn(url)
                    absolute && !url.startsWith("$baseUrl/") && url != baseUrl
                }
            withClue("the page may only load or link to the server's own address ($baseUrl)") {
                external.shouldBeEmpty()
            }
        }

    @Test
    fun `AC-51 the token from the sign-in link is never logged`() {
        val token = linkToken(EMAIL, clock)
        LogCapture().use { logs ->
            withServer {
                client.get(signInPath(token)).status shouldBe HttpStatusCode.OK
            }

            logs.text() shouldNotContain token
            logs.text() shouldNotContain URLEncoder.encode(token, Charsets.UTF_8)
        }
    }

    @Test
    fun `AC-7 the link in the sign-in email opens the sign-in page on a device without the app`() =
        withServer {
            client.post("/auth/link") {
                contentType(ContentType.Application.Json)
                setBody("""{"email": "$EMAIL"}""")
            }
            val link = requireNotNull(Regex("""https?://\S+""").find(mailer.sent.single().body)).value
            link shouldStartWith "$baseUrl$SIGN_IN?token="

            val response = client.get(link.removePrefix(baseUrl))

            response.status shouldBe HttpStatusCode.OK
            response.contentType()?.withoutParameters() shouldBe ContentType.Text.Html
            response.bodyAsText() shouldNotContain link.substringAfter("token=")
        }
}
