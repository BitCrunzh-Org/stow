package app.stow.api.helper

import app.stow.api.StowJson
import app.stow.domain.helper.AlertEnd
import app.stow.domain.helper.AlertKind
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Instant

/**
 * Spec 005 T-20, second part, AC-35 and AC-36: alerts on the wire. The contract
 * is on `HelperAlertsServerTest` in the server.
 */
class HelperAlertTest {
    @Test
    fun `AC-36 an alert says what it is about and when it was made and how it closed`() {
        val json =
            """
            {"id": 7, "kind": "LATE", "taskId": "m", "repeatDate": "2026-12-15", "date": "2026-12-15",
             "time": "08:00", "doneBy": null, "title": "Medicin æøå", "madeAt": "2026-12-15T09:00:00Z",
             "closedAt": "2026-12-15T09:35:00Z", "end": "DONE"}
            """
        val alert =
            HelperAlertDto(
                id = 7,
                kind = AlertKind.LATE,
                taskId = "m",
                repeatDate = LocalDate(2026, 12, 15),
                date = LocalDate(2026, 12, 15),
                time = LocalTime(8, 0),
                title = "Medicin æøå",
                madeAt = Instant.parse("2026-12-15T09:00:00Z"),
                closedAt = Instant.parse("2026-12-15T09:35:00Z"),
                end = AlertEnd.DONE,
            )

        assertEquals(alert, StowJson.decodeFromString(HelperAlertDto.serializer(), json))
        val written = StowJson.encodeToJsonElement(HelperAlertDto.serializer(), alert)
        assertEquals(StowJson.parseToJsonElement(json), written)
    }

    @Test
    fun `AC-35 an open alert names no end and a plan without alerts reads as one the helper gets none of`() {
        val open =
            """{"id": 8, "kind": "WAITING", "taskId": "b", "repeatDate": "2026-12-15", "title": "Fotos",
                "madeAt": "2026-12-15T09:00:00Z"}"""
        val plan =
            """{"today": "2026-12-15", "permissions": [], "tasks": [], "occurrences": [], "days": [], "busy": [],
                "waiting": null, "moves": null, "expired": [], "viewSettings": {}"""

        val alert = StowJson.decodeFromString(HelperAlertDto.serializer(), open)
        assertNull(alert.closedAt)
        assertNull(alert.end)
        assertNull(StowJson.decodeFromString(HelperPlan.serializer(), "$plan}").alerts)
        val withAlert = StowJson.decodeFromString(HelperPlan.serializer(), """$plan, "alerts": [$open]}""")
        assertEquals(listOf(alert), withAlert.alerts)
    }

    /** T-23. An older server names none, and then the browser tells of nothing. */
    @Test
    fun `AC-37 a plan names the alerts the browser may tell of now and one that does not reads as none`() {
        val plan =
            """{"today": "2026-12-15", "permissions": [], "tasks": [], "occurrences": [], "days": [], "busy": [],
                "waiting": null, "moves": null, "expired": [], "viewSettings": {}"""

        assertEquals(emptyList(), StowJson.decodeFromString(HelperPlan.serializer(), "$plan}").toTell)
        val telling = StowJson.decodeFromString(HelperPlan.serializer(), """$plan, "toTell": [9, 7]}""")
        assertEquals(listOf(9L, 7L), telling.toTell)
        assertEquals(telling, StowJson.decodeFromString(StowJson.encodeToString(HelperPlan.serializer(), telling)))
    }
}
