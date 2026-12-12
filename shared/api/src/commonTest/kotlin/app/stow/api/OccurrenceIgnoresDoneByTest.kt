package app.stow.api

import app.stow.api.ApiFixtures.MONDAY
import app.stow.api.ApiFixtures.TUESDAY
import app.stow.api.ApiFixtures.jsonObjectOf
import app.stow.api.ApiFixtures.roundTrip
import app.stow.domain.Occurrence
import app.stow.domain.TaskId
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * T-7a: an occurrence re-planned by hand "only this time" ignores its Done by
 * date (spec 002 AC-15, owner answer to #57). The mark travels in
 * [OccurrenceDto.ignoresDoneBy]; JSON from older clients that leave it out
 * decodes as false (AC-12, one shared JSON configuration).
 */
class OccurrenceIgnoresDoneByTest {
    private val marked = ApiFixtures.occurrenceDto.copy(ignoresDoneBy = true)

    @Test
    fun `AC-15 an occurrence DTO marked only this time survives the trip through JSON`() {
        val back = roundTrip(OccurrenceDto.serializer(), marked)

        assertEquals(marked, back)
        assertTrue(back.ignoresDoneBy)
    }

    @Test
    fun `AC-15 the only this time mark is written to JSON`() {
        val json = jsonObjectOf(OccurrenceDto.serializer(), marked)

        assertEquals("true", json.getValue("ignoresDoneBy").jsonPrimitive.content)
    }

    @Test
    fun `AC-15 occurrence JSON without the only this time mark decodes as not marked`() {
        val full = jsonObjectOf(OccurrenceDto.serializer(), marked)
        val withoutField = JsonObject(full - "ignoresDoneBy")

        val decoded = StowJson.decodeFromJsonElement(OccurrenceDto.serializer(), withoutField)

        assertFalse(decoded.ignoresDoneBy)
        assertEquals(marked.copy(ignoresDoneBy = false), decoded)
    }

    @Test
    fun `AC-15 an occurrence DTO is not marked only this time by default`() {
        assertFalse(ApiFixtures.occurrenceDto.ignoresDoneBy)
    }

    @Test
    fun `AC-15 mapping a marked occurrence to a DTO and back keeps the mark`() {
        val occurrence = Occurrence(TaskId("task-bank"), TUESDAY, null, ignoresDoneBy = true)

        val dto = occurrence.toDto(id = "occ-bank", repeatDate = MONDAY)

        assertTrue(dto.ignoresDoneBy)
        assertEquals(occurrence, dto.toDomain())
        assertEquals(occurrence, roundTrip(OccurrenceDto.serializer(), dto).toDomain())
    }

    @Test
    fun `AC-15 mapping an unmarked occurrence to a DTO and back keeps it unmarked`() {
        val occurrence = Occurrence(TaskId("task-bank"), TUESDAY, null)

        val dto = occurrence.toDto(id = "occ-bank", repeatDate = MONDAY)

        assertFalse(dto.ignoresDoneBy)
        assertFalse(dto.toDomain().ignoresDoneBy)
    }

    @Test
    fun `AC-15 a marked DTO maps to a marked domain occurrence`() {
        assertTrue(marked.toDomain().ignoresDoneBy)
    }
}
