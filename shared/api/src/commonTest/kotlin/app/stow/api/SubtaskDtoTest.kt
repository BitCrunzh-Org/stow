package app.stow.api

import app.stow.api.ApiFixtures.jsonObjectOf
import app.stow.api.ApiFixtures.roundTrip
import app.stow.domain.Subtask
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Slice 006 T-1 subtasks on the wire (spec 006 AC-1, AC-2, AC-3, AC-5; plan
 * 006 `shared/api`).
 *
 * Expected API (the plan names the types and field positions; the rest is
 * fixed here):
 *
 *     @Serializable data class SubtaskDto(val id: String, val title: String)
 *     fun Subtask.toDto(): SubtaskDto
 *     fun SubtaskDto.toDomain(): Subtask          // title trimmed
 *     TaskDto(..., val pictogram: String? = null, val subtasks: List<SubtaskDto> = emptyList())
 *     OccurrenceDto(..., val overrides: OccurrenceOverridesDto? = null,
 *                   val subtasksDone: List<String> = emptyList())
 *     Action.MarkSubtask(clientActionId: String, taskId: String, repeatDate: LocalDate,
 *                        subtaskId: String, done: Boolean)   // type name "mark_subtask"
 *
 * Validation, so that a bad list is refused when the batch is read and the
 * server answers 400 `invalid_actions` with nothing applied (AC-2), as for
 * the pictogram:
 * - `SubtaskDto` refuses in `init`, with [IllegalArgumentException], a blank
 *   id and a title whose trimmed length is not 1 to 80.
 * - `TaskDto` refuses in `init` a list of more than 20 subtasks.
 * - `TaskDto.toDomain()` trims each title and refuses two subtasks with the
 *   same id (through the domain `Task`).
 * - `Task.toDto()` and `TaskDto.toDomain()` keep the order of the list.
 *
 * `subtasksDone` holds the ids of the subtasks ticked for that occurrence
 * (AC-4, AC-5). Subtask titles are task content: never log them.
 */
class SubtaskDtoTest {
    private val laundry: TaskDto = ApiFixtures.plainTask.toDto()

    private val sortAndFold: List<SubtaskDto> =
        listOf(
            SubtaskDto(id = "s-sort", title = "Sorter tøjet"),
            SubtaskDto(id = "s-wash", title = "Start maskinen"),
            SubtaskDto(id = "s-fold", title = "Fold tøjet"),
        )

    private val withSteps: TaskDto = laundry.copy(subtasks = sortAndFold)

    private fun steps(n: Int): List<SubtaskDto> = (1..n).map { SubtaskDto("s$it", "Trin $it") }

    // ---- AC-1 the list on a task ----

    @Test
    fun `AC-1 a task DTO has no subtasks by default`() {
        assertEquals(emptyList(), ApiFixtures.plainTask.toDto().subtasks)
    }

    @Test
    fun `AC-1 subtasks are the last field of the task`() {
        val descriptor = TaskDto.serializer().descriptor

        assertEquals("subtasks", descriptor.getElementName(descriptor.elementsCount - 1))
    }

    @Test
    fun `AC-1 a task with subtasks survives the trip through JSON in order`() {
        val back = roundTrip(TaskDto.serializer(), withSteps)

        assertEquals(withSteps, back)
        assertEquals(listOf("s-sort", "s-wash", "s-fold"), back.subtasks.map { it.id })
    }

    @Test
    fun `AC-1 each subtask is written with its id and title`() {
        val json = jsonObjectOf(TaskDto.serializer(), withSteps)
        val first = (json.getValue("subtasks") as JsonArray).first() as JsonObject

        assertEquals(
            buildJsonObject {
                put("id", "s-sort")
                put("title", "Sorter tøjet")
            },
            first,
        )
    }

    @Test
    fun `AC-1 a domain task maps its subtasks to the DTO in order`() {
        val task =
            ApiFixtures.plainTask.copy(
                subtasks = listOf(Subtask("s-b", "Bbb"), Subtask("s-a", "Aaa")),
            )

        assertEquals(listOf(SubtaskDto("s-b", "Bbb"), SubtaskDto("s-a", "Aaa")), task.toDto().subtasks)
    }

    @Test
    fun `AC-1 a task DTO maps its subtasks to the domain in order`() {
        val task = withSteps.toDomain()

        assertEquals(
            listOf(
                Subtask("s-sort", "Sorter tøjet"),
                Subtask("s-wash", "Start maskinen"),
                Subtask("s-fold", "Fold tøjet"),
            ),
            task.subtasks,
        )
    }

    @Test
    fun `AC-1 a task with subtasks survives the trip from the domain through JSON and back`() {
        val task = ApiFixtures.plainTask.copy(subtasks = listOf(Subtask("s1", "Sorter"), Subtask("s2", "Vask")))

        val back = roundTrip(TaskDto.serializer(), task.toDto()).toDomain()

        assertEquals(task, back)
    }

    @Test
    fun `AC-1 a subtask title is trimmed when it is mapped to the domain`() {
        val dto = laundry.copy(subtasks = listOf(SubtaskDto("s1", "  Fold tøjet \n")))

        assertEquals(
            "Fold tøjet",
            dto
                .toDomain()
                .subtasks
                .single()
                .title,
        )
    }

    @Test
    fun `AC-1 one subtask maps to the domain and back`() {
        val dto = SubtaskDto("s-fold", "Fold tøjet")

        assertEquals(Subtask("s-fold", "Fold tøjet"), dto.toDomain())
        assertEquals(dto, dto.toDomain().toDto())
    }

    @Test
    fun `AC-1 task JSON from an older app without the field reads as no subtasks`() {
        val full = jsonObjectOf(TaskDto.serializer(), withSteps)
        val old = JsonObject(full - "subtasks")

        val decoded = StowJson.decodeFromJsonElement(TaskDto.serializer(), old)

        assertEquals(emptyList(), decoded.subtasks)
        assertEquals(laundry, decoded)
    }

    // ---- AC-2 AddTask and EditTask carry the list and refuse a bad one ----

    @Test
    fun `AC-2 AddTask and EditTask carry the subtask list through JSON`() {
        val add: Action = Action.AddTask("a1", withSteps)
        val edit: Action = Action.EditTask("e1", withSteps.copy(subtasks = sortAndFold.drop(1)))

        assertEquals(add, roundTrip(Action.serializer(), add))
        assertEquals(edit, roundTrip(Action.serializer(), edit))
    }

    @Test
    fun `AC-2 an EditTask with an empty list says the task has no subtasks any more`() {
        val edit: Action = Action.EditTask("e1", withSteps.copy(subtasks = emptyList()))

        val back = assertIs<Action.EditTask>(roundTrip(Action.serializer(), edit))

        assertEquals(emptyList(), back.task.subtasks)
    }

    @Test
    fun `AC-2 a task with 20 subtasks is accepted`() {
        assertEquals(20, laundry.copy(subtasks = steps(20)).subtasks.size)
    }

    @Test
    fun `AC-2 a task with 21 subtasks is refused`() {
        assertFailsWith<IllegalArgumentException> { laundry.copy(subtasks = steps(21)) }
    }

    @Test
    fun `AC-2 task JSON with 21 subtasks is refused when read`() {
        val json = jsonObjectOf(TaskDto.serializer(), laundry.copy(subtasks = steps(20)))
        val list = json.getValue("subtasks") as JsonArray
        val extra =
            buildJsonObject {
                put("id", "s21")
                put("title", "Trin 21")
            }
        val bad = JsonObject(json + ("subtasks" to JsonArray(list + extra)))

        assertFailsWith<IllegalArgumentException> { StowJson.decodeFromJsonElement(TaskDto.serializer(), bad) }
    }

    @Test
    fun `AC-2 subtask titles of 1 and 80 characters are accepted`() {
        assertEquals("x", SubtaskDto("s1", "x").title)
        assertEquals("a".repeat(80), SubtaskDto("s1", "a".repeat(80)).title)
    }

    @Test
    fun `AC-2 a subtask title of 80 characters with spaces around it is accepted and trimmed`() {
        val dto = SubtaskDto("s1", "  " + "a".repeat(80) + "  ")

        assertEquals("a".repeat(80), dto.toDomain().title)
    }

    @Test
    fun `AC-2 a bad subtask title is refused`() {
        badTitles.forEach { title ->
            assertFailsWith<IllegalArgumentException>("title '$title'") { SubtaskDto("s1", title) }
        }
    }

    @Test
    fun `AC-2 a subtask with a blank id is refused`() {
        assertFailsWith<IllegalArgumentException> { SubtaskDto("", "Fold tøjet") }
        assertFailsWith<IllegalArgumentException> { SubtaskDto(" ", "Fold tøjet") }
    }

    @Test
    fun `AC-2 an AddTask with a bad subtask title is refused when read`() {
        val action = jsonObjectOf(Action.serializer(), Action.AddTask("a1", withSteps))
        val task = action.getValue("task") as JsonObject
        val badList =
            JsonArray(
                (task.getValue("subtasks") as JsonArray) +
                    buildJsonObject {
                        put("id", "s-long")
                        put("title", "a".repeat(81))
                    },
            )
        val bad = JsonObject(action + ("task" to JsonObject(task + ("subtasks" to badList))))

        assertFailsWith<IllegalArgumentException> { StowJson.decodeFromJsonElement(Action.serializer(), bad) }
    }

    @Test
    fun `AC-2 an EditTask with a blank subtask title is refused when read`() {
        val action = jsonObjectOf(Action.serializer(), Action.EditTask("e1", withSteps))
        val task = action.getValue("task") as JsonObject
        val blank =
            JsonArray(
                listOf(
                    buildJsonObject {
                        put("id", "s-blank")
                        put("title", "   ")
                    },
                ),
            )
        val bad = JsonObject(action + ("task" to JsonObject(task + ("subtasks" to blank))))

        assertFailsWith<IllegalArgumentException> { StowJson.decodeFromJsonElement(Action.serializer(), bad) }
    }

    @Test
    fun `AC-2 a task DTO with two subtasks of the same id is refused when mapped to the domain`() {
        val twins = laundry.copy(subtasks = listOf(SubtaskDto("s1", "Sorter"), SubtaskDto("s1", "Vask")))

        assertFailsWith<IllegalArgumentException> { twins.toDomain() }
    }

    // ---- AC-3 MarkSubtask ----

    private val tick = Action.MarkSubtask("m1", "task-laundry", ApiFixtures.MONDAY, "s-wash", true)

    @Test
    fun `AC-3 MarkSubtask names the occurrence the subtask and whether it is done`() {
        assertEquals("m1", tick.clientActionId)
        assertEquals("task-laundry", tick.taskId)
        assertEquals(ApiFixtures.MONDAY, tick.repeatDate)
        assertEquals("s-wash", tick.subtaskId)
        assertTrue(tick.done)
    }

    @Test
    fun `AC-3 MarkSubtask survives the trip as an action when ticking and unticking`() {
        val on: Action = tick
        val off: Action = tick.copy(clientActionId = "m2", done = false)

        assertEquals(on, roundTrip(Action.serializer(), on))
        assertEquals(off, roundTrip(Action.serializer(), off))
    }

    @Test
    fun `AC-3 MarkSubtask is written with its pinned type name and fields`() {
        val json = jsonObjectOf(Action.serializer(), tick)

        assertEquals(
            buildJsonObject {
                put("type", "mark_subtask")
                put("clientActionId", "m1")
                put("taskId", "task-laundry")
                put("repeatDate", "2026-12-14")
                put("subtaskId", "s-wash")
                put("done", true)
            },
            json,
        )
    }

    @Test
    fun `AC-3 MarkSubtask is read from the JSON a client sends`() {
        val text =
            """{"type":"mark_subtask","clientActionId":"m9","taskId":"t","repeatDate":"2026-12-15",""" +
                """"subtaskId":"s1","done":false}"""

        val action = StowJson.decodeFromString(Action.serializer(), text)

        assertEquals(Action.MarkSubtask("m9", "t", LocalDate(2026, 12, 15), "s1", false), action)
    }

    // ---- AC-5 the change feed carries the list and the marks ----

    private val ticked: OccurrenceDto =
        ApiFixtures.occurrenceDto.copy(taskId = "task-laundry", subtasksDone = listOf("s-sort", "s-wash"))

    @Test
    fun `AC-5 an occurrence has no done marks by default`() {
        assertEquals(emptyList(), ApiFixtures.occurrenceDto.subtasksDone)
    }

    @Test
    fun `AC-5 the done marks are the last field of the occurrence`() {
        val descriptor = OccurrenceDto.serializer().descriptor

        assertEquals("subtasksDone", descriptor.getElementName(descriptor.elementsCount - 1))
    }

    @Test
    fun `AC-5 an occurrence with done marks survives the trip`() {
        assertEquals(ticked, roundTrip(OccurrenceDto.serializer(), ticked))
    }

    @Test
    fun `AC-5 the done marks are written as a list of subtask ids`() {
        val json = jsonObjectOf(OccurrenceDto.serializer(), ticked)

        assertEquals(JsonArray(listOf(JsonPrimitive("s-sort"), JsonPrimitive("s-wash"))), json.getValue("subtasksDone"))
    }

    @Test
    fun `AC-5 occurrence JSON from an older server without the field reads as no marks`() {
        val full = jsonObjectOf(OccurrenceDto.serializer(), ticked)
        val old = JsonObject(full - "subtasksDone")

        val decoded = StowJson.decodeFromJsonElement(OccurrenceDto.serializer(), old)

        assertEquals(emptyList(), decoded.subtasksDone)
        assertEquals(ticked.copy(subtasksDone = emptyList()), decoded)
    }

    @Test
    fun `AC-5 a change feed carries the subtask list with the task and the marks with the occurrence`() {
        val feed =
            ChangeFeed(
                cursor = 7L,
                tasks = listOf(withSteps),
                occurrences = listOf(ticked),
                moves = emptyList(),
                settings = null,
                tombstones = emptyList(),
            )

        val back = roundTrip(ChangeFeed.serializer(), feed)

        assertEquals(feed, back)
        assertEquals(sortAndFold, back.tasks.single().subtasks)
        assertEquals(listOf("s-sort", "s-wash"), back.occurrences.single().subtasksDone)
    }

    @Test
    fun `AC-5 a change feed from an older server reads as no subtasks and no marks`() {
        val feed =
            ChangeFeed(
                cursor = 7L,
                tasks = listOf(withSteps),
                occurrences = listOf(ticked),
                moves = emptyList(),
                settings = null,
                tombstones = emptyList(),
            )
        val json = jsonObjectOf(ChangeFeed.serializer(), feed)
        val task = (json.getValue("tasks") as JsonArray).single() as JsonObject
        val occurrence = (json.getValue("occurrences") as JsonArray).single() as JsonObject
        val old =
            JsonObject(
                json +
                    mapOf(
                        "tasks" to JsonArray(listOf(JsonObject(task - "subtasks"))),
                        "occurrences" to JsonArray(listOf(JsonObject(occurrence - "subtasksDone"))),
                    ),
            )

        val decoded = StowJson.decodeFromJsonElement(ChangeFeed.serializer(), old)

        assertEquals(emptyList(), decoded.tasks.single().subtasks)
        assertEquals(emptyList(), decoded.occurrences.single().subtasksDone)
    }

    private companion object {
        val badTitles =
            listOf(
                "",
                " ",
                "   \n\t",
                "a".repeat(81),
                " " + "a".repeat(81) + " ",
            )
    }
}
