package app.stow.api

import app.stow.api.ApiFixtures.jsonObjectOf
import app.stow.api.ApiFixtures.roundTrip
import app.stow.domain.BeforeDone
import app.stow.domain.OccurrenceStatus
import kotlinx.datetime.LocalDateTime
import kotlinx.serialization.json.JsonObject
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Slice 003 T-42 (AC-39a): the place a done occurrence had, and when its tick
 * was taken back, travel with it, so the phone can take a mark back offline too
 * that the server already has.
 *
 * Expected API in `Dto.kt`, both before `subtasksDone`, which stays last:
 *
 *     OccurrenceDto(..., val beforeDone: BeforeDoneDto? = null, val takenBackAt: LocalDateTime? = null, ...)
 *
 *     @Serializable
 *     data class BeforeDoneDto(val status: OccurrenceStatus, val waitingSince: LocalDateTime? = null)
 *
 * `toDto` and `toDomain` carry both.
 */
class OccurrenceBeforeDoneTest {
    private val since = LocalDateTime(2026, 12, 13, 22, 0)
    private val done =
        ApiFixtures.occurrenceDto.copy(
            status = OccurrenceStatus.DONE,
            beforeDone = BeforeDoneDto(OccurrenceStatus.WAITING, since),
            takenBackAt = LocalDateTime(2026, 12, 15, 14, 0, 30),
        )

    @Test
    fun `AC-39a the place before the mark and the time it was taken back survive the trip`() {
        assertEquals(done, roundTrip(OccurrenceDto.serializer(), done))
    }

    @Test
    fun `AC-39a an occurrence from an older server or an older copy on the phone has neither`() {
        val old = JsonObject(jsonObjectOf(OccurrenceDto.serializer(), done) - "beforeDone" - "takenBackAt")

        val read = StowJson.decodeFromJsonElement(OccurrenceDto.serializer(), old)

        assertEquals(done.copy(beforeDone = null, takenBackAt = null), read)
    }

    @Test
    fun `AC-39a both are the same in the domain and back`() {
        val domain = done.toDomain()

        assertEquals(BeforeDone(OccurrenceStatus.WAITING, since), domain.beforeDone)
        assertEquals(done.takenBackAt, domain.takenBackAt)
        assertEquals(done, domain.toDto(done.id, done.repeatDate))
    }
}
