package app.stow.server.logging

import app.stow.server.db.Migrations
import app.stow.server.testing.ActionTestSupport.add
import app.stow.server.testing.ActionTestSupport.applied
import app.stow.server.testing.ActionTestSupport.edit
import app.stow.server.testing.ActionTestSupport.postActions
import app.stow.server.testing.ActionTestSupport.postActionsBody
import app.stow.server.testing.ActionTestSupport.results
import app.stow.server.testing.ActionTestSupport.task
import app.stow.server.testing.ChangeFeedTestSupport.getChanges
import app.stow.server.testing.FakeMailer
import app.stow.server.testing.LogCapture
import app.stow.server.testing.MutableClock
import app.stow.server.testing.PlanReadTestSupport.getPushPreview
import app.stow.server.testing.PlanReadTestSupport.getTaskMoves
import app.stow.server.testing.RequestLogSupport.UNMATCHED
import app.stow.server.testing.RequestLogSupport.requestLines
import app.stow.server.testing.RequestLogSupport.withServer
import app.stow.server.testing.RequestLogSupport.withoutDuration
import app.stow.server.testing.SessionTestSupport.getMe
import app.stow.server.testing.SessionTestSupport.patchMe
import app.stow.server.testing.SessionTestSupport.redeem
import app.stow.server.testing.SessionTestSupport.sessionToken
import app.stow.server.testing.SessionTestSupport.signOut
import app.stow.server.testing.TestDatabase
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.testing.ApplicationTestBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.jetbrains.exposed.v1.core.Table
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.junit.jupiter.api.BeforeAll
import java.time.Duration
import java.time.Instant
import kotlin.test.BeforeTest
import kotlin.test.Test

/**
 * T-11 (AC-23; design §8.5, §8.6): logs and error responses keep private
 * data out.
 *
 * What a log may hold is checked on every event that reaches the Logback root
 * logger under the production `logback.xml` (see `LogCapture`): any logger
 * (the request log, Ktor, Exposed, HikariCP, Flyway, db-scheduler, the
 * server's own), any level that configuration lets through, with message,
 * arguments, MDC and exceptions with their causes.
 *
 * Contract assumed here (for the implementer), beyond `RequestLogSupport`:
 * - An exception that escapes a route, including one a test route throws
 *   after `module` has set the server up, gets `500` with exactly the JSON
 *   body `{"result":"internal_error"}`. Neither the answer nor any log line
 *   holds the exception's message or its causes' messages (log the exception
 *   type, or nothing).
 * - The same holds when the exception is an Exposed SQL error whose message
 *   and statement hold the values it was run with: those values never reach
 *   a log line, from the server or from Exposed itself.
 *
 * Every test starts from an empty, migrated database.
 */
class PrivateLogsTest {
    companion object {
        @BeforeAll
        @JvmStatic
        fun startTestDatabase() {
            TestDatabase.target
        }

        const val EMAIL = "log.marker.k7q@example.test"
        const val EMAIL_LOCAL_PART = "log.marker.k7q"
        const val NICKNAME = "NickMarkerZt5"
        const val NEW_NICKNAME = "NickMarkerYw2"
        const val TASK_ID = "task-id-Mv39Qe"
        const val UNKNOWN_TASK_ID = "task-id-Unknown-Jr47"
        const val CLIENT_ACTION_ID = "client-action-Hw31Tg"
        const val TITLE = "TitleMarker Kx81 tandlæge"
        const val NOTE = "NoteMarker Pq62 husk kort"
        const val EDITED_TITLE = "EditedTitleMarker Bn73"
        const val EDITED_NOTE = "EditedNoteMarker Gd19"
        const val BAD_BODY = "BadBodyMarker-Zd44"
        const val BAD_EMAIL = "BadEmailMarker-Fv08"
        const val SINCE = "SinceMarker-Rb27"
        const val PATH = "PathMarker-Lc90"
        const val QUERY = "QueryMarker-Ns55"
        const val BAD_BEARER = "BadBearerMarker-Tx63aaaaaaaaaaaaaaaaaaaaaaaaaaaa"
        const val BAD_COOKIE = "BadCookieMarker-Yu71aaaaaaaaaaaaaaaaaaaaaaaaaaa"
        const val BAD_LINK_TOKEN = "BadLinkTokenMarker-Ce26aaaaaaaaaaaaaaaaaaaaa"
        const val BOOM = "ExceptionMarker Wq84 tandlæge"
        const val BOOM_CAUSE = "CauseMarker Hs52 husk kort"
        const val SQL_VALUE = "SqlValueMarker Dn36 tandlæge"
        const val BOOM_ID = "boom-id-Mp17"

        val INTERNAL_ERROR = JsonObject(mapOf("result" to JsonPrimitive("internal_error")))
    }

    private val clock = MutableClock(Instant.parse("2026-12-15T08:00:00Z"))
    private val mailer = FakeMailer()

    @BeforeTest
    fun freshDatabase() {
        TestDatabase.dropAllTables()
        Migrations.migrate(TestDatabase.dataSource())
    }

    /** What a sweep saw: every non-2xx answer by label with its body, and the tokens the server handed out. */
    private class Sweep {
        val errorBodies = mutableListOf<Pair<String, String>>()
        val secrets = mutableListOf<String>()

        suspend fun record(
            label: String,
            response: HttpResponse,
        ): HttpResponse {
            if (!response.status.isSuccess()) errorBodies += label to response.bodyAsText()
            return response
        }
    }

    private fun linkTokenFrom(mail: FakeMailer.Mail): String =
        requireNotNull(Regex("[?&]token=([A-Za-z0-9_-]+)").find(mail.body)) { "no token in the sign-in mail" }
            .groupValues[1]

    private suspend fun ApplicationTestBuilder.postLink(email: String): HttpResponse =
        client.post("/auth/link") {
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject { put("email", email) }.toString())
        }

    /** Sign-in link with an email (and with text that is not one), then redeem it with a nickname; the session. */
    private suspend fun ApplicationTestBuilder.signInSweep(sweep: Sweep): String {
        postLink(EMAIL).status shouldBe HttpStatusCode.Accepted
        val linkToken = linkTokenFrom(mailer.sent.single())
        sweep.secrets += linkToken
        sweep.record("bad email", postLink("$BAD_EMAIL not an address"))

        val session = redeem(linkToken, NICKNAME).sessionToken()
        sweep.secrets += session
        sweep.record("used link token", redeem(linkToken, NICKNAME))
        sweep.record("unknown link token", redeem(BAD_LINK_TOKEN, NICKNAME))
        return session
    }

    /** Bearer requests: add and edit a task with marker title and note; two 400s with marker text in the body. */
    private suspend fun ApplicationTestBuilder.actionsSweep(
        sweep: Sweep,
        session: String,
    ) {
        postActions(session, add(CLIENT_ACTION_ID, task(TASK_ID, title = TITLE, note = NOTE)))
            .results() shouldContainExactly listOf(applied(CLIENT_ACTION_ID))
        postActions(session, edit("edit-1", task(TASK_ID, title = EDITED_TITLE, note = EDITED_NOTE)))
            .results() shouldContainExactly listOf(applied("edit-1"))
        val badAction = """{"actions": [{"type": "NoSuchAction", "title": "$BAD_BODY"}]}"""
        sweep.record("bad action", postActionsBody(session, badAction)).status shouldBe HttpStatusCode.BadRequest
        sweep.record("not json", postActionsBody(session, "{ $BAD_BODY")).status shouldBe HttpStatusCode.BadRequest
    }

    /** The change feed (its answer holds the task text) with and without since=, task moves, the push preview. */
    private suspend fun ApplicationTestBuilder.readsSweep(
        sweep: Sweep,
        session: String,
    ) {
        getChanges(session).status shouldBe HttpStatusCode.OK
        sweep.record("bad since", getChanges(session, since = SINCE))
        getTaskMoves(session, TASK_ID).status shouldBe HttpStatusCode.OK
        sweep.record("unknown task", getTaskMoves(session, UNKNOWN_TASK_ID)).status shouldBe HttpStatusCode.NotFound
        getPushPreview(session).status shouldBe HttpStatusCode.OK
    }

    /** Cookie requests on the account; 401s with marker credentials; a 404 with a marker path and query. */
    private suspend fun ApplicationTestBuilder.accountSweep(
        sweep: Sweep,
        session: String,
    ) {
        getMe(cookie = session).status shouldBe HttpStatusCode.OK
        patchMe("""{"nickname": "$NEW_NICKNAME"}""", cookie = session).status shouldBe HttpStatusCode.OK
        val tooLong = "$BAD_BODY${"x".repeat(200)}"
        sweep.record("bad nickname", patchMe("""{"nickname": "$tooLong"}""", bearer = session))

        sweep.record("bad bearer", getMe(bearer = BAD_BEARER)).status shouldBe HttpStatusCode.Unauthorized
        sweep.record("bad cookie", getMe(cookie = BAD_COOKIE)).status shouldBe HttpStatusCode.Unauthorized
        sweep.record("unmatched", client.get("/api/$PATH?q=$QUERY")).status shouldBe HttpStatusCode.NotFound
        signOut(cookie = session).status.isSuccess() shouldBe true
    }

    private val logMarkers =
        listOf(
            EMAIL,
            EMAIL_LOCAL_PART,
            NICKNAME,
            NEW_NICKNAME,
            TASK_ID,
            UNKNOWN_TASK_ID,
            CLIENT_ACTION_ID,
            TITLE,
            NOTE,
            EDITED_TITLE,
            EDITED_NOTE,
            "Kx81",
            "Pq62",
            "Bn73",
            "Gd19",
            BAD_BODY,
            BAD_EMAIL,
            SINCE,
            PATH,
            QUERY,
            BAD_BEARER,
            BAD_COOKIE,
            BAD_LINK_TOKEN,
        )

    private val taskText = listOf(TITLE, NOTE, EDITED_TITLE, EDITED_NOTE, BAD_BODY, BAD_EMAIL, "Kx81", "Pq62")

    @Test
    fun `AC-23 no log line holds an email, token, nickname, task text, task id, query value or body`() {
        val sweep = Sweep()
        LogCapture().use { logs ->
            // With the scheduler polling, so db-scheduler's own logging is part of the sweep.
            withServer(clock, mailer, jobsPollingInterval = Duration.ofMillis(100)) {
                val session = signInSweep(sweep)
                actionsSweep(sweep, session)
                readsSweep(sweep, session)
                accountSweep(sweep, session)
            }
            withClue("the request log was written") {
                val lines = logs.requestLines().map(::withoutDuration)
                lines shouldContain "POST /auth/link 202"
                lines shouldContain "POST /api/actions 200"
                lines shouldContain "GET /api/tasks/{id}/moves 200"
                lines shouldContain "GET $UNMATCHED 404"
            }
            val captured = logs.text()
            (logMarkers + sweep.secrets).forEach { marker ->
                withClue("log holds $marker") { captured shouldNotContain marker }
            }
        }
    }

    @Test
    fun `AC-23 no error answer echoes task text`() {
        val sweep = Sweep()
        withServer(clock, mailer) {
            val session = signInSweep(sweep)
            actionsSweep(sweep, session)
            readsSweep(sweep, session)
            accountSweep(sweep, session)
        }
        withClue("error answers seen") { sweep.errorBodies.size shouldBe 11 }
        sweep.errorBodies.forEach { (label, body) ->
            taskText.forEach { marker -> withClue("$label answer holds $marker") { body shouldNotContain marker } }
        }
    }

    @Test
    fun `AC-23 an unexpected exception in a route gets a fixed 500 that does not echo its message`() {
        LogCapture().use { logs ->
            withServer(clock, testRoutes = { get("/test/boom/{id}") { throw boom() } }) {
                val response = client.get("/test/boom/$BOOM_ID")
                response.status shouldBe HttpStatusCode.InternalServerError
                val body = response.bodyAsText()
                body shouldNotContain "Wq84"
                body shouldNotContain "Hs52"
                Json.parseToJsonElement(body) shouldBe INTERNAL_ERROR
            }
            logs.requestLines().map(::withoutDuration) shouldContainExactly listOf("GET /test/boom/{id} 500")
        }
    }

    @Test
    fun `AC-23 no log line holds the message of an unexpected exception or its cause`() {
        LogCapture().use { logs ->
            withServer(clock, testRoutes = { get("/test/boom/{id}") { throw boom() } }) {
                client.get("/test/boom/$BOOM_ID").status shouldBe HttpStatusCode.InternalServerError
            }
            val captured = logs.text()
            listOf(BOOM, BOOM_CAUSE, "Wq84", "Hs52", BOOM_ID).forEach { marker ->
                withClue("log holds $marker") { captured shouldNotContain marker }
            }
        }
    }

    @Test
    fun `AC-23 an exception in a route that got task text in its body gets the fixed 500 and logs none of it`() {
        LogCapture().use { logs ->
            withServer(clock, testRoutes = { post("/test/boom") { throw boom() } }) {
                val response =
                    client.post("/test/boom") {
                        contentType(ContentType.Application.Json)
                        setBody("""{"title": "$TITLE"}""")
                    }
                response.status shouldBe HttpStatusCode.InternalServerError
                Json.parseToJsonElement(response.bodyAsText()) shouldBe INTERNAL_ERROR
            }
            val captured = logs.text()
            listOf(BOOM, BOOM_CAUSE, "Wq84", "Hs52", TITLE, "Kx81").forEach { marker ->
                withClue("log holds $marker") { captured shouldNotContain marker }
            }
        }
    }

    /** A table only this test uses; [freshDatabase] drops it again. */
    private object LogProbe : Table("log_probe") {
        val title = varchar("title", 200)
        override val primaryKey = PrimaryKey(title)
    }

    @Test
    fun `AC-23 a database error does not put the values it was run with into the log or the answer`() {
        TestDatabase.connect().use { connection ->
            connection.createStatement().use {
                it.execute("CREATE TABLE log_probe (title VARCHAR(200) NOT NULL PRIMARY KEY)")
            }
        }
        val database = Database.connect(TestDatabase.dataSource())
        var failure: Throwable? = null
        val duplicateInsert: suspend () -> Unit = {
            withContext(Dispatchers.IO) {
                try {
                    transaction(database) {
                        LogProbe.insert { it[title] = SQL_VALUE }
                        LogProbe.insert { it[title] = SQL_VALUE }
                    }
                } catch (e: Exception) {
                    failure = e
                    throw e
                }
            }
        }
        LogCapture().use { logs ->
            withServer(clock, testRoutes = { post("/test/sql") { duplicateInsert() } }) {
                val response = client.post("/test/sql")
                response.status shouldBe HttpStatusCode.InternalServerError
                val body = response.bodyAsText()
                body shouldNotContain "Dn36"
                Json.parseToJsonElement(body) shouldBe INTERNAL_ERROR
            }
            withClue("precondition: the database error holds the value") {
                failure shouldNotBe null
                generateSequence(failure) { it.cause }.joinToString { it.toString() } shouldContain "Dn36"
            }
            val captured = logs.text()
            withClue("log holds the value") { captured shouldNotContain "Dn36" }
        }
    }

    private fun boom(): Exception = IllegalStateException(BOOM, IllegalArgumentException(BOOM_CAUSE))
}
