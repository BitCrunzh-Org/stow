package app.stow.api

import app.stow.api.ApiFixtures.jsonObjectOf
import app.stow.api.ApiFixtures.roundTrip
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Slice 006 T-1 the progress switch "Vis fremskridt for delopgaver" (spec 006
 * AC-12; plan 006: "`ViewSettingsDto.subtaskProgress: Boolean = true` (last
 * field)"). It is app-wide, kept on the server with the view settings, saved
 * with `UpdateViewSettings` and returned in the change feed. View settings
 * saved before it existed, and a client that sends no value, read it as on.
 *
 * Expected API:
 *
 *     ViewSettingsDto(..., val week: WeekDetailsDto = WeekDetailsDto(),
 *                     val subtaskProgress: Boolean = true)
 */
class ViewSettingsSubtaskProgressTest {
    @Test
    fun `AC-12 the subtask progress setting is on by default`() {
        assertTrue(ViewSettingsDto().subtaskProgress)
    }

    @Test
    fun `AC-12 the subtask progress setting is the last field of the view settings`() {
        val descriptor = ViewSettingsDto.serializer().descriptor

        assertEquals("subtaskProgress", descriptor.getElementName(descriptor.elementsCount - 1))
    }

    @Test
    fun `AC-12 view settings saved before the setting existed read it as on`() {
        val json = """{"startView":"TODAY","todayHidden":false,"weekHidden":true,"calendarOn":false}"""

        val read = StowJson.decodeFromString(ViewSettingsDto.serializer(), json)

        assertTrue(read.subtaskProgress)
        assertTrue(read.weekHidden)
    }

    @Test
    fun `AC-12 the setting turned off survives the trip`() {
        val off = ViewSettingsDto(subtaskProgress = false)

        val read = roundTrip(ViewSettingsDto.serializer(), off)

        assertEquals(off, read)
        assertFalse(read.subtaskProgress)
    }

    @Test
    fun `AC-12 the setting is written as the subtaskProgress field`() {
        val json = jsonObjectOf(ViewSettingsDto.serializer(), ViewSettingsDto(subtaskProgress = false))

        assertEquals(JsonPrimitive(false), json.getValue("subtaskProgress"))
    }

    @Test
    fun `AC-12 UpdateViewSettings carries the setting turned off`() {
        val action: Action = Action.UpdateViewSettings("v-1", ViewSettingsDto(subtaskProgress = false))

        val back = assertIs<Action.UpdateViewSettings>(roundTrip(Action.serializer(), action))

        assertFalse(back.settings.subtaskProgress)
    }

    @Test
    fun `AC-12 an UpdateViewSettings from a client that sends no value keeps the setting on`() {
        val full = jsonObjectOf(Action.serializer(), Action.UpdateViewSettings("v-1", ViewSettingsDto()))
        val settings = full.getValue("settings") as JsonObject
        val old = JsonObject(full + ("settings" to JsonObject(settings - "subtaskProgress")))

        val back = assertIs<Action.UpdateViewSettings>(StowJson.decodeFromJsonElement(Action.serializer(), old))

        assertTrue(back.settings.subtaskProgress)
    }

    @Test
    fun `AC-12 the change feed returns the setting with the view settings`() {
        val feed =
            ChangeFeed(
                cursor = 3L,
                tasks = emptyList(),
                occurrences = emptyList(),
                moves = emptyList(),
                settings = null,
                tombstones = emptyList(),
                viewSettings = ViewSettingsDto(subtaskProgress = false),
            )

        assertEquals(false, roundTrip(ChangeFeed.serializer(), feed).viewSettings?.subtaskProgress)
    }
}
