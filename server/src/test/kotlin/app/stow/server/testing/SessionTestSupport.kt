package app.stow.server.testing

import app.stow.server.auth.SignInLinks
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.server.testing.ApplicationTestBuilder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.jetbrains.exposed.v1.jdbc.Database
import java.security.MessageDigest
import java.sql.ResultSet
import java.time.Clock
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset

/**
 * Test fixture for T-5 (AC-7, AC-8, AC-10, AC-13): redeeming sign-in links,
 * calling `/api` with a session and reading the `accounts` and `sessions`
 * tables directly.
 *
 * The HTTP contract these helpers assume is described on `AuthSessionRouteTest`.
 */
object SessionTestSupport {
    /**
     * The web app's session cookie (AC-8). The `__Host-` prefix makes browsers
     * insist on Secure, Path=/ and no Domain.
     */
    const val COOKIE_NAME = "__Host-stow_session"

    /** A session token, like a link token: 256 random bits as 43 base64url characters. */
    val TOKEN_FORMAT = Regex("[A-Za-z0-9_-]{43}")

    private val database: Database by lazy { Database.connect(TestDatabase.dataSource()) }

    /** Makes a sign-in link for the normalised [email], as `POST /auth/link` would; returns its raw token. */
    fun linkToken(
        email: String,
        clock: Clock,
    ): String = SignInLinks(database, clock).create(email)

    fun sha256(text: String): ByteArray = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))

    /** A UTC `DATETIME(6)` value as an [Instant]. */
    fun ResultSet.utc(column: String): Instant = getObject(column, LocalDateTime::class.java).toInstant(ZoneOffset.UTC)

    fun <T> query(
        sql: String,
        vararg values: Any,
        row: (ResultSet) -> T,
    ): List<T> =
        TestDatabase.connect().use { connection ->
            connection.prepareStatement(sql).use { statement ->
                values.forEachIndexed { index, value -> statement.setObject(index + 1, value) }
                statement.executeQuery().use { rows ->
                    buildList { while (rows.next()) add(row(rows)) }
                }
            }
        }

    fun count(
        table: String,
        where: String = "TRUE",
        vararg values: Any,
    ): Int = query("SELECT COUNT(*) FROM $table WHERE $where", *values) { it.getInt(1) }.single()

    /** The column names of [table] in the test schema. */
    fun columnsOf(table: String): Set<String> =
        query(
            "SELECT COLUMN_NAME FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = ?",
            table,
        ) { it.getString(1) }.toSet()

    /** `POST /auth/session` with `{"token": …, "nickname": …}`; [nickname] is left out of the body when null. */
    suspend fun ApplicationTestBuilder.redeem(
        token: String,
        nickname: String? = null,
    ): HttpResponse =
        postSession(
            buildJsonObject {
                put("token", token)
                nickname?.let { put("nickname", it) }
            }.toString(),
        )

    suspend fun ApplicationTestBuilder.postSession(json: String): HttpResponse =
        client.post("/auth/session") {
            contentType(ContentType.Application.Json)
            setBody(json)
        }

    /** Makes a link for [email] and redeems it with [nickname]; returns the session token from the body. */
    suspend fun ApplicationTestBuilder.signIn(
        email: String,
        clock: Clock,
        nickname: String? = "Nick",
    ): String = redeem(linkToken(email, clock), nickname).sessionToken()

    suspend fun HttpResponse.json(): JsonObject = Json.parseToJsonElement(bodyAsText()).jsonObject

    /** The `result` field of an error answer, such as `invalid_nickname`. */
    suspend fun HttpResponse.result(): String = json().getValue("result").jsonPrimitive.content

    /** The `token` field of a successful `POST /auth/session` answer. */
    suspend fun HttpResponse.sessionToken(): String = json().getValue("token").jsonPrimitive.content

    suspend fun ApplicationTestBuilder.getMe(
        bearer: String? = null,
        cookie: String? = null,
    ): HttpResponse =
        client.get("/api/me") {
            bearer?.let { header(HttpHeaders.Authorization, "Bearer $it") }
            cookie?.let { header(HttpHeaders.Cookie, "$COOKIE_NAME=$it") }
        }

    suspend fun ApplicationTestBuilder.patchMe(
        json: String,
        bearer: String? = null,
        cookie: String? = null,
    ): HttpResponse =
        client.patch("/api/me") {
            contentType(ContentType.Application.Json)
            bearer?.let { header(HttpHeaders.Authorization, "Bearer $it") }
            cookie?.let { header(HttpHeaders.Cookie, "$COOKIE_NAME=$it") }
            cookie?.let { header(HttpHeaders.Origin, "https://stow.example.test") }
            setBody(json)
        }

    suspend fun ApplicationTestBuilder.signOut(
        bearer: String? = null,
        cookie: String? = null,
    ): HttpResponse =
        client.post("/auth/sign-out") {
            bearer?.let { header(HttpHeaders.Authorization, "Bearer $it") }
            cookie?.let { header(HttpHeaders.Cookie, "$COOKIE_NAME=$it") }
            cookie?.let { header(HttpHeaders.Origin, "https://stow.example.test") }
        }

    /** One `Set-Cookie` header: its name, value and attributes (attribute names lower-cased). */
    data class SetCookie(
        val name: String,
        val value: String,
        val attributes: Map<String, String?>,
    ) {
        fun has(attribute: String): Boolean = attribute.lowercase() in attributes

        operator fun get(attribute: String): String? = attributes[attribute.lowercase()]
    }

    /** Every `Set-Cookie` header of this answer for [name]. */
    fun HttpResponse.setCookies(name: String = COOKIE_NAME): List<SetCookie> =
        headers
            .getAll(HttpHeaders.SetCookie)
            .orEmpty()
            .map(::parseSetCookie)
            .filter { it.name == name }

    private fun parseSetCookie(header: String): SetCookie {
        val parts = header.split(';').map { it.trim() }.filter { it.isNotEmpty() }
        val (name, value) = parts.first().split('=', limit = 2).let { it[0] to it.getOrElse(1) { "" } }
        val attributes =
            parts.drop(1).associate { part ->
                val pieces = part.split('=', limit = 2)
                pieces[0].trim().lowercase() to pieces.getOrNull(1)?.trim()
            }
        return SetCookie(name, value.trim('"'), attributes)
    }
}
