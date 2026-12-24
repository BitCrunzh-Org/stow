package app.stow.api.helper

import app.stow.api.ActorDto
import app.stow.api.ApiFixtures
import app.stow.api.ApiFixtures.jsonObjectOf
import app.stow.api.ApiFixtures.roundTrip
import app.stow.api.MoveDto
import app.stow.api.MoveReasonDto
import app.stow.api.MoveTargetDto
import app.stow.api.Routes
import app.stow.api.StowJson
import app.stow.api.TaskDto
import app.stow.api.toDto
import app.stow.domain.helper.AlertEnd
import app.stow.domain.helper.AlertKind
import kotlinx.datetime.LocalDate
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

/**
 * Spec 005 T-19, first part (AC-12, AC-40, AC-41): what the user can see about their helper on the wire. The contract
 * is on `HelperTransparencyServerTest` in the server.
 */
class HelperTransparencyTest {
    /** [field] is written as [value] in [with], and [without] has no such field and is read back the same. */
    private fun <T> assertLeftOutWhenNull(
        serializer: KSerializer<T>,
        with: T,
        without: T,
        field: String,
        value: String,
    ) {
        val written = jsonObjectOf(serializer, with)
        assertEquals(JsonPrimitive(value), written[field])
        assertEquals(with, roundTrip(serializer, with))
        assertEquals(JsonObject(written - field), jsonObjectOf(serializer, without))
        assertEquals(without, roundTrip(serializer, without))
    }

    @Test
    fun `AC-41 who added a task and who moved it are named only when it was a helper`() {
        val task = ApiFixtures.plainTask.toDto()
        assertLeftOutWhenNull(TaskDto.serializer(), task.copy(addedBy = "Bo"), task, "addedBy", "Bo")

        val move = ApiFixtures.move(1, MoveTargetDto.Waiting, MoveReasonDto.Postponed, ActorDto.HELPER)
        assertLeftOutWhenNull(MoveDto.serializer(), move.copy(movedBy = "Bo"), move, "movedBy", "Bo")
    }

    @Test
    fun `AC-12 the day the helper was last active is a day only and left out before the first time`() {
        val never = ConnectedHelperDto("Bo", waiting = false, permissions = emptyList(), request = null)
        val active = never.copy(lastActive = LocalDate(2026, 12, 15))

        assertLeftOutWhenNull(ConnectedHelperDto.serializer(), active, never, "lastActive", "2026-12-15")
    }

    @Test
    fun `AC-40 a sent alert holds the alert as the helper got it with their name and when they marked it`() {
        val madeAt = Instant.parse("2026-12-15T09:00:00Z")
        val alert =
            HelperAlertDto(
                id = 3,
                kind = AlertKind.LATE,
                taskId = "m",
                repeatDate = LocalDate(2026, 12, 15),
                title = "Medicin",
                madeAt = madeAt,
                closedAt = Instant.parse("2026-12-15T09:35:00Z"),
                end = AlertEnd.DONE,
            )
        val response = SentAlertsResponse(listOf(SentAlertDto(alert, "Bo", handledAt = madeAt)), next = 3)

        assertEquals(response, roundTrip(SentAlertsResponse.serializer(), response))
        val helperGot = StowJson.encodeToString(HelperAlertDto.serializer(), alert)
        val plain = """{"alerts": [{"alert": $helperGot, "nickname": null}]}"""
        assertEquals(
            SentAlertsResponse(listOf(SentAlertDto(alert, nickname = null))),
            StowJson.decodeFromString(SentAlertsResponse.serializer(), plain),
        )
    }

    @Test
    fun `AC-12 AC-40 Routes names the paths of the preview and of the alerts sent`() {
        assertEquals("/api/helpers/preview", Routes.HELPERS_PREVIEW)
        assertEquals("/api/helpers/alerts", Routes.HELPERS_ALERTS)
    }
}
