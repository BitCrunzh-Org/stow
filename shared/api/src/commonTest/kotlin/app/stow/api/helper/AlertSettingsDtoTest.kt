package app.stow.api.helper

import app.stow.api.StowJson
import kotlinx.datetime.LocalTime
import kotlinx.serialization.SerializationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

/**
 * Spec 005 T-22, first part, AC-37: the helper's alert settings on the wire. The contract is on
 * `HelperAlertSettingsRouteTest` in the server.
 */
class AlertSettingsDtoTest {
    private val json =
        """{"email": true, "browser": false, "daily": true, "quietStart": "21:30", "quietEnd": "08:00"}"""
    private val settings =
        AlertSettingsDto(
            email = true,
            browser = false,
            daily = true,
            quietStart = LocalTime(21, 30),
            quietEnd = LocalTime(8, 0),
        )

    @Test
    fun `AC-37 the settings are written and read with all five fields`() {
        assertEquals(settings, StowJson.decodeFromString(AlertSettingsDto.serializer(), json))
        val written = StowJson.encodeToJsonElement(AlertSettingsDto.serializer(), settings)
        assertEquals(StowJson.parseToJsonElement(json), written)
    }

    @Test
    fun `AC-37 settings with a field left out are not read as if it had a default`() {
        assertFailsWith<SerializationException> {
            StowJson.decodeFromString(AlertSettingsDto.serializer(), """{"email": false}""")
        }
    }

    @Test
    fun `AC-37 a plan holds the settings and one without them reads as null`() {
        val plan =
            """{"today": "2026-12-15", "permissions": [], "tasks": [], "occurrences": [], "days": [], "busy": [],
                "waiting": null, "moves": null, "expired": [], "viewSettings": {}"""

        assertNull(StowJson.decodeFromString(HelperPlan.serializer(), "$plan}").alertSettings)
        val with = StowJson.decodeFromString(HelperPlan.serializer(), """$plan, "alertSettings": $json}""")
        assertEquals(settings, with.alertSettings)
    }
}
