package app.stow.api

import app.stow.api.ApiFixtures.jsonObjectOf
import app.stow.api.ApiFixtures.roundTrip
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

/**
 * T-38 the pictogram of a task on the wire (spec 003 AC-52; ADR-0016: "A
 * task stores the symbol's Mulberry file name (for example `brush_teeth`) as
 * an optional field. The server only checks the format (`[a-z0-9_]{1,64}`)").
 *
 * Expected API:
 *
 *     TaskDto(..., val ownReminder: LocalTime? = null, val pictogram: String? = null)
 *
 * `pictogram` is the last field of `TaskDto` (so of `AddTask` and `EditTask`,
 * which carry a `TaskDto`), written as a plain JSON string or null. The
 * format is checked where the DTO is made (an `init` block, as for
 * `Action.PostponeReminder`), so a client value with the wrong format is
 * refused when it is read, and the server answers 400 `invalid_actions`.
 * Task JSON from an app without the field reads as no pictogram.
 */
class TaskPictogramDtoTest {
    private val laundry: TaskDto = ApiFixtures.plainTask.toDto()

    private val brushTeeth: TaskDto = laundry.copy(pictogram = "brush_teeth")

    @Test
    fun `AC-52 a task DTO has no pictogram by default`() {
        assertNull(ApiFixtures.plainTask.toDto().pictogram)
        assertNull(ApiFixtures.fullTask.toDto().pictogram)
    }

    @Test
    fun `AC-52 a task with a pictogram survives the trip through JSON`() {
        val back = roundTrip(TaskDto.serializer(), brushTeeth)

        assertEquals(brushTeeth, back)
        assertEquals("brush_teeth", back.pictogram)
    }

    @Test
    fun `AC-52 the pictogram is written as the Mulberry file name or null`() {
        val with = jsonObjectOf(TaskDto.serializer(), brushTeeth)
        val without = jsonObjectOf(TaskDto.serializer(), laundry)

        assertEquals(JsonPrimitive("brush_teeth"), with.getValue("pictogram"))
        assertEquals(JsonNull, without.getValue("pictogram"))
    }

    @Test
    fun `AC-52 the pictogram follows the reminder fields and only later fields come after it`() {
        // Slice 006 AC-1 added "subtasks" after the pictogram as the new last field.
        val keys = jsonObjectOf(TaskDto.serializer(), brushTeeth).keys.toList()

        assertEquals(listOf("ownReminder", "pictogram", "subtasks"), keys.takeLast(3))
    }

    @Test
    fun `AC-52 task JSON from an older app without the field reads as no pictogram`() {
        val full = jsonObjectOf(TaskDto.serializer(), brushTeeth)
        val old = JsonObject(full - "pictogram")

        val decoded = StowJson.decodeFromJsonElement(TaskDto.serializer(), old)

        assertNull(decoded.pictogram)
        assertEquals(laundry, decoded)
    }

    @Test
    fun `AC-52 AddTask and EditTask carry the pictogram through JSON`() {
        val add: Action = Action.AddTask("a1", brushTeeth)
        val edit: Action = Action.EditTask("e1", brushTeeth.copy(pictogram = "shower"))

        assertEquals(add, roundTrip(Action.serializer(), add))
        assertEquals(edit, roundTrip(Action.serializer(), edit))
    }

    @Test
    fun `AC-52 names of lower-case letters digits and underscores up to 64 long are accepted`() {
        val names = listOf("a", "brush_teeth", "toilet_2", "_", "9", "x".repeat(MAX_LENGTH))

        names.forEach { name ->
            assertEquals(name, laundry.copy(pictogram = name).pictogram, "pictogram $name")
        }
    }

    @Test
    fun `AC-52 a pictogram name in another format is refused`() {
        badNames.forEach { name ->
            assertFailsWith<IllegalArgumentException>("pictogram '$name'") { laundry.copy(pictogram = name) }
        }
    }

    @Test
    fun `AC-52 task JSON with a pictogram name in another format is refused when read`() {
        val full = jsonObjectOf(TaskDto.serializer(), laundry)

        badNames.forEach { name ->
            val bad = JsonObject(full + ("pictogram" to JsonPrimitive(name)))
            assertFailsWith<IllegalArgumentException>("pictogram '$name'") {
                StowJson.decodeFromJsonElement(TaskDto.serializer(), bad)
            }
        }
    }

    @Test
    fun `AC-52 an AddTask with a pictogram name in another format is refused when read`() {
        val action = jsonObjectOf(Action.serializer(), Action.AddTask("a1", laundry))
        val task = JsonObject(action.getValue("task") as JsonObject + ("pictogram" to JsonPrimitive("Brush-Teeth")))
        val bad = JsonObject(action + ("task" to task))

        assertFailsWith<IllegalArgumentException> { StowJson.decodeFromJsonElement(Action.serializer(), bad) }
    }

    @Test
    fun `AC-52 a task with a pictogram maps to the domain`() {
        val task = brushTeeth.toDomain()

        assertEquals(laundry.title, task.title)
    }

    private companion object {
        const val MAX_LENGTH = 64

        val badNames =
            listOf(
                "",
                "x".repeat(MAX_LENGTH + 1),
                "Brush_teeth",
                "brush-teeth",
                "brush teeth",
                " brush_teeth",
                "brush_teeth\n",
                "æble",
                "../secret",
                "brush.svg",
            )
    }
}
