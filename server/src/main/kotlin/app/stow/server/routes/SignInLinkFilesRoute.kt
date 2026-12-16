package app.stow.server.routes

import app.stow.api.Routes
import app.stow.server.config.ServerConfig
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.response.header
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import kotlinx.html.body
import kotlinx.html.h1
import kotlinx.html.head
import kotlinx.html.html
import kotlinx.html.lang
import kotlinx.html.meta
import kotlinx.html.p
import kotlinx.html.stream.createHTML
import kotlinx.html.title
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * The files that let the emailed link `<base>/sign-in?token=…` open the app,
 * and the page it opens on a device without the app (AC-7, AC-51; ADR-0009).
 *
 * - `GET /.well-known/apple-app-site-association` (iOS universal links) when
 *   both the Apple Team ID and bundle id are set, else `404`.
 * - `GET /.well-known/assetlinks.json` (Android App Links) when both the
 *   package name and certificate fingerprint are set, else `404`.
 * - `GET /sign-in`: one fixed HTML page, built once. It never reads the
 *   query, so the token is not echoed, not redeemed and not logged; it
 *   shows nothing about any account and loads nothing from anywhere.
 *
 * None of them needs a session.
 */
fun Route.signInLinkFilesRoutes(config: ServerConfig) {
    val aasa = appleAppSiteAssociation(config.appleTeamId, config.iosBundleId)
    val assetLinks = assetLinks(config.androidPackageName, config.androidCertSha256)
    val page = signInPage(SignInPageText.load())

    get(Routes.APPLE_APP_SITE_ASSOCIATION) {
        if (aasa == null) {
            call.respondText("", status = HttpStatusCode.NotFound)
        } else {
            call.respondText(aasa, ContentType.Application.Json)
        }
    }
    get(Routes.ASSET_LINKS) {
        if (assetLinks == null) {
            call.respondText("", status = HttpStatusCode.NotFound)
        } else {
            call.respondText(assetLinks, ContentType.Application.Json)
        }
    }
    get(Routes.SIGN_IN) {
        // The page URL holds the token: keep it out of Referer headers and caches.
        call.response.header("Referrer-Policy", "no-referrer")
        call.response.header(HttpHeaders.CacheControl, "no-store")
        call.respondText(page, ContentType.Text.Html.withParameter("charset", "utf-8"))
    }
}

/** The modern AASA form: one `applinks` entry for `<team>.<bundle>` covering the sign-in path. */
private fun appleAppSiteAssociation(
    teamId: String?,
    bundleId: String?,
): String? {
    if (teamId == null || bundleId == null) return null
    return buildJsonObject {
        putJsonObject("applinks") {
            putJsonArray("details") {
                addJsonObject {
                    putJsonArray("appIDs") { add("$teamId.$bundleId") }
                    putJsonArray("components") {
                        addJsonObject { put("/", Routes.SIGN_IN) }
                    }
                }
            }
        }
    }.toString()
}

/** The standard single Digital Asset Links statement for the Android app. */
private fun assetLinks(
    packageName: String?,
    certSha256: String?,
): String? {
    if (packageName == null || certSha256 == null) return null
    return buildJsonArray {
        addJsonObject {
            putJsonArray("relation") { add("delegate_permission/common.handle_all_urls") }
            putJsonObject("target") {
                put("namespace", "android_app")
                put("package_name", packageName)
                putJsonArray("sha256_cert_fingerprints") { add(certSha256) }
            }
        }
    }.toString()
}

private fun signInPage(text: SignInPageText): String =
    "<!DOCTYPE html>\n" +
        createHTML().html {
            lang = "da"
            head {
                meta(charset = "utf-8")
                meta(name = "viewport", content = "width=device-width, initial-scale=1")
                meta(name = "referrer", content = "no-referrer")
                meta(name = "robots", content = "noindex")
                title(text.title)
            }
            body {
                h1 { +text.title }
                text.paragraphs.forEach { p { +it } }
            }
        }

/** The fixed Danish text of the sign-in page, from `resources/pages/sign-in.txt`: a title line, then paragraphs. */
private class SignInPageText(
    val title: String,
    val paragraphs: List<String>,
) {
    companion object {
        private const val RESOURCE = "pages/sign-in.txt"

        private val BLANK_LINE = Regex("\\n\\s*\\n")
        private val WHITESPACE = Regex("\\s+")

        fun load(): SignInPageText {
            val url =
                checkNotNull(SignInPageText::class.java.classLoader.getResource(RESOURCE)) {
                    "Missing resource $RESOURCE"
                }
            val blocks =
                url
                    .readText(Charsets.UTF_8)
                    .split(BLANK_LINE)
                    .map { it.trim().replace(WHITESPACE, " ") }
                    .filter { it.isNotEmpty() }
            check(blocks.size >= 2) { "Sign-in page text needs a title and at least one paragraph" }
            return SignInPageText(blocks.first(), blocks.drop(1))
        }
    }
}
