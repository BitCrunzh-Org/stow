package app.stow.api

import app.stow.api.ApiFixtures.MONDAY
import app.stow.api.ApiFixtures.TUESDAY
import app.stow.api.ApiFixtures.jsonObjectOf
import app.stow.api.ApiFixtures.roundTrip
import app.stow.domain.OccurrenceOverrides
import app.stow.domain.RemindBefore
import app.stow.domain.Task
import app.stow.domain.TaskId
import app.stow.domain.TaskType
import app.stow.domain.TimeMode
import kotlinx.datetime.LocalTime
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

/**
 * Slice 004 T-1 reminder fields on the wire (spec 004 AC-1, AC-2; plan 004
 * "Domain and API": "All new DTO fields have defaults so a phone on the slice
 * 003 build still parses the feed").
 *
 * Expected API:
 *
 *     TaskDto(..., val remindBefore: RemindBefore = RemindBefore.AT_TIME,
 *                 val ownReminder: LocalTime? = null)
 *     OccurrenceOverridesDto(..., val ownReminder: LocalTime? = null)
 *     Action.EditOccurrence(..., val ownReminder: LocalTime? = null)  // part of `overrides`
 *
 * `RemindBefore` is the domain enum, written by its name like `TaskType`
 * ("MIN_15"); the own reminder is an ISO time ("07:45"). `Task.toDto()`,
 * `TaskDto.toDomain()`, `OccurrenceOverrides.toDto()` and
 * `OccurrenceOverridesDto.toDomain()` carry both fields; mapping a fixed-time
 * task DTO with an own reminder to the domain is refused as the domain
 * refuses it.
 */
class TaskReminderFieldsDtoTest {
    private val quarterToEight = LocalTime(7, 45)

    /** The dentist at 08:30 (fixed time), reminded 15 minutes before. */
    private val dentistDto: TaskDto = ApiFixtures.fullTask.toDto().copy(remindBefore = RemindBefore.MIN_15)

    /** Laundry, open for the day, with an own reminder at 07:45. */
    private val laundryDto: TaskDto = ApiFixtures.plainTask.toDto().copy(ownReminder = quarterToEight)

    // ---------------------------------------------------------------- tasks

    @Test
    fun `AC-1 a task DTO reminds at the time and has no own reminder by default`() {
        val dto = ApiFixtures.plainTask.toDto()

        assertEquals(RemindBefore.AT_TIME, dto.remindBefore)
        assertNull(dto.ownReminder)
    }

    @Test
    fun `AC-1 a fixed-time task with each Remind choice survives the trip through JSON`() {
        RemindBefore.entries.forEach { choice ->
            val dto = dentistDto.copy(remindBefore = choice)

            assertEquals(dto, roundTrip(TaskDto.serializer(), dto), "Remind $choice")
        }
    }

    @Test
    fun `AC-1 a task open for the day with an own reminder survives the trip through JSON`() {
        val back = roundTrip(TaskDto.serializer(), laundryDto)

        assertEquals(laundryDto, back)
        assertEquals(quarterToEight, back.ownReminder)
    }

    @Test
    fun `AC-1 the reminder fields of a task are written in the pinned wire format`() {
        val dentist = jsonObjectOf(TaskDto.serializer(), dentistDto)
        val laundry = jsonObjectOf(TaskDto.serializer(), laundryDto)

        assertEquals(JsonPrimitive("MIN_15"), dentist.getValue("remindBefore"))
        assertEquals(JsonNull, dentist.getValue("ownReminder"))
        assertEquals(JsonPrimitive("AT_TIME"), laundry.getValue("remindBefore"))
        assertEquals(JsonPrimitive("07:45"), laundry.getValue("ownReminder"))
    }

    @Test
    fun `AC-1 task JSON from an older app without reminder fields reads as at the time with no own reminder`() {
        val full = jsonObjectOf(TaskDto.serializer(), laundryDto)
        val old = JsonObject(full - "remindBefore" - "ownReminder")

        val decoded = StowJson.decodeFromJsonElement(TaskDto.serializer(), old)

        assertEquals(RemindBefore.AT_TIME, decoded.remindBefore)
        assertNull(decoded.ownReminder)
        assertEquals(laundryDto.copy(ownReminder = null), decoded)
    }

    @Test
    fun `AC-1 a task with reminder fields maps to the domain and back unchanged`() {
        val dentist =
            Task.create(
                id = TaskId("task-dentist"),
                title = "Tandlæge",
                date = TUESDAY,
                type = TaskType.APPOINTMENT,
                timeMode = TimeMode.FIXED_TIME,
                time = LocalTime(8, 30),
                remindBefore = RemindBefore.MIN_60,
            )
        val laundry =
            Task.create(
                id = TaskId("task-laundry"),
                title = "Vasketøj",
                date = MONDAY,
                type = TaskType.HOUSEHOLD,
                ownReminder = quarterToEight,
            )

        listOf(dentist, laundry).forEach { task ->
            val dto = task.toDto()

            assertEquals(task.remindBefore, dto.remindBefore, task.title)
            assertEquals(task.ownReminder, dto.ownReminder, task.title)
            assertEquals(task, dto.toDomain(), task.title)
            assertEquals(task, roundTrip(TaskDto.serializer(), dto).toDomain(), task.title)
        }
    }

    @Test
    fun `AC-1 a fixed-time task DTO with an own reminder is refused when mapped to the domain`() {
        val bad = dentistDto.copy(ownReminder = quarterToEight)

        assertFailsWith<IllegalArgumentException> { bad.toDomain() }
    }

    // ---------------------------------------------------------------- AddTask and EditTask

    @Test
    fun `AC-1 AddTask and EditTask carry the reminder fields through JSON`() {
        val actions: List<Action> =
            listOf(
                Action.AddTask("r-1", dentistDto),
                Action.AddTask("r-2", laundryDto),
                Action.EditTask("r-3", dentistDto.copy(remindBefore = RemindBefore.MIN_5)),
                Action.EditTask("r-4", laundryDto.copy(ownReminder = LocalTime(18, 0))),
            )

        actions.forEach { action ->
            assertEquals(action, roundTrip(Action.serializer(), action), action.clientActionId)
        }
    }

    // ---------------------------------------------------------------- only this time

    @Test
    fun `AC-2 changed values for one time have no own reminder by default`() {
        assertNull(OccurrenceOverridesDto().ownReminder)
        assertNull(ApiFixtures.occurrenceDto.overrides)
    }

    @Test
    fun `AC-2 an occurrence with an own reminder changed for this time survives the trip through JSON`() {
        val edited = ApiFixtures.occurrenceDto.copy(overrides = OccurrenceOverridesDto(ownReminder = quarterToEight))

        val back = roundTrip(OccurrenceDto.serializer(), edited)

        assertEquals(edited, back)
        assertEquals(quarterToEight, back.overrides?.ownReminder)
    }

    @Test
    fun `AC-2 an own reminder changed for this time is written as an ISO time`() {
        val edited = ApiFixtures.occurrenceDto.copy(overrides = OccurrenceOverridesDto(ownReminder = quarterToEight))

        val overrides = jsonObjectOf(OccurrenceDto.serializer(), edited).getValue("overrides").jsonObject

        assertEquals(JsonPrimitive("07:45"), overrides.getValue("ownReminder"))
    }

    @Test
    fun `AC-2 changed values written by an older app without an own reminder read back without one`() {
        val text = """{"title":"Kun i dag","energy":null,"durationMinutes":null,"note":null}"""

        val overrides = StowJson.decodeFromString(OccurrenceOverridesDto.serializer(), text)

        assertEquals(OccurrenceOverridesDto(title = "Kun i dag"), overrides)
        assertNull(overrides.ownReminder)
    }

    @Test
    fun `AC-2 an own reminder changed for this time maps to the domain and back`() {
        val dto = OccurrenceOverridesDto(title = "Kun i dag", ownReminder = quarterToEight)

        val domain = dto.toDomain()

        assertEquals(OccurrenceOverrides(title = "Kun i dag", ownReminder = quarterToEight), domain)
        assertEquals(dto, domain.toDto())
    }

    @Test
    fun `AC-2 EditOccurrence can change only the own reminder for that time`() {
        val action =
            Action.EditOccurrence("e-1", taskId = "task-laundry", repeatDate = MONDAY, ownReminder = quarterToEight)

        assertEquals(OccurrenceOverridesDto(ownReminder = quarterToEight), action.overrides)
    }

    @Test
    fun `AC-2 EditOccurrence with an own reminder survives the trip through JSON`() {
        val action: Action =
            Action.EditOccurrence(
                "e-2",
                taskId = "task-laundry",
                repeatDate = MONDAY,
                title = "Kun i dag",
                ownReminder = quarterToEight,
            )

        val back = roundTrip(Action.serializer(), action)

        assertEquals(action, back)
        assertEquals(quarterToEight, (back as Action.EditOccurrence).ownReminder)
    }

    @Test
    fun `AC-2 EditOccurrence JSON from an older app without an own reminder reads as none`() {
        val action: Action = Action.EditOccurrence("e-3", taskId = "task-laundry", repeatDate = MONDAY, energy = 2)
        val full = jsonObjectOf(Action.serializer(), action)
        val old = JsonObject(full - "ownReminder")

        val decoded = StowJson.decodeFromJsonElement(Action.serializer(), old) as Action.EditOccurrence

        assertNull(decoded.ownReminder)
        assertEquals(action, decoded)
    }
}
