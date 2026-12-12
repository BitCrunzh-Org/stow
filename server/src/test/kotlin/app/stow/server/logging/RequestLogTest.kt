package app.stow.server.logging

import app.stow.server.db.Migrations
import app.stow.server.testing.ActionTestSupport.add
import app.stow.server.testing.ActionTestSupport.applied
import app.stow.server.testing.ActionTestSupport.postActions
import app.stow.server.testing.ActionTestSupport.results
import app.stow.server.testing.ActionTestSupport.task
import app.stow.server.testing.ChangeFeedTestSupport.getChanges
import app.stow.server.testing.LogCapture
import app.stow.server.testing.MutableClock
import app.stow.server.testing.PlanReadTestSupport.getPushPreview
import app.stow.server.testing.PlanReadTestSupport.getTaskMoves
import app.stow.server.testing.RequestLogSupport.LINE
import app.stow.server.testing.RequestLogSupport.REQUEST_LOGGER
import app.stow.server.testing.RequestLogSupport.UNMATCHED
import app.stow.server.testing.RequestLogSupport.requestLines
import app.stow.server.testing.RequestLogSupport.withServer
import app.stow.server.testing.RequestLogSupport.withoutDuration
import app.stow.server.testing.SessionTestSupport.getMe
import app.stow.server.testing.SessionTestSupport.signIn
import app.stow.server.testing.TestDatabase
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldMatch
import io.kotest.matchers.string.shouldNotContain
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import org.junit.jupiter.api.BeforeAll
import java.time.Instant
import kotlin.test.BeforeTest
import kotlin.test.Test

/**
 * T-11 (AC-23; design §8.5): the request log holds the method, the route
 * pattern, the status and the time taken, one line per request.
 *
 * The contract is described on `RequestLogSupport`. The lines are read after
 * the test server has stopped, so every request has finished.
 *
 * Every test starts from an empty, migrated database.
 */
class RequestLogTest {
    companion object {
        @BeforeAll
        @JvmStatic
        fun startTestDatabase() {
            TestDatabase.target
        }
    }

    private val clock = MutableClock(Instant.parse("2026-12-15T08:00:00Z"))

    @BeforeTest
    fun freshDatabase() {
        TestDatabase.dropAllTables()
        Migrations.migrate(TestDatabase.dataSource())
    }

    @Test
    fun `AC-23 every request writes exactly one request-log line with method, route, status and ms`() {
        LogCapture().use { logs ->
            withServer(clock) {
                client.get("/health").status shouldBe HttpStatusCode.OK
                client.get("/health").status shouldBe HttpStatusCode.OK
                val badLink =
                    client.post("/auth/link") {
                        contentType(ContentType.Application.Json)
                        setBody("""{"email": "not an address"}""")
                    }
                badLink.status shouldBe HttpStatusCode.BadRequest
                getMe().status shouldBe HttpStatusCode.Unauthorized
                client.get("/no-such-route").status shouldBe HttpStatusCode.NotFound
                getTaskMoves(null, "some-task").status shouldBe HttpStatusCode.Unauthorized
            }
            val lines = logs.requestLines()
            lines.forEach { line -> withClue("request-log line") { line shouldMatch LINE } }
            lines.map(::withoutDuration) shouldContainExactly
                listOf(
                    "GET /health 200",
                    "GET /health 200",
                    "POST /auth/link 400",
                    "GET /api/me 401",
                    "GET $UNMATCHED 404",
                    "GET /api/tasks/{id}/moves 401",
                )
        }
    }

    @Test
    fun `AC-23 the request log is written at INFO`() {
        LogCapture().use { logs ->
            withServer(clock) {
                client.get("/health").status shouldBe HttpStatusCode.OK
            }
            val events = logs.events().filter { it.logger == REQUEST_LOGGER }
            events.map { it.level } shouldContainExactly listOf("INFO")
        }
    }

    @Test
    fun `AC-23 the request log names the route pattern, never the concrete task id`() {
        val taskId = "task-id-Rq8Lm2"
        LogCapture().use { logs ->
            withServer(clock) {
                val token = signIn("alice@example.test", clock)
                postActions(token, add("c1", task(taskId))).results() shouldContainExactly listOf(applied("c1"))
                getTaskMoves(token, taskId).status shouldBe HttpStatusCode.OK
                getTaskMoves(token, "unknown-$taskId").status shouldBe HttpStatusCode.NotFound
            }
            val lines = logs.requestLines().map(::withoutDuration)
            lines shouldContain "GET /api/tasks/{id}/moves 200"
            lines shouldContain "GET /api/tasks/{id}/moves 404"
            logs.text() shouldNotContain taskId
        }
    }

    @Test
    fun `AC-23 the request log leaves out the query string`() {
        LogCapture().use { logs ->
            withServer(clock) {
                val token = signIn("alice@example.test", clock)
                getChanges(token, since = "query-value-Vb5Nw1").status shouldBe HttpStatusCode.BadRequest
                getPushPreview(token).status shouldBe HttpStatusCode.OK
            }
            val lines = logs.requestLines().map(::withoutDuration)
            lines shouldContain "GET /api/changes 400"
            lines shouldContain "GET /api/push-preview 200"
            logs.text() shouldNotContain "query-value-Vb5Nw1"
            logs.text() shouldNotContain "since="
        }
    }

    @Test
    fun `AC-23 an unmatched request is logged with the fixed placeholder, not its path`() {
        LogCapture().use { logs ->
            withServer(clock) {
                client.get("/no-such-path-Hk3Wd9/deeper?x=1").status shouldBe HttpStatusCode.NotFound
            }
            logs.requestLines().map(::withoutDuration) shouldContainExactly listOf("GET $UNMATCHED 404")
            logs.text() shouldNotContain "no-such-path-Hk3Wd9"
        }
    }

    @Test
    fun `AC-23 the duration is a whole number of milliseconds`() {
        LogCapture().use { logs ->
            withServer(clock) {
                client.get("/health").status shouldBe HttpStatusCode.OK
            }
            val line = logs.requestLines().single()
            val millis =
                LINE
                    .matchEntire(line)
                    ?.groupValues
                    ?.get(4)
                    ?.toLongOrNull()
            withClue(line) { (millis != null && millis >= 0) shouldBe true }
        }
    }

    @Test
    fun `AC-23 requests from signed-in users are logged too`() {
        LogCapture().use { logs ->
            withServer(clock) {
                val token = signIn("alice@example.test", clock)
                getMe(bearer = token).status shouldBe HttpStatusCode.OK
                getMe(cookie = token).status shouldBe HttpStatusCode.OK
            }
            val lines = logs.requestLines().map(::withoutDuration)
            lines.filter { it == "GET /api/me 200" }.size shouldBe 2
            lines.shouldNotBeEmpty()
        }
    }
}
