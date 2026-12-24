package app.stow.client.helper

import app.stow.api.AccountDto
import app.stow.api.CancelNearNextRepeatDto
import app.stow.api.RepeatRuleDto
import app.stow.api.ResultResponse
import app.stow.api.Routes
import app.stow.api.StowJson
import app.stow.api.ViewSettingsDto
import app.stow.api.WebSessionResponse
import app.stow.api.helper.AlertSettingsDto
import app.stow.api.helper.ConnectionState
import app.stow.api.helper.DayLevelDto
import app.stow.api.helper.HelperAlertDto
import app.stow.api.helper.HelperConnectionResponse
import app.stow.api.helper.HelperDayDto
import app.stow.api.helper.HelperOccurrenceDto
import app.stow.api.helper.HelperPlan
import app.stow.api.helper.HelperTaskDto
import app.stow.client.auth.KIM
import app.stow.client.auth.accountBody
import app.stow.client.auth.resultBody
import app.stow.client.net.respondJson
import app.stow.domain.IfNotDone
import app.stow.domain.OccurrenceStatus
import app.stow.domain.PreferredTime
import app.stow.domain.Priority
import app.stow.domain.RemindBefore
import app.stow.domain.TaskType
import app.stow.domain.TimeMode
import app.stow.domain.helper.AlertKind
import app.stow.domain.helper.PermissionPreset
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockEngineConfig
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.io.IOException
import kotlin.time.Instant

/** Made-up plans as `GET /api/helper/plan` gives them; today is Monday 14 December 2026. */
object HelperPlanFixtures {
    val TODAY = LocalDate(2026, 12, 14)
    val TOMORROW = LocalDate(2026, 12, 15)

    /** A task open for the day, or at a fixed [time]. */
    fun task(
        id: String,
        time: LocalTime? = null,
        priority: Priority = Priority.NORMAL,
    ): HelperTaskDto =
        HelperTaskDto(
            id = id,
            title = "Title $id",
            date = TODAY,
            type = TaskType.HOUSEHOLD,
            timeMode = if (time == null) TimeMode.OPEN_FOR_DAY else TimeMode.FIXED_TIME,
            time = time,
            preferredTime = PreferredTime.ANY,
            durationMinutes = 30,
            anchored = false,
            priority = priority,
            energy = 2,
            restAfterMinutes = 0,
            repeat = RepeatRuleDto.None,
            cancelNearNextRepeat = CancelNearNextRepeatDto.FollowUser,
            doneBy = null,
            autoMoveOff = false,
            alertHelperAfterMinutes = null,
            ifNotDone = IfNotDone.NOTHING,
            note = null,
            remindBefore = RemindBefore.AT_TIME,
            ownReminder = null,
            pictogram = null,
        )

    /** The occurrence of [task] on [date], at the task's time. */
    fun occurrence(
        task: HelperTaskDto,
        status: OccurrenceStatus = OccurrenceStatus.PLANNED,
        date: LocalDate = TODAY,
    ) = HelperOccurrenceDto(task.id, date, date, task.time, status, moved = false, notMoved = false, overrides = null)

    fun day(date: LocalDate) = HelperDayDto(date, 4, 8, 0, 2, 6, 0, DayLevelDto.ROOM_LEFT)

    /** Today and tomorrow with [occurrences] of [tasks], for a helper with the Support preset. */
    fun plan(
        tasks: List<HelperTaskDto> = emptyList(),
        occurrences: List<HelperOccurrenceDto> = tasks.map { occurrence(it) },
    ) = HelperPlan(
        today = TODAY,
        permissions = PermissionPreset.SUPPORT.permissions.sorted(),
        tasks = tasks,
        occurrences = occurrences,
        days = listOf(day(TODAY), day(TOMORROW)),
        busy = emptyList(),
        waiting = emptyList(),
        moves = emptyList(),
        expired = emptyList(),
        viewSettings = ViewSettingsDto(),
    )

    fun alertSettings(browser: Boolean) =
        AlertSettingsDto(
            email = true,
            browser = browser,
            daily = false,
            quietStart = LocalTime(22, 0),
            quietEnd = LocalTime(7, 0),
        )

    /** An open alert about a task of its own. */
    fun alert(id: Long) =
        HelperAlertDto(
            id = id,
            kind = AlertKind.WAITING,
            taskId = "task-$id",
            repeatDate = TODAY,
            title = "Title $id",
            madeAt = Instant.parse("2026-12-14T09:00:00Z"),
        )

    fun connection(state: ConnectionState) =
        HelperConnectionResponse(
            state = state,
            nickname = if (state == ConnectionState.NONE) null else "Sara",
            permissions = PermissionPreset.SUPPORT.permissions.sorted(),
            asked = null,
            changed = null,
        )
}

/** One `GET /api/helper/plan`, at virtual time [atMillis]. */
class PlanRequest(
    val atMillis: Long,
    val ifNoneMatch: String?,
)

/**
 * A fake Stow server on the test scheduler, so the client's timeouts are virtual too. It answers as the real one:
 * the plan with an `ETag`, or an empty `304` when `If-None-Match` still fits.
 */
class FakeHelperServer(
    private val scheduler: TestCoroutineScheduler,
) {
    var account: AccountDto = KIM
    var connection = HelperPlanFixtures.connection(ConnectionState.CONNECTED)
    var plan = HelperPlanFixtures.plan()
    var offline = false

    /** Answers the plan with this status and body instead, when set. */
    var refusal: Pair<HttpStatusCode, String>? = null
    var signOutStatus = HttpStatusCode.NoContent

    /** Answers a request under `/api/helper` instead, when it gives an answer; see [ConnectingServer]. */
    var connecting: suspend (HttpRequestData) -> Pair<HttpStatusCode, String>? = { null }

    /** A plan request, or a sign-in or sign-out, decides its answer at once and gives it when its gate opens. */
    var planGate: CompletableDeferred<Unit>? = null
    var authGate: CompletableDeferred<Unit>? = null

    val planRequests = mutableListOf<PlanRequest>()
    var plansInFlight = 0
        private set
    var mostPlansInFlight = 0
        private set

    /** Whether a request for the helper's data was ever open at the same time as a sign-in or sign-out. */
    var crossedAuth = false
        private set
    private var helperInFlight = 0
    private var authInFlight = 0

    val engine =
        MockEngine(
            MockEngineConfig().apply {
                dispatcher = StandardTestDispatcher(scheduler)
                addHandler { request -> answer(request) }
            },
        )

    private suspend fun MockRequestHandleScope.answer(request: HttpRequestData): HttpResponseData {
        if (offline) throw IOException("no network")
        val path = request.url.encodedPath
        val special = if (path.startsWith("/api/helper/")) helper { connecting(request) } else null
        if (special != null) return respondJson(special.first, special.second)
        return when (path) {
            Routes.ME -> respondJson(HttpStatusCode.OK, accountBody(account))
            Routes.AUTH_SESSION -> auth(HttpStatusCode.OK, StowJson.encodeToString(WebSessionResponse(account)))
            Routes.AUTH_SIGN_OUT -> auth(signOutStatus, "")
            Routes.HELPER_CONNECTION -> helper { respondJson(HttpStatusCode.OK, StowJson.encodeToString(connection)) }
            Routes.HELPER_PLAN -> helper { planAnswer(request.headers[HttpHeaders.IfNoneMatch]) }
            else -> respondJson(HttpStatusCode.NotFound, resultBody(ResultResponse.NOT_FOUND))
        }
    }

    private suspend fun MockRequestHandleScope.auth(
        status: HttpStatusCode,
        body: String,
    ): HttpResponseData {
        authInFlight++
        noteCrossing()
        try {
            authGate?.await()
        } finally {
            authInFlight--
        }
        return respondJson(status, body)
    }

    private suspend fun <T> helper(answer: suspend () -> T): T {
        helperInFlight++
        noteCrossing()
        try {
            return answer()
        } finally {
            helperInFlight--
        }
    }

    private suspend fun MockRequestHandleScope.planAnswer(ifNoneMatch: String?): HttpResponseData {
        planRequests += PlanRequest(scheduler.currentTime, ifNoneMatch)
        plansInFlight++
        mostPlansInFlight = maxOf(mostPlansInFlight, plansInFlight)
        val refused = refusal
        val body = StowJson.encodeToString(plan)
        val etag = "\"${body.hashCode()}\""
        try {
            planGate?.await()
        } finally {
            plansInFlight--
        }
        return when {
            refused != null -> respondJson(refused.first, refused.second)
            ifNoneMatch == etag -> respond("", HttpStatusCode.NotModified, headersOf(HttpHeaders.ETag, etag))
            else -> respond(body, HttpStatusCode.OK, headersOf(HttpHeaders.ETag, etag))
        }
    }

    private fun noteCrossing() {
        if (helperInFlight > 0 && authInFlight > 0) crossedAuth = true
    }
}
