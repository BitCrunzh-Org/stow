package app.stow.server.testing

import app.stow.api.Action
import app.stow.api.ActionResult
import app.stow.api.SubtaskDto
import app.stow.api.TaskDto
import app.stow.server.testing.ActionTestSupport.postActions
import app.stow.server.testing.ActionTestSupport.results
import io.kotest.matchers.collections.shouldContainExactly
import io.ktor.server.testing.ApplicationTestBuilder
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Test fixture for spec 006 T-2 (subtasks on the server).
 *
 * Contract assumed here (for the implementer), beyond `PlanServerTest`:
 * - Migration V11 (the next free number; whichever of slice 005 and 006
 *   merges second renumbers) creates the tables `subtasks` (the list of a
 *   task, in order) and `subtask_done` (the done marks of one occurrence,
 *   keyed by account, task, repeat date and subtask id), both keyed by
 *   `account_id` and removed with the account (V1 rules).
 * - `TaskStore.get` gives the task back with its `subtasks` in the order
 *   sent, titles trimmed; `PlanStore.occurrences` gives each occurrence with
 *   `subtasksDone` (the ids of its ticked subtasks, any order).
 * - The subtask history (AC-6) is read through
 *   `TaskStore.subtaskHistory(accountId: Long, taskId: String): List<SubtaskHistoryEntry>`,
 *   oldest first, where `app.stow.server.store.SubtaskHistoryEntry` is
 *   `(subtaskId: String, change: SubtaskChange, actor: ActorDto, repeatDate: LocalDate?, madeAt: kotlin.time.Instant)`
 *   and `app.stow.server.store.SubtaskChange` is the enum
 *   `ADDED, RENAMED, REMOVED, TICKED, UNTICKED`. `repeatDate` is the
 *   occurrence for `TICKED` / `UNTICKED` and null for list changes.
 */
object SubtaskTestSupport {
    /** Subtask `s<n>` with [title]. */
    fun subtask(
        n: Int,
        title: String = "Trin $n",
    ): SubtaskDto = SubtaskDto(id = "s$n", title = title)

    /** [task] with the subtasks `s1`..`s<titles.size>` titled [titles], in that order. */
    fun withSubtasks(
        task: TaskDto,
        vararg titles: String,
    ): TaskDto = task.copy(subtasks = titles.mapIndexed { index, title -> subtask(index + 1, title) })

    /** `MarkSubtask` ticking ([done] true) or unticking subtask [subtaskId] of [taskId] on [repeatDate]. */
    fun mark(
        clientActionId: String,
        taskId: String,
        repeatDate: LocalDate,
        subtaskId: String,
        done: Boolean = true,
    ): Action = Action.MarkSubtask(clientActionId, taskId, repeatDate, subtaskId, done)

    /**
     * The JSON of [action] (an `AddTask` or `EditTask`) with its task's
     * `subtasks` replaced by [subtasks] given as raw `(id, title)` pairs, so a
     * test can send a list `TaskDto` itself would refuse to build.
     */
    fun withRawSubtasks(
        action: JsonObject,
        subtasks: List<Pair<String, String>>,
    ): JsonObject {
        val list =
            JsonArray(
                subtasks.map { (id, title) ->
                    buildJsonObject {
                        put("id", id)
                        put("title", title)
                    }
                },
            )
        val task = JsonObject((action.getValue("task") as JsonObject) + ("subtasks" to list))
        return JsonObject(action + ("task" to task))
    }

    /** Sends [actions] signed in with [bearer] and checks that every one of them is applied. */
    suspend fun ApplicationTestBuilder.shouldApply(
        bearer: String,
        vararg actions: Action,
    ) {
        postActions(bearer, *actions).results() shouldContainExactly
            actions.map { ActionResult.Applied(it.clientActionId) }
    }
}
