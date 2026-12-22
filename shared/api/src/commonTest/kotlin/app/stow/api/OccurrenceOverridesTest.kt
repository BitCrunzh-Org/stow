package app.stow.api

import app.stow.api.ApiFixtures.MONDAY
import app.stow.api.ApiFixtures.TUESDAY
import app.stow.api.ApiFixtures.jsonObjectOf
import app.stow.api.ApiFixtures.roundTrip
import app.stow.domain.Energy
import app.stow.domain.Occurrence
import app.stow.domain.OccurrenceOverrides
import app.stow.domain.TaskId
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.minutes

/**
 * T-35 per-occurrence edits on the wire (spec 003 AC-48; plan 003
 * "Per-occurrence edits"; OQ-4 (b) #73): the values changed for one time of a
 * repeating task travel in [OccurrenceDto.overrides].
 *
 * Expected API (plan.md names the DTO; the domain shape is the test-writer's
 * choice, see the T-35 report):
 *
 *     @Serializable data class OccurrenceOverridesDto(
 *         val title: String? = null, val energy: Int? = null,
 *         val durationMinutes: Int? = null, val note: String? = null)
 *     OccurrenceDto(..., val overrides: OccurrenceOverridesDto? = null)
 *
 *     // app.stow.domain
 *     data class OccurrenceOverrides(
 *         val title: String? = null, val energy: Energy? = null,
 *         val duration: Duration? = null, val note: String? = null)
 *     Occurrence(..., val overrides: OccurrenceOverrides? = null)
 *
 * A null field means "same as the series". `OccurrenceDto.toDomain()` and
 * `Occurrence.toDto(id, repeatDate)` carry the overrides both ways; like
 * `TaskDto.toDomain()`, mapping refuses an energy outside 1 to 3.
 */
class OccurrenceOverridesTest {
    private val allChanged =
        OccurrenceOverridesDto(
            title = "Tandlæge – tag bussen",
            energy = 3,
            durationMinutes = 90,
            note = "Husk sygesikringskortet",
        )

    private val edited = ApiFixtures.occurrenceDto.copy(overrides = allChanged)

    @Test
    fun `AC-48 an occurrence with every field changed for this time survives the trip through JSON`() {
        val back = roundTrip(OccurrenceDto.serializer(), edited)

        assertEquals(edited, back)
        assertEquals(allChanged, back.overrides)
    }

    @Test
    fun `AC-48 an occurrence with only its energy changed keeps the other fields as the series`() {
        val onlyEnergy = ApiFixtures.occurrenceDto.copy(overrides = OccurrenceOverridesDto(energy = 1))

        val back = roundTrip(OccurrenceDto.serializer(), onlyEnergy)

        val expected = OccurrenceOverridesDto(title = null, energy = 1, durationMinutes = null, note = null)
        assertEquals(expected, back.overrides)
    }

    @Test
    fun `AC-48 the changed values are written in the pinned wire format`() {
        val json = jsonObjectOf(OccurrenceDto.serializer(), edited).getValue("overrides").jsonObject

        val expected =
            StowJson.parseToJsonElement(
                """{"title":"Tandlæge – tag bussen","energy":3,"durationMinutes":90,""" +
                    """"note":"Husk sygesikringskortet","ownReminder":null}""",
            )
        assertEquals(expected, json)
    }

    @Test
    fun `AC-48 changed values written by a client with only some fields are read back with the rest empty`() {
        val text = """{"durationMinutes":15}"""

        val overrides = StowJson.decodeFromString(OccurrenceOverridesDto.serializer(), text)

        assertEquals(OccurrenceOverridesDto(durationMinutes = 15), overrides)
        assertNull(overrides.title)
        assertNull(overrides.energy)
        assertNull(overrides.note)
    }

    @Test
    fun `AC-48 an occurrence DTO has no changed values by default`() {
        assertNull(ApiFixtures.occurrenceDto.overrides)
    }

    @Test
    fun `AC-48 occurrence JSON without changed values decodes as an occurrence without them`() {
        val full = jsonObjectOf(OccurrenceDto.serializer(), edited)
        val withoutField = JsonObject(full - "overrides")

        val decoded = StowJson.decodeFromJsonElement(OccurrenceDto.serializer(), withoutField)

        assertNull(decoded.overrides)
        assertEquals(edited.copy(overrides = null), decoded)
    }

    @Test
    fun `AC-48 occurrence JSON with null changed values decodes as an occurrence without them`() {
        val full = jsonObjectOf(OccurrenceDto.serializer(), edited)
        val nullField = JsonObject(full + ("overrides" to JsonNull))

        assertNull(StowJson.decodeFromJsonElement(OccurrenceDto.serializer(), nullField).overrides)
    }

    @Test
    fun `AC-48 a DTO with changed values maps to a domain occurrence with the same changes`() {
        val domain = edited.toDomain()

        assertEquals(
            OccurrenceOverrides(
                title = "Tandlæge – tag bussen",
                energy = Energy(3),
                duration = 90.minutes,
                note = "Husk sygesikringskortet",
            ),
            domain.overrides,
        )
    }

    @Test
    fun `AC-48 a DTO without changed values maps to a domain occurrence without them`() {
        assertNull(ApiFixtures.occurrenceDto.toDomain().overrides)
    }

    @Test
    fun `AC-48 mapping an occurrence with changed values to a DTO and back keeps every change`() {
        val occurrence =
            Occurrence(
                TaskId("task-dentist"),
                TUESDAY,
                null,
                overrides = OccurrenceOverrides(title = "Kun i dag", energy = Energy(2), duration = 45.minutes),
            )

        val dto = occurrence.toDto(id = "occ-dentist", repeatDate = MONDAY)

        assertEquals(OccurrenceOverridesDto(title = "Kun i dag", energy = 2, durationMinutes = 45), dto.overrides)
        assertEquals(occurrence, dto.toDomain())
        assertEquals(occurrence, roundTrip(OccurrenceDto.serializer(), dto).toDomain())
    }

    @Test
    fun `AC-48 changed values with an energy outside 1 to 3 are refused when mapped to the domain as for a task`() {
        listOf(0, 4).forEach { energy ->
            val bad = ApiFixtures.occurrenceDto.copy(overrides = OccurrenceOverridesDto(energy = energy))

            assertFailsWith<IllegalArgumentException>("energy $energy") { bad.toDomain() }
        }
    }
}
