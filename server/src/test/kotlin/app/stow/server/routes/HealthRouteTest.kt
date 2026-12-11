package app.stow.server.routes

import app.stow.server.ServerVersion
import app.stow.server.config.ServerConfig
import app.stow.server.module
import app.stow.server.testing.TcpProxy
import app.stow.server.testing.TestDatabase
import app.stow.server.testing.TestEnv
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotBeBlank
import io.kotest.matchers.string.shouldNotContain
import io.ktor.client.request.get
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.config.MapApplicationConfig
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Timeout
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.concurrent.TimeUnit
import kotlin.test.Test

/**
 * T-1 (AC-4, ADR-0010): `GET /health` answers 200 with the server version and
 * whether the database is reachable, and contains no user data. It needs no
 * sign-in, so Docker and the reverse proxy can call it.
 *
 * Expected body, and nothing else:
 * `{"version": "<ServerVersion.value>", "databaseReachable": true|false}`.
 *
 * When the database goes down the server keeps answering: still 200 (as AC-4
 * says), with `databaseReachable: false`, and within a few seconds rather than
 * waiting for a pool timeout. The database is taken down with a TCP proxy in
 * front of the shared test database, so the database itself keeps running.
 */
class HealthRouteTest {
    companion object {
        /**
         * Resolves the test database (and starts the Testcontainers MariaDB when
         * `STOW_TEST_DB_URL` is not set) before any test runs, so the image pull
         * and container start never count against a test's `@Timeout`.
         */
        @BeforeAll
        @JvmStatic
        fun startTestDatabase() {
            TestDatabase.target
        }
    }

    private val clock = Clock.fixed(Instant.parse("2026-12-15T08:00:00Z"), ZoneOffset.UTC)

    private fun withServer(
        env: Map<String, String>,
        block: suspend ApplicationTestBuilder.() -> Unit,
    ) = testApplication {
        environment { config = MapApplicationConfig() }
        application { module(ServerConfig.fromEnv(env), clock) }
        block()
    }

    private suspend fun HttpResponse.json(): JsonObject = Json.parseToJsonElement(bodyAsText()).jsonObject

    private val JsonObject.databaseReachable: Boolean? get() = get("databaseReachable")?.jsonPrimitive?.boolean

    private val JsonObject.version: String? get() = get("version")?.jsonPrimitive?.content

    @Test
    fun `AC-4 answers 200 without sign-in and reports a reachable database`() =
        withServer(TestEnv.forTestDatabase()) {
            val response = client.get("/health")

            response.status shouldBe HttpStatusCode.OK
            response.json().databaseReachable shouldBe true
        }

    @Test
    fun `AC-4 reports the server version`() =
        withServer(TestEnv.forTestDatabase()) {
            val version = client.get("/health").json().version

            ServerVersion.value.shouldNotBeBlank()
            ServerVersion.value shouldNotContain "unspecified"
            version shouldBe ServerVersion.value
        }

    @Test
    fun `AC-4 answers JSON with only the version and the database state`() =
        withServer(TestEnv.forTestDatabase()) {
            val response = client.get("/health")

            response.contentType()?.withoutParameters() shouldBe ContentType.Application.Json
            response.json().keys shouldBe setOf("version", "databaseReachable")
        }

    @Test
    fun `AC-4 contains no configuration values or secrets`() {
        val env = TestEnv.forTestDatabase()
        withServer(env) {
            val body = client.get("/health").bodyAsText()

            listOf(
                TestEnv.DB_URL,
                TestEnv.DB_USER,
                TestEnv.SMTP_HOST,
                TestEnv.SMTP_USER,
                TestEnv.SMTP_PASSWORD,
                TestEnv.MAIL_FROM,
                TestEnv.DB_PASSWORD,
            ).forEach { name -> body shouldNotContain env.getValue(name) }
        }
    }

    @Test
    @Timeout(value = 20, unit = TimeUnit.SECONDS)
    fun `AC-4 still answers 200 and reports the database as not reachable when it goes down`() {
        val (proxy, proxiedUrl) = TcpProxy.forJdbcUrl(TestDatabase.target.url)
        proxy.use {
            withServer(TestEnv.forTestDatabase() + (TestEnv.DB_URL to proxiedUrl)) {
                client.get("/health").json().databaseReachable shouldBe true

                proxy.close()
                val response = client.get("/health")
                val body = response.json()

                response.status shouldBe HttpStatusCode.OK
                body.databaseReachable shouldBe false
                body.version shouldBe ServerVersion.value
            }
        }
    }
}
