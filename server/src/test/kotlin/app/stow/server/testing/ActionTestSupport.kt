package app.stow.server.testing

import app.stow.api.Action
import app.stow.api.ActionResult
import app.stow.api.CancelNearNextRepeatDto
import app.stow.api.RejectReason
import app.stow.api.RepeatRuleDto
import app.stow.api.StowJson
import app.stow.api.TaskDto
import app.stow.domain.IfNotDone
import app.stow.domain.PreferredTime
import app.stow.domain.Priority
import app.stow.domain.TaskType
import app.stow.domain.TimeMode
import app.stow.server.store.TaskStore
import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.ApplicationTestBuilder
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.jetbrains.exposed.v1.jdbc.Database

/**
 * Test fixture for T-6 (AC-13, AC-14, AC-15 task actions, AC-16): sending
 * action batches to `POST /api/actions` and reading the stored tasks.
 *
 * The HTTP contract these helpers assume is described on `ActionsRouteTest`.
 */
object ActionTestSupport {
    const val PATH = "/api/actions"

    private val database: Database by lazy { Database.connect(TestDatabase.dataSource()) }

    /** The task store the implementer provides (plan 002 `store`): every read is scoped by account. */
    val tasks: TaskStore by lazy { TaskStore(database) }

    /** The id of the account with [email]. */
    fun accountIdOf(email: String): Long =
        SessionTestSupport.query("SELECT id FROM accounts WHERE email = ?", email) { it.getLong(1) }.single()

    /** A simple one-off task with [id] and [title]. */
    fun task(
        id: String,
        title: String = "Task $id",
        note: String? = null,
        energy: Int = 2,
    ): TaskDto =
        TaskDto(
            id = id,
            title = title,
            date = LocalDate(2026, 12, 16),
            type = TaskType.OTHER,
            timeMode = TimeMode.OPEN_FOR_DAY,
            time = null,
            preferredTime = PreferredTime.ANY,
            durationMinutes = 30,
            anchored = false,
            priority = Priority.NORMAL,
            energy = energy,
            restAfterMinutes = 0,
            repeat = RepeatRuleDto.None,
            cancelNearNextRepeat = CancelNearNextRepeatDto.FollowUser,
            doneBy = null,
            autoMoveOff = false,
            alertHelperAfterMinutes = null,
            ifNotDone = IfNotDone.NOTHING,
            private = false,
            note = note,
        )

    /** A task where every field differs from [task]'s defaults, so a lost field shows up. */
    fun fullTask(id: String): TaskDto =
        TaskDto(
            id = id,
            title = "Tandlæge – Østergade 7",
            date = LocalDate(2026, 12, 17),
            type = TaskType.APPOINTMENT,
            timeMode = TimeMode.FIXED_TIME,
            time = LocalTime(9, 45),
            preferredTime = PreferredTime.MORNING,
            durationMinutes = 75,
            anchored = true,
            priority = Priority.HIGH,
            energy = 3,
            restAfterMinutes = 20,
            repeat = RepeatRuleDto.Weekdays(listOf(DayOfWeek.MONDAY, DayOfWeek.THURSDAY)),
            cancelNearNextRepeat = CancelNearNextRepeatDto.Days(2),
            doneBy = LocalDate(2026, 12, 20),
            autoMoveOff = true,
            alertHelperAfterMinutes = 45,
            ifNotDone = IfNotDone.TELL_HELPER,
            private = true,
            note = "Husk kort\nog ✓ papirer",
        )

    /** [fullTask] with every changeable field changed again. */
    fun fullTaskEdited(id: String): TaskDto =
        TaskDto(
            id = id,
            title = "Vaske gulv",
            date = LocalDate(2026, 12, 18),
            type = TaskType.HOUSEHOLD,
            timeMode = TimeMode.OPEN_FOR_DAY,
            time = null,
            preferredTime = PreferredTime.EVENING,
            durationMinutes = 40,
            anchored = false,
            priority = Priority.LOW,
            energy = 1,
            restAfterMinutes = 0,
            repeat = RepeatRuleDto.EveryNDays(10),
            cancelNearNextRepeat = CancelNearNextRepeatDto.Off,
            doneBy = null,
            autoMoveOff = false,
            alertHelperAfterMinutes = null,
            ifNotDone = IfNotDone.SUGGEST_FOLLOW_UP,
            private = false,
            note = null,
        )

    fun add(
        clientActionId: String,
        task: TaskDto,
    ): Action = Action.AddTask(clientActionId, task)

    fun edit(
        clientActionId: String,
        task: TaskDto,
    ): Action = Action.EditTask(clientActionId, task)

    fun delete(
        clientActionId: String,
        taskId: String,
    ): Action = Action.DeleteTask(clientActionId, taskId)

    fun applied(clientActionId: String): ActionResult = ActionResult.Applied(clientActionId)

    fun rejected(
        clientActionId: String,
        reason: RejectReason,
    ): ActionResult = ActionResult.Rejected(clientActionId, reason)

    /** One action as JSON in the shared format, so a test can break one field of it. */
    fun actionJson(action: Action): JsonObject = StowJson.encodeToJsonElement(Action.serializer(), action).jsonObject

    /** [actionJson] with [key] set to [value]. */
    fun JsonObject.with(
        key: String,
        value: JsonElement,
    ): JsonObject = JsonObject(this + (key to value))

    /** The request body `{"actions": [...]}` for [actions]. */
    fun batchJson(actions: List<JsonElement>): String {
        val batch = buildJsonObject { put("actions", JsonArray(actions)) }
        return batch.toString()
    }

    fun batchOf(actions: List<Action>): String = batchJson(actions.map(::actionJson))

    /** `POST /api/actions` with [actions] as `{"actions": [...]}`, signed in with [bearer]. */
    suspend fun ApplicationTestBuilder.postActions(
        bearer: String?,
        vararg actions: Action,
    ): HttpResponse = postActionsBody(bearer, batchOf(actions.toList()))

    /** `POST /api/actions` with a raw JSON [body]. */
    suspend fun ApplicationTestBuilder.postActionsBody(
        bearer: String?,
        body: String,
    ): HttpResponse =
        client.post(PATH) {
            contentType(ContentType.Application.Json)
            bearer?.let { header(HttpHeaders.Authorization, "Bearer $it") }
            setBody(body)
        }

    /** The `results` list of a `200` answer, in the order the server gave them. */
    suspend fun HttpResponse.results(): List<ActionResult> {
        withClue("status of POST $PATH") { status shouldBe HttpStatusCode.OK }
        val results =
            StowJson
                .parseToJsonElement(bodyAsText())
                .jsonObject
                .getValue("results")
                .jsonArray
        return StowJson.decodeFromJsonElement(ListSerializer(ActionResult.serializer()), results)
    }
}
