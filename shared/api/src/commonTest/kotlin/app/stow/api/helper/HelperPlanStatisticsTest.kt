package app.stow.api.helper

import app.stow.api.StowJson
import app.stow.api.ViewSettingsDto
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * Spec 005 T-18 (AC-20, AC-26): what the Statistics area counts, in [HelperPlan]. The contract is on
 * `HelperServerTest` in the server.
 */
class HelperPlanStatisticsTest {
    private val plan =
        HelperPlan(
            today = LocalDate(2026, 12, 15),
            permissions = emptyList(),
            tasks = emptyList(),
            occurrences = emptyList(),
            days = emptyList(),
            busy = emptyList(),
            waiting = null,
            moves = null,
            expired = emptyList(),
            viewSettings = ViewSettingsDto(),
            statistics = listOf(HelperEndedDto("s", LocalDate(2026, 12, 14), done = true, moves = 2)),
        )

    private fun json() = StowJson.encodeToJsonElement(HelperPlan.serializer(), plan).jsonObject

    @Test
    fun `AC-26 the ended times survive JSON`() {
        assertEquals(plan, StowJson.decodeFromJsonElement(HelperPlan.serializer(), json()))
    }

    @Test
    fun `AC-20 a plan from an older server without the field reads as no statistics`() {
        val old = JsonObject(json() - "statistics")

        val read = StowJson.decodeFromJsonElement(HelperPlan.serializer(), old)

        assertNull(read.statistics)
        assertEquals(plan.copy(statistics = null), read)
    }
}
