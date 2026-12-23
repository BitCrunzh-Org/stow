package app.stow.server.routes

import app.stow.api.Routes
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.decodeURLPart
import io.ktor.http.defaultForFilePath
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.acceptEncodingItems
import io.ktor.server.request.path
import io.ktor.server.response.header
import io.ktor.server.response.respondBytes
import io.ktor.server.response.respondRedirect
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import java.io.ByteArrayOutputStream
import java.nio.file.Path
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import kotlin.io.path.invariantSeparatorsPathString
import kotlin.io.path.isRegularFile
import kotlin.io.path.readBytes
import kotlin.io.path.relativeTo
import kotlin.io.path.walk

private const val START_PAGE = "index.html"
private const val GZIP = "gzip"

/** Webpack names the Wasm files by their content, so a kept copy is never out of date. */
private val hashedName = Regex("[0-9a-f]{16,}\\.wasm")
private const val KEEP_A_YEAR = "public, max-age=31536000, immutable"

/** `helper-web.js` names the Wasm files, so an old copy would ask for files a newer server does not have. */
private const val CHECK_AGAIN = "no-cache"

/**
 * This host only (slice 005 AC-2). Compose needs to compile Wasm; the page has
 * a small inline style and an empty `data:` icon.
 */
private val contentSecurityPolicy =
    listOf(
        "default-src 'self'",
        "script-src 'self' 'wasm-unsafe-eval'",
        "style-src 'self' 'unsafe-inline'",
        "img-src 'self' data:",
        "object-src 'none'",
        "base-uri 'none'",
        "form-action 'none'",
        "frame-ancestors 'none'",
    ).joinToString("; ")

/** One file of the web app, held gzipped when that makes it smaller. */
class HelperWebFile private constructor(
    val contentType: ContentType,
    val cacheControl: String,
    val gzipped: Boolean,
    val stored: ByteArray,
) {
    /** The file as it was built. */
    fun plain(): ByteArray = if (gzipped) GZIPInputStream(stored.inputStream()).use { it.readBytes() } else stored

    companion object {
        fun of(
            name: String,
            content: ByteArray,
        ): HelperWebFile {
            val packed = ByteArrayOutputStream()
            GZIPOutputStream(packed).use { it.write(content) }
            val smaller = packed.size() < content.size
            return HelperWebFile(
                contentType = ContentType.defaultForFilePath(name),
                cacheControl = if (hashedName.matches(name)) KEEP_A_YEAR else CHECK_AGAIN,
                gzipped = smaller,
                stored = if (smaller) packed.toByteArray() else content,
            )
        }
    }
}

/**
 * The built web app, read into memory once at start. Requests only look names
 * up in here, so no request path ever reaches the file system.
 */
class HelperWebFiles private constructor(
    private val files: Map<String, HelperWebFile>,
) {
    /** The file with the path [name] below the folder, such as `composeResources/x.cvr`. */
    operator fun get(name: String): HelperWebFile? = files[name]

    companion object {
        /** Reads every file below [folder], leaving out links that lead out of it. */
        fun load(folder: Path): HelperWebFiles {
            val root = folder.toRealPath()
            val files =
                root
                    .walk()
                    .filter { it.isRegularFile() && it.toRealPath().startsWith(root) }
                    .associate { file ->
                        val name = file.relativeTo(root).invariantSeparatorsPathString
                        name to HelperWebFile.of(name, file.readBytes())
                    }
            return HelperWebFiles(files)
        }
    }
}

/**
 * `GET /helper/…`: the helper web app (slice 005 AC-2, AC-5; plan 005 "Page").
 *
 * The page names its files relatively, so `/helper` redirects to `/helper/`;
 * browsers keep the `#token=…` of a sign-in link over a redirect, and a query
 * is dropped. A name that is not a file of [files] gets `404`. Every answer has
 * the content security policy and sends no referrer. No session is needed: the
 * files hold no one's data.
 */
fun Route.helperWebRoutes(files: HelperWebFiles) {
    get(Routes.HELPER + "/{file...}") {
        call.response.header("Content-Security-Policy", contentSecurityPolicy)
        call.response.header("Referrer-Policy", "no-referrer")
        call.response.header("X-Content-Type-Options", "nosniff")
        val path = call.request.path()
        if (path == Routes.HELPER) {
            call.response.header(HttpHeaders.CacheControl, CHECK_AGAIN)
            call.respondRedirect(Routes.HELPER + "/")
            return@get
        }
        val name = path.removePrefix(Routes.HELPER + "/").decodeURLPart()
        val file = files[name.ifEmpty { START_PAGE }]
        if (file == null) {
            call.response.header(HttpHeaders.CacheControl, CHECK_AGAIN)
            call.respondText("", status = HttpStatusCode.NotFound)
        } else {
            call.respondFile(file)
        }
    }
}

private suspend fun ApplicationCall.respondFile(file: HelperWebFile) {
    response.header(HttpHeaders.CacheControl, file.cacheControl)
    response.header(HttpHeaders.Vary, HttpHeaders.AcceptEncoding)
    if (file.gzipped && acceptsGzip()) {
        response.header(HttpHeaders.ContentEncoding, GZIP)
        respondBytes(file.stored, file.contentType)
    } else {
        respondBytes(file.plain(), file.contentType)
    }
}

private fun ApplicationCall.acceptsGzip(): Boolean =
    request.acceptEncodingItems().any { it.value.equals(GZIP, ignoreCase = true) && it.quality > 0 }
