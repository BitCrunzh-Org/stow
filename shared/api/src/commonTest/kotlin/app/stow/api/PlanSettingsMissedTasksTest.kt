package app.stow.api

import app.stow.api.ApiFixtures.roundTrip
import app.stow.domain.MissedTasks
import app.stow.domain.UserSettings
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Slice 003 T-45 (AC-41a): the setting for missed tasks on the wire is
 * `PlanSettingsDto.missedTasks: MissedTasks`, by its name. JSON of an older phone
 * or server does not have it and reads as the default.
 */
class PlanSettingsMissedTasksTest {
    private fun json(settings: PlanSettingsDto): JsonObject =
        StowJson.encodeToJsonElement(PlanSettingsDto.serializer(), settings).jsonObject

    private fun read(json: JsonObject) = StowJson.decodeFromJsonElement(PlanSettingsDto.serializer(), json)

    @Test
    fun `AC-41a each choice for missed tasks survives the trip`() {
        MissedTasks.entries.forEach { choice ->
            val settings = ApiFixtures.settingsDto.copy(missedTasks = choice)

            assertEquals(settings, roundTrip(PlanSettingsDto.serializer(), settings))
            assertEquals(choice, settings.toUserSettings().missedTasks)
            assertEquals(choice.name, json(settings).getValue("missedTasks").jsonPrimitive.content)
        }
    }

    @Test
    fun `AC-41a settings of the user are put on the wire with the choice for missed tasks`() {
        MissedTasks.entries.forEach { choice ->
            val user = UserSettings.DEFAULT.copy(missedTasks = choice)
            val dto = planSettingsDto(ApiFixtures.TIME_ZONE, user, ApiFixtures.customLimits, emptyList())

            assertEquals(choice, dto.missedTasks)
        }
    }

    @Test
    fun `AC-41a plan settings from before the choice existed read with the default`() {
        val older = JsonObject(json(ApiFixtures.settingsDto) - "missedTasks")

        val expected = ApiFixtures.settingsDto.copy(missedTasks = MissedTasks.END_OF_DAY_EXCEPT_DUE_TODAY)
        assertEquals(expected, read(older))
    }

    @Test
    fun `AC-41a an older app reads settings with the choice as it ignores fields it does not know`() {
        val newer = JsonObject(json(ApiFixtures.settingsDto) + ("aLaterField" to JsonPrimitive("x")))

        assertEquals(ApiFixtures.settingsDto, read(newer))
    }
}
