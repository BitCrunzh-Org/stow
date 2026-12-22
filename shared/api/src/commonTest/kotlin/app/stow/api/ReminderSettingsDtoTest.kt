package app.stow.api

import app.stow.api.ApiFixtures.jsonObjectOf
import app.stow.api.ApiFixtures.roundTrip
import app.stow.domain.FollowUpLevel
import app.stow.domain.ReminderSettings
import app.stow.domain.ReminderSound
import kotlinx.datetime.LocalTime
import kotlinx.serialization.SerializationException
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.SerialKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Slice 004 T-2 reminder settings on the wire (spec 004 AC-3; plan 004
 * "Domain and API": `ReminderSettingsDto`, `UpdateReminderSettings(settings)`,
 * "the change feed carries reminder settings ... like view settings"; OQ-3
 * decided: one gentle-repeat setting for all tasks). Mirrors slice 003 T-36
 * (`ViewSettingsDtoTest`).
 *
 * Expected API:
 *
 *     @Serializable data class ReminderSettingsDto(
 *         val bundleTime: LocalTime = LocalTime(10, 0),
 *         val gentleRepeats: Int = 1,
 *         val showTitles: Boolean = true,
 *         val sound: ReminderSound = ReminderSound.DEFAULT,
 *         val anchoredThroughFocus: Boolean = false,
 *         val followUp: FollowUpLevel = FollowUpLevel.LIGHT,
 *         val openTaskReminders: Boolean = false,   // T-4a, AC-4a; last field
 *     )
 *     fun ReminderSettings.toDto(): ReminderSettingsDto
 *     fun ReminderSettingsDto.toDomain(): ReminderSettings   // refuses gentleRepeats outside 0..3
 *     Action.UpdateReminderSettings(clientActionId: String, settings: ReminderSettingsDto)
 *         // type name "update_reminder_settings"
 *     ChangeFeed(..., val reminderSettings: ReminderSettingsDto? = null)  // after viewSettings
 *
 * The enums are the domain ones, written by name like `RemindBefore`; the
 * bundle time is an ISO time ("10:00"). The DTO itself does not refuse a bad
 * number of repeats (so the server can answer `400 invalid_actions` instead
 * of failing to decode a whole feed); `toDomain()` does.
 *
 * Slice 004 T-4a (spec 004 AC-3, AC-4a; OQ-4 answered: one setting for all
 * tasks without a time): `openTaskReminders` is one more switch, written
 * after `followUp`, false by default so JSON from an older app or server
 * (without the field) still reads, as off.
 */
class ReminderSettingsDtoTest {
    /** Every setting changed from its default. */
    private val changed =
        ReminderSettingsDto(
            bundleTime = LocalTime(8, 30),
            gentleRepeats = 3,
            showTitles = false,
            sound = ReminderSound.VIBRATE,
            anchoredThroughFocus = true,
            followUp = FollowUpLevel.DAILY,
            openTaskReminders = true,
        )

    // ---------------------------------------------------------------- defaults

    @Test
    fun `AC-3 reminder settings DTO defaults are the Views defaults`() {
        val defaults = ReminderSettingsDto()

        assertEquals(LocalTime(10, 0), defaults.bundleTime)
        assertEquals(1, defaults.gentleRepeats)
        assertEquals(true, defaults.showTitles)
        assertEquals(ReminderSound.DEFAULT, defaults.sound)
        assertEquals(false, defaults.anchoredThroughFocus)
        assertEquals(FollowUpLevel.LIGHT, defaults.followUp)
        assertEquals(false, defaults.openTaskReminders)
    }

    @Test
    fun `AC-4a reminders for tasks without a time are off in the DTO by default`() {
        assertEquals(false, ReminderSettingsDto().openTaskReminders)
    }

    @Test
    fun `AC-4a reminder settings JSON from before the switch existed reads it as off`() {
        val json =
            """{"bundleTime":"08:30","gentleRepeats":3,"showTitles":false,"sound":"VIBRATE",""" +
                """"anchoredThroughFocus":true,"followUp":"DAILY"}"""

        val read = StowJson.decodeFromString(ReminderSettingsDto.serializer(), json)

        assertEquals(changed.copy(openTaskReminders = false), read)
    }

    @Test
    fun `AC-4a reminders for tasks without a time turned on survive the trip`() {
        val on = ReminderSettingsDto(openTaskReminders = true)

        assertEquals(on, roundTrip(ReminderSettingsDto.serializer(), on))
    }

    @Test
    fun `AC-4a reminders for tasks without a time map to the domain and back`() {
        assertEquals(true, ReminderSettingsDto(openTaskReminders = true).toDomain().openTaskReminders)
        assertEquals(false, ReminderSettingsDto().toDomain().openTaskReminders)
        assertEquals(true, ReminderSettings(openTaskReminders = true).toDto().openTaskReminders)
    }

    @Test
    fun `AC-4a a switch for tasks without a time that is not on or off is refused`() {
        assertFailsWith<SerializationException> {
            StowJson.decodeFromString(ReminderSettingsDto.serializer(), """{"openTaskReminders":"maybe"}""")
        }
    }

    @Test
    fun `AC-4a an UpdateReminderSettings from an older app without the switch reads it as off`() {
        val json =
            """{"type":"update_reminder_settings","clientActionId":"r-3","settings":{"gentleRepeats":2}}"""

        val read = StowJson.decodeFromString(Action.serializer(), json)

        assertEquals(Action.UpdateReminderSettings("r-3", ReminderSettingsDto(gentleRepeats = 2)), read)
    }

    @Test
    fun `AC-4a a change feed carries reminders for tasks without a time`() {
        val feed = emptyFeed().copy(reminderSettings = ReminderSettingsDto(openTaskReminders = true))

        assertEquals(true, roundTrip(ChangeFeed.serializer(), feed).reminderSettings?.openTaskReminders)
    }

    @Test
    fun `AC-3 the DTO defaults and the domain defaults are the same`() {
        assertEquals(ReminderSettings(), ReminderSettingsDto().toDomain())
        assertEquals(ReminderSettingsDto(), ReminderSettings().toDto())
    }

    @Test
    fun `AC-3 reminder settings JSON with no fields reads as the defaults`() {
        assertEquals(ReminderSettingsDto(), StowJson.decodeFromString(ReminderSettingsDto.serializer(), "{}"))
    }

    @Test
    fun `AC-3 reminder settings JSON with only some fields reads the rest as the defaults`() {
        val json = """{"gentleRepeats":0,"followUp":"NONE"}"""

        val read = StowJson.decodeFromString(ReminderSettingsDto.serializer(), json)

        assertEquals(ReminderSettingsDto(gentleRepeats = 0, followUp = FollowUpLevel.NONE), read)
    }

    @Test
    fun `AC-4a there is one gentle repeat setting and one switch for tasks without a time for all tasks`() {
        assertEquals(
            setOf(
                "bundleTime",
                "gentleRepeats",
                "showTitles",
                "sound",
                "anchoredThroughFocus",
                "followUp",
                "openTaskReminders",
            ),
            fieldNames(ReminderSettingsDto.serializer().descriptor),
        )
    }

    // ---------------------------------------------------------------- JSON

    @Test
    fun `AC-3 the default reminder settings are written in the pinned wire format`() {
        val expected =
            StowJson.parseToJsonElement(
                """{"bundleTime":"10:00","gentleRepeats":1,"showTitles":true,"sound":"DEFAULT",""" +
                    """"anchoredThroughFocus":false,"followUp":"LIGHT","openTaskReminders":false}""",
            )

        assertEquals(expected, jsonObjectOf(ReminderSettingsDto.serializer(), ReminderSettingsDto()))
    }

    @Test
    fun `AC-3 changed reminder settings are written in the pinned wire format`() {
        val expected =
            StowJson.parseToJsonElement(
                """{"bundleTime":"08:30","gentleRepeats":3,"showTitles":false,"sound":"VIBRATE",""" +
                    """"anchoredThroughFocus":true,"followUp":"DAILY","openTaskReminders":true}""",
            )

        assertEquals(expected, jsonObjectOf(ReminderSettingsDto.serializer(), changed))
    }

    @Test
    fun `AC-3 the default reminder settings survive the trip`() {
        assertEquals(ReminderSettingsDto(), roundTrip(ReminderSettingsDto.serializer(), ReminderSettingsDto()))
    }

    @Test
    fun `AC-3 reminder settings with every setting changed survive the trip`() {
        assertEquals(changed, roundTrip(ReminderSettingsDto.serializer(), changed))
    }

    @Test
    fun `AC-3 every sound and every follow-up level survives the trip`() {
        ReminderSound.entries.forEach { sound ->
            val settings = ReminderSettingsDto(sound = sound)
            assertEquals(settings, roundTrip(ReminderSettingsDto.serializer(), settings), "sound $sound")
        }
        FollowUpLevel.entries.forEach { level ->
            val settings = ReminderSettingsDto(followUp = level)
            assertEquals(settings, roundTrip(ReminderSettingsDto.serializer(), settings), "follow-up $level")
        }
    }

    @Test
    fun `AC-3 an unknown sound in JSON is refused`() {
        assertFailsWith<SerializationException> {
            StowJson.decodeFromString(ReminderSettingsDto.serializer(), """{"sound":"LOUD"}""")
        }
    }

    @Test
    fun `AC-3 an unknown follow-up level in JSON is refused`() {
        assertFailsWith<SerializationException> {
            StowJson.decodeFromString(ReminderSettingsDto.serializer(), """{"followUp":"WEEKLY"}""")
        }
    }

    @Test
    fun `AC-3 reminder settings hold no text so they can hold no task content`() {
        val descriptor = ReminderSettingsDto.serializer().descriptor

        (0 until descriptor.elementsCount).forEach { i ->
            val name = descriptor.getElementName(i)
            val kind = descriptor.getElementDescriptor(i).kind
            if (name == "bundleTime") {
                assertEquals(PrimitiveKind.STRING, kind, "bundleTime is an ISO time")
            } else {
                assertTrue(
                    kind == PrimitiveKind.BOOLEAN || kind == PrimitiveKind.INT || kind == SerialKind.ENUM,
                    "$name is $kind",
                )
            }
        }
    }

    // ---------------------------------------------------------------- domain mapping

    @Test
    fun `AC-3 reminder settings map to the domain and back unchanged`() {
        val domain = changed.toDomain()

        assertEquals(
            ReminderSettings(
                bundleTime = LocalTime(8, 30),
                gentleRepeats = 3,
                showTitles = false,
                sound = ReminderSound.VIBRATE,
                anchoredThroughFocus = true,
                followUp = FollowUpLevel.DAILY,
                openTaskReminders = true,
            ),
            domain,
        )
        assertEquals(changed, domain.toDto())
    }

    @Test
    fun `AC-3 a DTO with gentle repeats outside 0 to 3 is refused when mapped to the domain`() {
        assertFailsWith<IllegalArgumentException> { ReminderSettingsDto(gentleRepeats = 4).toDomain() }
        assertFailsWith<IllegalArgumentException> { ReminderSettingsDto(gentleRepeats = -1).toDomain() }
    }

    // ---------------------------------------------------------------- UpdateReminderSettings

    @Test
    fun `AC-3 UpdateReminderSettings survives the trip as an action`() {
        val action: Action = Action.UpdateReminderSettings("r-1", changed)

        assertEquals(action, roundTrip(Action.serializer(), action))
    }

    @Test
    fun `AC-3 UpdateReminderSettings is written with its pinned type name`() {
        val action: Action = Action.UpdateReminderSettings("r-1", ReminderSettingsDto())

        assertEquals("update_reminder_settings", ApiFixtures.typeOf(Action.serializer(), action))
    }

    @Test
    fun `AC-3 UpdateReminderSettings is written in the pinned wire format`() {
        val action: Action = Action.UpdateReminderSettings("r-2", ReminderSettingsDto(gentleRepeats = 0))

        val expected =
            StowJson.parseToJsonElement(
                """{"type":"update_reminder_settings","clientActionId":"r-2","settings":""" +
                    """{"bundleTime":"10:00","gentleRepeats":0,"showTitles":true,"sound":"DEFAULT",""" +
                    """"anchoredThroughFocus":false,"followUp":"LIGHT","openTaskReminders":false}}""",
            )
        assertEquals(expected, jsonObjectOf(Action.serializer(), action))
    }

    @Test
    fun `AC-3 UpdateReminderSettings carries the id the client chose`() {
        assertEquals("r-7", Action.UpdateReminderSettings("r-7", ReminderSettingsDto()).clientActionId)
    }

    // ---------------------------------------------------------------- change feed

    @Test
    fun `AC-3 a change feed with reminder settings survives the trip`() {
        val feed = emptyFeed().copy(reminderSettings = changed)

        assertEquals(feed, roundTrip(ChangeFeed.serializer(), feed))
    }

    @Test
    fun `AC-3 a change feed without reminder settings has none`() {
        val feed = emptyFeed()

        assertNull(feed.reminderSettings)
        assertEquals(feed, roundTrip(ChangeFeed.serializer(), feed))
    }

    @Test
    fun `AC-3 a change feed can carry view settings and reminder settings side by side`() {
        val feed = emptyFeed().copy(viewSettings = ViewSettingsDto(calendarOn = false), reminderSettings = changed)

        val back = roundTrip(ChangeFeed.serializer(), feed)

        assertEquals(ViewSettingsDto(calendarOn = false), back.viewSettings)
        assertEquals(changed, back.reminderSettings)
    }

    @Test
    fun `AC-3 a change feed from a server that sends no reminder settings field reads as none`() {
        val json =
            """{"cursor":3,"tasks":[],"occurrences":[],"moves":[],"settings":null,"tombstones":[],""" +
                """"viewSettings":null}"""

        assertNull(StowJson.decodeFromString(ChangeFeed.serializer(), json).reminderSettings)
    }

    private fun emptyFeed(): ChangeFeed =
        ChangeFeed(
            cursor = 5L,
            tasks = emptyList(),
            occurrences = emptyList(),
            moves = emptyList(),
            settings = null,
            tombstones = emptyList(),
        )

    private fun fieldNames(descriptor: SerialDescriptor): Set<String> =
        (0 until descriptor.elementsCount).map { descriptor.getElementName(it) }.toSet()
}
