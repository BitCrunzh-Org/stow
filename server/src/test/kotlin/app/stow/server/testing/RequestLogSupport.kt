package app.stow.server.testing

import app.stow.server.config.ServerConfig
import app.stow.server.mail.Mailer
import app.stow.server.module
import io.ktor.server.config.MapApplicationConfig
import io.ktor.server.routing.Routing
import io.ktor.server.routing.routing
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import java.time.Clock
import java.time.Duration

/**
 * Test fixture for T-11 (AC-23; design §8.5, §8.6): the request log and a
 * server that tests can add test-only routes to.
 *
 * Contract assumed here (for the implementer):
 * - Every request the server answers writes exactly one line at INFO on the
 *   SLF4J logger [REQUEST_LOGGER]. Its formatted message is
 *   `<METHOD> <route pattern> <status> <ms>ms`, for example
 *   `GET /api/tasks/{id}/moves 200 3ms`: the HTTP method, the route pattern
 *   as the route was declared (path parameters stay `{name}`, no query, no
 *   `authenticate` or method selectors), the numeric status code and the time
 *   taken in whole milliseconds. See [LINE].
 * - A request that no route matches is logged with the route [UNMATCHED],
 *   never with its concrete path.
 * - The request log is installed by `Application.module`, so it also covers
 *   routes a test adds after `module` (see [withServer]).
 */
object RequestLogSupport {
    /** The logger name of the request log. */
    const val REQUEST_LOGGER = "app.stow.server.requests"

    /** The route pattern logged for a request that no route matches. */
    const val UNMATCHED = "<unmatched>"

    /** One request-log message: method, route pattern, status, duration in ms. */
    val LINE = Regex("""^([A-Z]+) (\S+) (\d{3}) (\d+)ms$""")

    /** The messages on [REQUEST_LOGGER], oldest first. */
    fun LogCapture.requestLines(): List<String> = events().filter { it.logger == REQUEST_LOGGER }.map { it.message }

    /** A request-log message without its duration, such as `GET /health 200`; unchanged if not a [LINE]. */
    fun withoutDuration(line: String): String {
        val parts = LINE.matchEntire(line)?.groupValues ?: return line
        return "${parts[1]} ${parts[2]} ${parts[3]}"
    }

    /**
     * Runs [block] against the real server module on the test database, with
     * [testRoutes] added to its routing after `module` has set it up.
     */
    fun withServer(
        clock: Clock,
        mailer: Mailer = FakeMailer(),
        jobsPollingInterval: Duration? = null,
        testRoutes: Routing.() -> Unit = {},
        block: suspend ApplicationTestBuilder.() -> Unit,
    ) = testApplication {
        environment { config = MapApplicationConfig() }
        application {
            module(ServerConfig.fromEnv(TestEnv.forTestDatabase()), clock, mailer, jobsPollingInterval)
            routing(testRoutes)
        }
        block()
    }
}
