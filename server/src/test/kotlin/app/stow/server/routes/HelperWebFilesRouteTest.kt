package app.stow.server.routes

import app.stow.server.testing.HelperWebTestSupport
import app.stow.server.testing.HelperWebTestSupport.HASHED_WASM
import app.stow.server.testing.HelperWebTestSupport.HELPER_WEB_DIR
import app.stow.server.testing.HelperWebTestSupport.INDEX
import app.stow.server.testing.HelperWebTestSupport.OUTSIDE
import app.stow.server.testing.HelperWebTestSupport.SCRIPT
import app.stow.server.testing.HelperWebTestSupport.WASM
import app.stow.server.testing.MutableClock
import app.stow.server.testing.TestDatabase
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeIn
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainAll
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsBytes
import io.ktor.client.statement.bodyAsText
import io.ktor.client.statement.request
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.http.encodedPath
import io.ktor.server.testing.ApplicationTestBuilder
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.io.TempDir
import java.net.URI
import java.nio.file.Path
import java.time.Instant
import java.util.zip.GZIPInputStream
import kotlin.test.BeforeTest
import kotlin.test.Test

/**
 * Slice 005 T-5, server half (AC-2; plan 005 "Page"; spike finding 5): the
 * server hands out the built web app under `/helper`.
 *
 * Contract assumed here (for the implementer):
 * - `/helper/` is the folder's `index.html`. The page names its files
 *   relatively, so `/helper` redirects to `/helper/`; browsers keep the part
 *   after `#` (the sign-in token) over a redirect.
 * - Every answer under `/helper` has the security headers, also a 404.
 * - Files come gzipped when the browser accepts it, from a folder that holds
 *   only the plain files.
 * - A file with a content hash in its name may be kept for long; everything
 *   else is fetched or checked again within the hour.
 */
class HelperWebFilesRouteTest {
    companion object {
        private const val HOUR = 3_600L
        private const val THIRTY_DAYS = 30 * 24 * HOUR

        @BeforeAll
        @JvmStatic
        fun startTestDatabase() {
            TestDatabase.target
        }
    }

    @TempDir
    lateinit var folder: Path

    private val clock = MutableClock(Instant.parse("2026-12-23T08:00:00Z"))

    @BeforeTest
    fun freshDatabase() = HelperWebTestSupport.freshDatabase()

    private fun withWebApp(block: suspend ApplicationTestBuilder.() -> Unit) {
        val web = HelperWebTestSupport.webFolder(folder)
        HelperWebTestSupport.withServer(clock, mapOf(HELPER_WEB_DIR to web.toString()), block = block)
    }

    private suspend fun ApplicationTestBuilder.fetch(
        path: String,
        acceptEncoding: String? = null,
    ): HttpResponse =
        client.get {
            url.encodedPath = path
            acceptEncoding?.let { header(HttpHeaders.AcceptEncoding, it) }
        }

    /** The comma-separated values of the header [name], in lower case. */
    private fun HttpResponse.values(name: String): List<String> {
        val header = headers[name].orEmpty().lowercase()
        return header.split(',').map { it.trim() }
    }

    private fun HttpResponse.cacheControl(): List<String> = values(HttpHeaders.CacheControl)

    private fun HttpResponse.maxAge(): Long? {
        val maxAge = cacheControl().firstOrNull { it.startsWith("max-age=") }
        return maxAge?.substringAfter('=')?.toLong()
    }

    /** The content security policy as directive name to sources. */
    private fun HttpResponse.policy(): Map<String, List<String>> =
        headers["Content-Security-Policy"]
            .shouldNotBeNull()
            .split(';')
            .map { it.trim().split(Regex("\\s+")) }
            .filter { it.first().isNotEmpty() }
            .associate { it.first().lowercase() to it.drop(1) }

    // ---- The files ----

    @Test
    fun `AC-2 the helper address opens the web app and its script loads from there`() =
        withWebApp {
            listOf("/helper", "/helper/").forEach { address ->
                withClue(address) {
                    val page = fetch(address)
                    page.status shouldBe HttpStatusCode.OK
                    page.contentType()?.withoutParameters() shouldBe ContentType.Text.Html
                    page.bodyAsText() shouldBe INDEX

                    val script = URI(page.request.url.toString()).resolve("helper-web.js").path
                    fetch(script).bodyAsText() shouldBe SCRIPT
                }
            }
        }

    @Test
    fun `AC-2 the files are served with the types a browser needs`() =
        withWebApp {
            val script = fetch("/helper/helper-web.js")
            script.contentType()?.contentSubtype shouldBe "javascript"
            val wasm = fetch("/helper/$HASHED_WASM")
            wasm.contentType()?.withoutParameters().toString() shouldBe "application/wasm"
            wasm.bodyAsBytes().contentEquals(WASM) shouldBe true
            fetch("/helper/composeResources/strings.cvr").bodyAsText() shouldBe "strings"
        }

    @Test
    fun `AC-2 a missing file or a folder is 404 and not the page`() =
        withWebApp {
            listOf("/helper/missing.js", "/helper/a/b", "/helper/composeResources/", "/helperx").forEach { path ->
                withClue(path) { fetch(path).status shouldBe HttpStatusCode.NotFound }
            }
        }

    @Test
    fun `AC-2 nothing outside the folder is served`() =
        withWebApp {
            fetch("/helper/helper-web.js").status shouldBe HttpStatusCode.OK
            val absolute = folder.resolve("secret.txt").toString()
            listOf(
                "/helper/../secret.txt",
                "/helper/../web-secret/secret.txt",
                "/helper/composeResources/../../secret.txt",
                "/helper/%2e%2e/secret.txt",
                "/helper/..%2fsecret.txt",
                "/helper/..%2fweb-secret%2fsecret.txt",
                "/helper/..%5csecret.txt",
                "/helper/$absolute",
                "/helper/${absolute.replace("/", "%2F")}",
            ).forEach { path ->
                withClue(path) {
                    val answer = fetch(path)
                    answer.status shouldBeIn listOf(HttpStatusCode.NotFound, HttpStatusCode.BadRequest)
                    answer.bodyAsText() shouldNotContain OUTSIDE
                }
            }
        }

    @Test
    fun `AC-2 without a folder the server runs and the helper address is 404`() {
        listOf(emptyMap(), mapOf(HELPER_WEB_DIR to " ")).forEach { settings ->
            HelperWebTestSupport.withServer(clock, settings) {
                fetch("/health").status shouldBe HttpStatusCode.OK
                fetch("/helper").status shouldBe HttpStatusCode.NotFound
                fetch("/helper/index.html").status shouldBe HttpStatusCode.NotFound
            }
        }
    }

    // ---- The headers ----

    @Test
    fun `AC-2 the content security policy allows this host only`() =
        withWebApp {
            val policy = fetch("/helper/").policy()
            withClue(policy) {
                policy["default-src"].shouldNotBeNull().single() shouldBeIn listOf("'self'", "'none'")
                policy["script-src"].shouldNotBeNull() shouldContainExactlyInAnyOrder
                    listOf("'self'", "'wasm-unsafe-eval'")
                listOf("connect-src", "font-src", "style-src", "img-src").forEach { directive ->
                    val sources = policy[directive] ?: policy["default-src"].orEmpty()
                    withClue(directive) { sources shouldContain "'self'" }
                }
                // These two do not fall back to default-src.
                listOf("base-uri", "form-action").forEach { directive ->
                    withClue(directive) { policy[directive]?.single() shouldBeIn listOf("'self'", "'none'") }
                }
                val local = listOf("'self'", "'none'", "data:", "blob:")
                (policy - "script-src").forEach { (directive, sources) ->
                    val allowed = if (directive == "style-src") local + "'unsafe-inline'" else local
                    withClue(directive) { allowed shouldContainAll sources }
                }
            }
        }

    @Test
    fun `AC-5 every answer under helper sends no referrer and forbids framing`() =
        withWebApp {
            listOf("/helper/", "/helper/index.html", "/helper/helper-web.js", "/helper/missing.js").forEach { path ->
                withClue(path) {
                    val answer = fetch(path)
                    answer.headers["Referrer-Policy"] shouldBe "no-referrer"
                    answer.policy()["frame-ancestors"] shouldBe listOf("'none'")
                }
            }
        }

    // ---- Compression and caching (spike finding 5) ----

    @Test
    fun `AC-2 script and Wasm are gzipped for a browser that accepts it`() =
        withWebApp {
            mapOf("helper-web.js" to SCRIPT.toByteArray(), HASHED_WASM to WASM).forEach { (name, plain) ->
                withClue(name) {
                    val answer = fetch("/helper/$name", acceptEncoding = "gzip, deflate, br")
                    answer.headers[HttpHeaders.ContentEncoding] shouldBe "gzip"
                    answer.values(HttpHeaders.Vary) shouldContain "accept-encoding"
                    val sent = answer.bodyAsBytes()
                    (sent.size < plain.size / 2) shouldBe true
                    GZIPInputStream(sent.inputStream()).readBytes().contentEquals(plain) shouldBe true
                }
            }
            fetch("/helper/$HASHED_WASM", "gzip").contentType().toString() shouldBe "application/wasm"
        }

    @Test
    fun `AC-2 files are sent plain to a browser that does not accept gzip`() =
        withWebApp {
            listOf(null, "identity", "gzip;q=0").forEach { accepted ->
                withClue("Accept-Encoding: $accepted") {
                    val answer = fetch("/helper/$HASHED_WASM", accepted)
                    answer.headers[HttpHeaders.ContentEncoding].shouldBeNull()
                    answer.bodyAsBytes().contentEquals(WASM) shouldBe true
                }
            }
        }

    @Test
    fun `AC-2 browsers may keep a Wasm file with a hash in its name for long`() =
        withWebApp {
            val answer = fetch("/helper/$HASHED_WASM", "gzip")
            withClue(answer.cacheControl()) {
                ((answer.maxAge() ?: 0) >= THIRTY_DAYS) shouldBe true
                answer.cacheControl().none { it == "no-store" || it == "no-cache" } shouldBe true
            }
        }

    @Test
    fun `AC-2 the page and files without a hash and missing files are not kept for long`() =
        withWebApp {
            val missing = "/helper/00000000000000000000.wasm"
            listOf("/helper/", "/helper/index.html", "/helper/helper-web.js").forEach { path ->
                val answer = fetch(path)
                withClue("$path ${answer.cacheControl()}") {
                    val checksAgain = answer.cacheControl().any { it == "no-cache" || it == "no-store" }
                    (checksAgain || (answer.maxAge() ?: Long.MAX_VALUE) <= HOUR) shouldBe true
                }
            }
            withClue(missing) { ((fetch(missing).maxAge() ?: 0) <= HOUR) shouldBe true }
        }
}
