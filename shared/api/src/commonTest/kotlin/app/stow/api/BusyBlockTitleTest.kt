package app.stow.api

import app.stow.api.ApiFixtures.TIME_ZONE
import app.stow.api.ApiFixtures.jsonObjectOf
import app.stow.api.ApiFixtures.roundTrip
import app.stow.domain.BusyBlock
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.minutes

/**
 * T-37 busy time title and Private on the wire (spec 003 AC-50; plan 003
 * "Busy time title and Private"; OQ-12 (b) #81): [BusyBlockDto] carries an
 * optional title and a Private switch, with defaults so busy blocks written
 * before T-37 (older clients, rows already in `plan_settings.busy_blocks`)
 * still read.
 *
 * Expected API (plan 003):
 *
 *     @Serializable data class BusyBlockDto(
 *         ..., // days, start, end, energy, restAfterMinutes, pauses as today
 *         val title: String? = null,
 *         val private: Boolean = false,
 *     )
 *     // app.stow.domain
 *     data class BusyBlock(..., val title: String? = null, val private: Boolean = false)
 *
 * `planSettingsDto(...)` and `PlanSettingsDto.toBusyBlocks()` carry both
 * fields both ways. The 60-character limit is checked by the server
 * (`ActionBatch`), not by the mapping.
 */
class BusyBlockTitleTest {
    private val therapyDto =
        BusyBlockDto(
            days = listOf(DayOfWeek.TUESDAY, DayOfWeek.THURSDAY),
            start = LocalTime(14, 0),
            end = LocalTime(15, 0),
            energy = 2,
            restAfterMinutes = 30,
            pauses = listOf(PauseDto(LocalDate(2026, 12, 21), LocalDate(2026, 12, 27))),
            title = "Terapi – æøå 🧠",
            private = true,
        )

    private val schoolDto =
        BusyBlockDto(
            days = listOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY),
            start = LocalTime(8, 0),
            end = LocalTime(14, 0),
            energy = 3,
            restAfterMinutes = 60,
            pauses = emptyList(),
            title = "Skole",
        )

    private val untitledDto = schoolDto.copy(title = null)

    private val therapy =
        BusyBlock(
            days = setOf(DayOfWeek.TUESDAY, DayOfWeek.THURSDAY),
            start = LocalTime(14, 0),
            end = LocalTime(15, 0),
            energy = 2,
            restAfter = 30.minutes,
            title = "Terapi hos Lone",
            private = true,
        )

    private val school =
        BusyBlock(
            days = setOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY),
            start = LocalTime(8, 0),
            end = LocalTime(14, 0),
            energy = 3,
            title = "Skole",
        )

    private val untitled =
        BusyBlock(days = setOf(DayOfWeek.SATURDAY), start = LocalTime(9, 30), end = LocalTime(12, 0), energy = 1)

    private val settingsWithTitles: PlanSettingsDto =
        ApiFixtures.settingsDto.copy(busy = listOf(therapyDto, schoolDto, untitledDto))

    @Test
    fun `AC-50 a busy block DTO has no title and is not private by default`() {
        assertNull(untitledDto.title)
        assertFalse(untitledDto.private)
    }

    @Test
    fun `AC-50 a private busy block with a title survives the trip through JSON`() {
        assertEquals(therapyDto, roundTrip(BusyBlockDto.serializer(), therapyDto))
    }

    @Test
    fun `AC-50 plan settings with titled private and untitled busy blocks survive the trip`() {
        assertEquals(settingsWithTitles, roundTrip(PlanSettingsDto.serializer(), settingsWithTitles))
    }

    @Test
    fun `AC-50 title and Private are written as title and private`() {
        val json = jsonObjectOf(BusyBlockDto.serializer(), therapyDto)

        assertEquals(JsonPrimitive("Terapi – æøå 🧠"), json.getValue("title"))
        assertEquals(JsonPrimitive(true), json.getValue("private"))
    }

    @Test
    fun `AC-50 busy time written before titles existed reads as untitled and not private`() {
        val full = jsonObjectOf(BusyBlockDto.serializer(), therapyDto)
        val older = JsonObject(full - "title" - "private")

        val decoded = StowJson.decodeFromJsonElement(BusyBlockDto.serializer(), older)

        assertNull(decoded.title)
        assertFalse(decoded.private)
        assertEquals(therapyDto.copy(title = null, private = false), decoded)
    }

    @Test
    fun `AC-50 busy time with a null title reads as untitled`() {
        val full = jsonObjectOf(BusyBlockDto.serializer(), therapyDto)
        val nullTitle = JsonObject(full + ("title" to JsonNull))

        assertNull(StowJson.decodeFromJsonElement(BusyBlockDto.serializer(), nullTitle).title)
    }

    @Test
    fun `AC-50 mapping busy DTOs to the domain keeps title and Private`() {
        val blocks = settingsWithTitles.toBusyBlocks()

        assertEquals(listOf("Terapi – æøå 🧠", "Skole", null), blocks.map { it.title })
        assertEquals(listOf(true, false, false), blocks.map { it.private })
    }

    @Test
    fun `AC-50 mapping domain busy time to DTOs keeps title and Private`() {
        val dto =
            planSettingsDto(
                timeZone = TIME_ZONE,
                settings = ApiFixtures.customSettings,
                dayLimits = ApiFixtures.customLimits,
                busy = listOf(therapy, school, untitled),
            )

        assertEquals(listOf("Terapi hos Lone", "Skole", null), dto.busy.map { it.title })
        assertEquals(listOf(true, false, false), dto.busy.map { it.private })
    }

    @Test
    fun `AC-50 titled private busy time survives domain to JSON and back to the domain`() {
        val dto =
            planSettingsDto(
                timeZone = TIME_ZONE,
                settings = ApiFixtures.customSettings,
                dayLimits = ApiFixtures.customLimits,
                busy = listOf(therapy, school, untitled),
            )

        val back = roundTrip(PlanSettingsDto.serializer(), dto).toBusyBlocks()

        assertEquals(listOf(therapy, school, untitled), back)
    }

    @Test
    fun `AC-50 busy time without a title keeps its other fields through the mapping`() {
        val back = roundTrip(PlanSettingsDto.serializer(), ApiFixtures.settingsDto).toBusyBlocks()

        assertEquals(listOf(null, null), back.map { it.title })
        assertEquals(listOf(false, false), back.map { it.private })
        assertEquals(ApiFixtures.customBusy.map { it.energy }, back.map { it.energy })
    }
}
