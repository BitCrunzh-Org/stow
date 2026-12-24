package app.stow.api.helper

import app.stow.api.StowJson
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

/**
 * Spec 005 T-11, AC-40: the activity list on a phone older than the server.
 * The contract is on `HelperActivityRouteTest` in the server.
 *
 * Only this kind falls back to UNKNOWN: `StowJson` stays strict about the
 * unknown values of other enums, such as those a client sends.
 */
class HelperActivityTest {
    @Test
    fun `AC-40 a kind this version does not know becomes UNKNOWN and the rest of the list is read`() {
        val entries =
            """
            {"entries": [
                {"id": 3, "kind": "PAINTED", "title": null, "madeAt": "2026-12-15T09:00:00Z", "nickname": "Bo",
                 "colour": "red"},
                {"id": 2, "kind": "MOVED", "title": "Vasketøj", "madeAt": "2026-12-15T08:00:00Z", "nickname": "Bo",
                 "day": "2026-12-17"}
            ], "next": 2}
            """

        val read = StowJson.decodeFromString(HelperActivityResponse.serializer(), entries)

        val painted =
            HelperActivityDto(3, HelperActivityKind.UNKNOWN, null, Instant.parse("2026-12-15T09:00:00Z"), "Bo")
        val moved =
            HelperActivityDto(
                id = 2,
                kind = HelperActivityKind.MOVED,
                title = "Vasketøj",
                madeAt = Instant.parse("2026-12-15T08:00:00Z"),
                nickname = "Bo",
                day = LocalDate(2026, 12, 17),
            )
        assertEquals(HelperActivityResponse(listOf(painted, moved), next = 2), read)
        val sent = StowJson.encodeToString(HelperActivityResponse.serializer(), read.copy(entries = listOf(moved)))
        assertEquals(read.copy(entries = listOf(moved)), StowJson.decodeFromString(sent))
    }
}
