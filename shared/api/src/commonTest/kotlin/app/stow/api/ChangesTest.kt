package app.stow.api

import app.stow.api.ApiFixtures.roundTrip
import kotlin.test.Test
import kotlin.test.assertEquals

/** T-3 (spec 002 AC-12, with the feed shape of AC-19): the change feed survives a JSON round trip. */
class ChangesTest {
    @Test
    fun `AC-12 an empty change feed survives the trip`() {
        val feed =
            ChangeFeed(
                cursor = 0L,
                tasks = emptyList(),
                occurrences = emptyList(),
                moves = emptyList(),
                settings = null,
                tombstones = emptyList(),
            )

        assertEquals(feed, roundTrip(ChangeFeed.serializer(), feed))
    }

    @Test
    fun `AC-12 a full change feed with every kind of change and tombstone survives the trip`() {
        val feed =
            ChangeFeed(
                cursor = 9_007_199_254_740_993L,
                tasks = listOf(ApiFixtures.fullTask.toDto(), ApiFixtures.plainTask.toDto()),
                occurrences = listOf(ApiFixtures.occurrenceDto, ApiFixtures.waitingOccurrenceDto),
                moves = ApiFixtures.allMoves,
                settings = ApiFixtures.settingsDto,
                tombstones = EntityKind.entries.mapIndexed { i, kind -> Tombstone(kind = kind, id = "gone-$i") },
                viewSettings = ViewSettingsDto(startView = AppViewDto.TODAY, calendarOn = false),
            )

        assertEquals(feed, roundTrip(ChangeFeed.serializer(), feed))
    }

    @Test
    fun `AC-12 tombstones name tasks occurrences moves and settings`() {
        assertEquals(
            setOf("TASK", "OCCURRENCE", "MOVE", "SETTINGS"),
            EntityKind.entries.map { it.name }.toSet(),
        )
    }
}
