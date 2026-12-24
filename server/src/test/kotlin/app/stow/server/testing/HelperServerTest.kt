package app.stow.server.testing

import app.stow.api.Action
import app.stow.api.ReminderSettingsDto
import app.stow.api.StowJson
import app.stow.api.helper.HelperActivityDto
import app.stow.api.helper.HelperActivityResponse
import app.stow.api.helper.HelperPlan
import app.stow.domain.FollowUpLevel
import app.stow.domain.OccurrenceStatus
import app.stow.domain.helper.Permission
import app.stow.domain.helper.PermissionPreset
import app.stow.server.helper.ConnectResult
import app.stow.server.helper.CreateInvitationResult
import app.stow.server.helper.HelperConnection
import app.stow.server.helper.HelperConnections
import app.stow.server.helper.HelperInvitations
import app.stow.server.helper.RedeemInvitationResult
import app.stow.server.testing.ActionTestSupport.accountIdOf
import app.stow.server.testing.ActionTestSupport.batchOf
import app.stow.server.testing.HelperWebTestSupport.send
import app.stow.server.testing.PlanTestSupport.D
import app.stow.server.testing.SessionTestSupport.signIn
import app.stow.server.testing.SubtaskTestSupport.shouldApply
import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.server.routing.HttpMethodRouteSelector
import io.ktor.server.routing.PathSegmentConstantRouteSelector
import io.ktor.server.routing.PathSegmentParameterRouteSelector
import io.ktor.server.routing.Routing
import io.ktor.server.routing.RoutingNode
import io.ktor.server.routing.getAllRoutes
import io.ktor.server.testing.ApplicationTestBuilder
import kotlinx.datetime.LocalDate
import org.jetbrains.exposed.v1.jdbc.Database

/**
 * Base for the tests of what a helper gets (spec 005 T-4): a user with a plan
 * as in `PlanServerTest` and a helper connected to them, both signed in.
 *
 * Contract assumed here (for the implementer), as the plan names `HelperPlan`,
 * `DayShare` and the route but not their fields. In `app.stow.api.helper`,
 * all `@Serializable`, none with a `private` field:
 *
 *     data class HelperPlan(
 *         val today: LocalDate,                      // in the user's time zone; UTC before plan settings
 *         val permissions: List<Permission>,         // what holds now, in enum order
 *         val tasks: List<HelperTaskDto>,            // shared tasks only
 *         val occurrences: List<HelperOccurrenceDto>, // from today on, also after [days]; never waiting
 *         val days: List<HelperDayDto>,              // today to the look-ahead limit; empty before plan settings
 *         val busy: List<HelperBusyDto>,
 *         val waiting: List<HelperWaitingDto>?,      // null without SEE_HISTORY
 *         val moves: List<HelperMoveDto>?,           // null without SEE_HISTORY; oldest first
 *         val expired: List<HelperExpiredDto>,       // T-13; as on the phone: Expired and Cancelled, 30 days back
 *         val viewSettings: ViewSettingsDto,
 *         val planSettings: PlanSettingsDto? = null, // T-14; null before plan settings, and unless CHANGE_CAPACITY
 *                                                    // or CHANGE_SETTINGS is in force. Its busy: the shared blocks
 *                                                    // only with CHANGE_CAPACITY, else every block as in [busy], a
 *                                                    // private one without title and with private = false
 *         val reminderSettings: ReminderSettingsDto? = null, // T-14; null without CHANGE_SETTINGS
 *         val statistics: List<HelperEndedDto>? = null, // T-18; null without SEE_HISTORY; by date, then task id
 *         val alerts: List<HelperAlertDto>? = null,  // T-20; see HelperAlertsServerTest
 *         val sliding: List<HelperSlidingDto>? = null, // T-21; see HelperSlidingRouteTest
 *         val alertSettings: AlertSettingsDto? = null, // T-22; see HelperAlertSettingsRouteTest
 *         val toTell: List<Long> = emptyList(),      // T-23; see HelperToTellRouteTest
 *         val askFirst: Boolean = false,             // T-16; this and the next: see HelperProposalsServerTest
 *         val proposals: List<HelperProposalDto> = emptyList(),
 *         val slidingQuestions: List<HelperSlidingQuestionDto> = emptyList(), // T-24; see HelperSlidingAnswerRouteTest
 *     )
 *     // HelperTaskDto: every field of TaskDto but `private` and `addedBy`, and `addedByHelper`. T-29 adds `subtasks`,
 *     // and `subtasksDone: List<String> = emptyList()` to the three with overrides; see HelperSubtasksRouteTest
 *     data class HelperOccurrenceDto(
 *         val taskId: String, val repeatDate: LocalDate, val date: LocalDate, val time: LocalTime?,
 *         val status: OccurrenceStatus, val moved: Boolean, val notMoved: Boolean,
 *         val overrides: OccurrenceOverridesDto?,
 *     )
 *     data class HelperDayDto(
 *         val date: LocalDate, val energy: Int, val energyLimit: Int, val privateEnergy: Int,
 *         val tasks: Int, val taskLimit: Int, val privateTasks: Int, val level: DayLevelDto,
 *     )
 *     enum class DayLevelDto { ROOM_LEFT, FULL, OVER }
 *     // HelperBusyDto: every field of BusyBlockDto but `private`; title null for a private block. T-14 adds
 *     // `mayChange: Boolean = false`: the helper holds CHANGE_CAPACITY now and the block is not private
 *     data class HelperWaitingDto(
 *         val taskId: String, val repeatDate: LocalDate, val waitingSince: LocalDateTime?,
 *         val overrides: OccurrenceOverridesDto?, val handled: Boolean = false, // T-21; see HelperHandledRouteTest
 *     )
 *     data class HelperExpiredDto(                    // reason: DONE_BY_PASSED, or why it was cancelled
 *         val taskId: String, val repeatDate: LocalDate, val date: LocalDate, val reason: HelperMoveReasonDto,
 *         val overrides: OccurrenceOverridesDto?,
 *     )
 *     data class HelperEndedDto(                      // T-18; one time of a shared task that counts in statistics
 *         val taskId: String, val date: LocalDate,   // the day it stood on when it ended
 *         val done: Boolean, val moves: Int,         // CompletionStats.countsAsDone(status); its moveCount
 *     )
 *     data class HelperMoveDto(
 *         val id: Long, val taskId: String, val fromDate: LocalDate, val fromTime: LocalTime?,
 *         val to: MoveTargetDto, val reason: HelperMoveReasonDto, val actor: ActorDto, val madeAt: Instant,
 *     )
 *     data class HelperMoveReasonDto(
 *         val kind: HelperMoveReasonKind,
 *         val nextDate: LocalDate? = null,           // NEAR_NEXT_REPEAT only
 *         val taskId: String? = null,                // MADE_ROOM_FOR a shared task; null is "another task"
 *     )
 *     // HelperMoveReasonKind: AUTOMATIC, PUSH, BY_HAND, UNDO, NEXT_REPEAT_ARRIVED, DONE_BY_PASSED,
 *     // NEAR_NEXT_REPEAT, POSTPONED, MADE_ROOM_FOR
 *
 * `GET /api/helper/plan` answers `200` with it and an `ETag` made from the
 * answer itself, or `304` when `If-None-Match` still fits. Lists have a fixed
 * order, so the same plan gives the same answer.
 */
abstract class HelperServerTest : PlanServerTest() {
    companion object {
        const val PLAN = "/api/helper/plan"
        const val HELPER_ACTIONS = "/api/helper/actions"
        const val HELPER_PUSH_PREVIEW = "/api/helper/push-preview"
        const val HELPER_EMAIL = "helper@example.test"
        val SEE_ONLY = PermissionPreset.SEE_ONLY.permissions
        val WITHOUT_HISTORY = setOf(Permission.SEE_PLAN)
    }

    private val database by lazy { Database.connect(TestDatabase.dataSource()) }
    private val invitations by lazy { HelperInvitations(database, clock) }
    protected val connections by lazy { HelperConnections(database, clock) }

    /** Signs in a helper and connects them to [user] with [permissions]; the helper's session token. */
    protected suspend fun ApplicationTestBuilder.helperOf(
        user: User,
        permissions: Set<Permission> = SEE_ONLY,
        asked: Set<Permission>? = null,
        email: String = HELPER_EMAIL,
    ): String {
        val token = signIn(email, clock)
        connect(user, permissions, asked, email)
        return token
    }

    /** Connects the signed-in helper to [user]; with [asked] the connection waits for the user. */
    protected fun connect(
        user: User,
        permissions: Set<Permission> = SEE_ONLY,
        asked: Set<Permission>? = null,
        email: String = HELPER_EMAIL,
    ): HelperConnection {
        val helperId = accountIdOf(email)
        val invitation =
            invitations.create(user.id, permissions).shouldBeInstanceOf<CreateInvitationResult.Created>()
        val offer =
            invitations
                .redeem(invitation.token, invitation.code, helperId)
                .shouldBeInstanceOf<RedeemInvitationResult.Offered>()
        return connections
            .connect(offer.invitationId, helperId, asked)
            .shouldBeInstanceOf<ConnectResult.Connected>()
            .connection
    }

    protected fun execute(sql: String) {
        TestDatabase.connect().use { connection -> connection.createStatement().use { it.executeUpdate(sql) } }
    }

    /** Puts the occurrences of [taskId] on the waiting list, as the planner does when nothing fits. */
    protected fun putOnWaitingList(taskId: String) =
        execute(
            "UPDATE occurrences SET status = 'WAITING', waiting_since = '2026-12-14 22:00:00' " +
                "WHERE task_id = '$taskId'",
        )

    /** Sets the follow-up level of [user] to None, with an open question on [D] about each of the one-off [taskIds]. */
    protected suspend fun ApplicationTestBuilder.askAboutSliding(
        user: User,
        vararg taskIds: String,
    ) {
        val none = ReminderSettingsDto(followUp = FollowUpLevel.NONE)
        shouldApply(user.token, Action.UpdateReminderSettings("setup-level-none", none))
        taskIds.forEach { signalSliding(user, it, D) }
    }

    /** Stores that [taskId] of [user] has moved three times, with the planner's signal of it on [date]. */
    protected fun signalSliding(
        user: User,
        taskId: String,
        date: LocalDate,
    ) {
        execute("UPDATE occurrences SET move_count = 3 WHERE task_id = '$taskId'")
        execute(
            "INSERT INTO signals (account_id, task_id, kind, signal_date, created_at) " +
                "VALUES (${user.id}, '$taskId', 'KEEPS_SLIDING', '$date', '2026-12-15 08:00:00')",
        )
    }

    /** Takes [taskId] out of the plan on [date]: [status] is EXPIRED or CANCELLED. */
    protected fun putOnExpiredList(
        taskId: String,
        date: LocalDate,
        status: OccurrenceStatus = OccurrenceStatus.EXPIRED,
    ) = execute("UPDATE occurrences SET status = '$status', planned_date = '$date' WHERE task_id = '$taskId'")

    /** Stores that [taskId] of [user] moved from D to D+1 to make room for [madeRoomFor]. */
    protected fun storeMadeRoomMove(
        user: User,
        taskId: String,
        madeRoomFor: String,
    ) = execute(
        "INSERT INTO moves " +
            "(account_id, task_id, from_date, to_kind, to_date, reason, reason_task_id, actor, made_at) VALUES " +
            "(${user.id}, '$taskId', '2026-12-15', 'SLOT', '2026-12-16', 'MADE_ROOM_FOR', '$madeRoomFor', " +
            "'PLANNER', '2026-12-15 07:00:00')",
    )

    /** `POST /api/helper/actions` with [actions], in the body the phone sends to `/api/actions`. */
    protected suspend fun ApplicationTestBuilder.postAsHelper(
        bearer: String,
        vararg actions: Action,
    ): HttpResponse = send(HttpMethod.Post, HELPER_ACTIONS, batchOf(actions.toList()), bearer = bearer)

    /** The user's own list of what their helper did, newest first. */
    protected suspend fun ApplicationTestBuilder.activityOf(user: User): List<HelperActivityDto> {
        val answer = send(HttpMethod.Get, "/api/helpers/activity", bearer = user.token)
        return StowJson.decodeFromString(HelperActivityResponse.serializer(), answer.bodyAsText()).entries
    }

    /** Sets what the helper may do, as a change by the user does. */
    protected fun allow(permissions: Set<Permission>) =
        execute("UPDATE helper_connections SET permissions = '${permissions.joinToString(",") { it.name }}'")

    protected suspend fun ApplicationTestBuilder.getPlan(
        bearer: String?,
        ifNoneMatch: String? = null,
    ): HttpResponse =
        client.get(PLAN) {
            bearer?.let { header(HttpHeaders.Authorization, "Bearer $it") }
            ifNoneMatch?.let { header(HttpHeaders.IfNoneMatch, it) }
        }

    protected suspend fun ApplicationTestBuilder.helperPlan(bearer: String): HelperPlan = getPlan(bearer).plan()

    protected suspend fun HttpResponse.plan(): HelperPlan {
        withClue("status of GET $PLAN") { status shouldBe HttpStatusCode.OK }
        return StowJson.decodeFromString(HelperPlan.serializer(), bodyAsText())
    }

    /** One route the server serves, such as `GET /api/tasks/{id}/moves`. */
    protected data class ServedRoute(
        val method: String,
        val path: String,
    ) {
        val isForHelpers get() = path == "/api/helper" || path.startsWith("/api/helper/")

        override fun toString() = "$method $path"
    }

    /** Every route in this routing tree, read from the tree so that later routes are found too. */
    protected fun Routing.servedRoutes(): List<ServedRoute> =
        (this as RoutingNode).getAllRoutes().map { route ->
            val selectors =
                generateSequence(route) { it.parent }
                    .map { it.selector }
                    .toList()
                    .asReversed()
            val segments =
                selectors.filter {
                    it is PathSegmentConstantRouteSelector || it is PathSegmentParameterRouteSelector
                }
            val method =
                selectors
                    .filterIsInstance<HttpMethodRouteSelector>()
                    .lastOrNull()
                    ?.method
                    ?.value ?: "GET"
            ServedRoute(method, "/" + segments.joinToString("/"))
        }
}
