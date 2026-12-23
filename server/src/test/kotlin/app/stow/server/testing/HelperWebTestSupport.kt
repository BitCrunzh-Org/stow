package app.stow.server.testing

import app.stow.server.config.ServerConfig
import app.stow.server.db.Migrations
import app.stow.server.mail.Mailer
import app.stow.server.module
import io.ktor.client.request.header
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.contentType
import io.ktor.http.encodedPath
import io.ktor.server.application.Application
import io.ktor.server.config.MapApplicationConfig
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import java.nio.file.Path
import java.time.Clock
import kotlin.io.path.createDirectories
import kotlin.io.path.writeBytes

/**
 * Test fixture for the server half of slice 005 T-5 (AC-2, AC-4, AC-5): a
 * folder that looks like the `apps/helper-web` distribution, and a server that
 * is told about it.
 *
 * Contract assumed here (for the implementer): the optional setting
 * [HELPER_WEB_DIR] names the folder with the built web app. Missing or blank
 * means there is none.
 */
object HelperWebTestSupport {
    const val HELPER_WEB_DIR = "STOW_HELPER_WEB_DIR"

    /** This server's own origin: that of `STOW_PUBLIC_BASE_URL` in [TestEnv]. */
    const val OWN_ORIGIN = "https://stow.example.test"

    const val INDEX = """<!DOCTYPE html><html lang="da"><script src="helper-web.js" defer></script></html>"""
    const val OUTSIDE = "outside-marker-Tz4"

    /** Named by its content, as webpack does with the Wasm files. */
    const val HASHED_WASM = "26880a736fab64c20e57.wasm"
    val SCRIPT = "console.log('stow');\n".repeat(500)
    val WASM = byteArrayOf(0, 'a'.code.toByte(), 's'.code.toByte(), 'm'.code.toByte(), 1, 0, 0, 0) + ByteArray(50_000)

    /** Writes the built web app to `web` in [parent], with files beside it that must never be served. */
    fun webFolder(parent: Path): Path {
        val web = parent.resolve("web")
        val files =
            mapOf(
                "web/index.html" to INDEX.toByteArray(),
                "web/helper-web.js" to SCRIPT.toByteArray(),
                "web/$HASHED_WASM" to WASM,
                "web/composeResources/strings.cvr" to "strings".toByteArray(),
                "secret.txt" to OUTSIDE.toByteArray(),
                "web-secret/secret.txt" to OUTSIDE.toByteArray(),
            )
        files.forEach { (name, bytes) ->
            val file = parent.resolve(name)
            file.parent.createDirectories()
            file.writeBytes(bytes)
        }
        return web
    }

    fun freshDatabase() {
        TestDatabase.dropAllTables()
        Migrations.migrate(TestDatabase.dataSource())
    }

    /** Runs [block] against the real server module, with [settings] on top of the usual environment. */
    fun withServer(
        clock: Clock,
        settings: Map<String, String> = emptyMap(),
        mailer: Mailer = FakeMailer(),
        afterModule: Application.() -> Unit = {},
        block: suspend ApplicationTestBuilder.() -> Unit,
    ) = testApplication {
        environment { config = MapApplicationConfig() }
        application {
            module(ServerConfig.fromEnv(TestEnv.forTestDatabase() + settings), clock, mailer, null)
            afterModule()
        }
        block()
    }

    /** A request with a JSON body, as a browser ([cookie], [origin]) or a phone ([bearer]) sends it. */
    @Suppress("LongParameterList") // One request; every caller names what it sends.
    suspend fun ApplicationTestBuilder.send(
        method: HttpMethod,
        path: String,
        json: String = "{}",
        origin: String? = null,
        cookie: String? = null,
        bearer: String? = null,
    ): HttpResponse =
        client.request {
            this.method = method
            url.encodedPath = path
            contentType(ContentType.Application.Json)
            origin?.let { header(HttpHeaders.Origin, it) }
            cookie?.let { header(HttpHeaders.Cookie, "${SessionTestSupport.COOKIE_NAME}=$it") }
            bearer?.let { header(HttpHeaders.Authorization, "Bearer $it") }
            setBody(json)
        }
}
