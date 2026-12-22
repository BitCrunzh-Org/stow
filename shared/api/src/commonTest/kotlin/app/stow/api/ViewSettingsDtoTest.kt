package app.stow.api

import app.stow.api.ApiFixtures.roundTrip
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.SerialKind
import kotlinx.serialization.descriptors.StructureKind
import kotlinx.serialization.descriptors.elementDescriptors
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * T-36 (spec 003 AC-49, AC-35 "kept on the server"; plan 003 "View settings
 * (AC-49, OQ-7 b)"): the view settings type, its defaults from the *Views*
 * "Detail settings" table, the `UpdateViewSettings` action and the change
 * feed field.
 *
 * Required API (the plan names only `ViewSettingsDto` and
 * `Action.UpdateViewSettings`; the rest is fixed here):
 * - `enum class AppViewDto { NEXT, TODAY, WEEK }` in `app.stow.api`.
 * - `@Serializable data class ViewSettingsDto(startView: AppViewDto = NEXT,
 *   todayHidden: Boolean = false, weekHidden: Boolean = false,
 *   calendarOn: Boolean = true, next: NextDetailsDto = NextDetailsDto(),
 *   today: TodayDetailsDto = TodayDetailsDto(), week: WeekDetailsDto = WeekDetailsDto())`.
 *   Only Today and Week can be hidden (Views "Navigation"), so there is no
 *   way to hide Next.
 * - One detail class per view with exactly the details the *Views* table
 *   uses for that view ("Not used" cells have no field), each a `Boolean`
 *   whose default is the table's value:
 *   - `NextDetailsDto(time, anchorIcon, energy, priorityMark, thenLine, doneCount, movedMark, taskNote)`
 *   - `TodayDetailsDto(time, anchorIcon, energy, priorityMark, doneCount, dayLoad, busyTime, movedMark, taskNote)`
 *   - `WeekDetailsDto(time, anchorIcon, energy, priorityMark, doneCount, dayLoad, tasksPerDay, busyTime, movedMark)`
 * - `Action.UpdateViewSettings(clientActionId: String, settings: ViewSettingsDto)`,
 *   written with type name `update_view_settings`.
 * - `ChangeFeed.viewSettings: ViewSettingsDto? = null` (null when the view
 *   settings did not change), as the last field so older code keeps building.
 *
 * T-27c (spec 003 AC-35 "Icons", owner 2026-12-22): each of the three detail
 * classes gets `icons: Boolean = false` ("Vis ikoner") as its last field, so
 * settings saved before it existed read it as off.
 */
class ViewSettingsDtoTest {
    /** Every switch flipped from its default. */
    private val flipped =
        ViewSettingsDto(
            startView = AppViewDto.WEEK,
            todayHidden = true,
            weekHidden = false,
            calendarOn = false,
            next =
                NextDetailsDto(
                    time = false,
                    anchorIcon = false,
                    energy = true,
                    priorityMark = true,
                    thenLine = true,
                    doneCount = true,
                    movedMark = true,
                    taskNote = true,
                    icons = true,
                ),
            today =
                TodayDetailsDto(
                    time = false,
                    anchorIcon = false,
                    energy = true,
                    priorityMark = true,
                    doneCount = false,
                    dayLoad = true,
                    busyTime = false,
                    movedMark = true,
                    taskNote = true,
                    icons = true,
                ),
            week =
                WeekDetailsDto(
                    time = true,
                    anchorIcon = false,
                    energy = true,
                    priorityMark = true,
                    doneCount = true,
                    dayLoad = false,
                    tasksPerDay = false,
                    busyTime = true,
                    movedMark = true,
                    icons = true,
                ),
        )

    // ---- Defaults (Views "Navigation" and "Detail settings") ----

    @Test
    fun `AC-49 by default the app opens on Next with no hidden views and the calendar on`() {
        val defaults = ViewSettingsDto()

        assertEquals(AppViewDto.NEXT, defaults.startView)
        assertFalse(defaults.todayHidden)
        assertFalse(defaults.weekHidden)
        assertTrue(defaults.calendarOn)
    }

    @Test
    fun `AC-49 the Next view details have the Views table defaults`() {
        assertEquals(
            NextDetailsDto(
                time = true,
                anchorIcon = true,
                energy = false,
                priorityMark = false,
                thenLine = false,
                doneCount = false,
                movedMark = false,
                taskNote = false,
            ),
            ViewSettingsDto().next,
        )
    }

    @Test
    fun `AC-49 the Today view details have the Views table defaults`() {
        assertEquals(
            TodayDetailsDto(
                time = true,
                anchorIcon = true,
                energy = false,
                priorityMark = false,
                doneCount = true,
                dayLoad = false,
                busyTime = true,
                movedMark = false,
                taskNote = false,
            ),
            ViewSettingsDto().today,
        )
    }

    @Test
    fun `AC-49 the Week view details have the Views table defaults`() {
        assertEquals(
            WeekDetailsDto(
                time = false,
                anchorIcon = true,
                energy = false,
                priorityMark = false,
                doneCount = false,
                dayLoad = true,
                tasksPerDay = true,
                busyTime = false,
                movedMark = false,
            ),
            ViewSettingsDto().week,
        )
    }

    @Test
    fun `AC-35 each view has a switch only for the details the Views table uses there`() {
        assertEquals(
            setOf(
                "time",
                "anchorIcon",
                "energy",
                "priorityMark",
                "thenLine",
                "doneCount",
                "movedMark",
                "taskNote",
                "icons",
            ),
            fieldNames(NextDetailsDto.serializer().descriptor),
        )
        assertEquals(
            setOf(
                "time",
                "anchorIcon",
                "energy",
                "priorityMark",
                "doneCount",
                "dayLoad",
                "busyTime",
                "movedMark",
                "taskNote",
                "icons",
            ),
            fieldNames(TodayDetailsDto.serializer().descriptor),
        )
        assertEquals(
            setOf(
                "time",
                "anchorIcon",
                "energy",
                "priorityMark",
                "doneCount",
                "dayLoad",
                "tasksPerDay",
                "busyTime",
                "movedMark",
                "icons",
            ),
            fieldNames(WeekDetailsDto.serializer().descriptor),
        )
    }

    @Test
    fun `AC-49 view settings JSON with no fields reads as the defaults`() {
        assertEquals(ViewSettingsDto(), StowJson.decodeFromString(ViewSettingsDto.serializer(), "{}"))
    }

    @Test
    fun `AC-49 view settings JSON with only some details reads the rest as the defaults`() {
        val json = """{"startView":"TODAY","week":{"time":true}}"""

        val read = StowJson.decodeFromString(ViewSettingsDto.serializer(), json)

        assertEquals(
            ViewSettingsDto(startView = AppViewDto.TODAY, week = WeekDetailsDto().copy(time = true)),
            read,
        )
    }

    // ---- Icons (T-27c) ----

    @Test
    fun `AC-35 Vis ikoner is off by default in Next Today and Week`() {
        val defaults = ViewSettingsDto()

        assertFalse(defaults.next.icons)
        assertFalse(defaults.today.icons)
        assertFalse(defaults.week.icons)
    }

    @Test
    fun `AC-35 Vis ikoner is the last field of each view's details`() {
        listOf(
            NextDetailsDto.serializer().descriptor,
            TodayDetailsDto.serializer().descriptor,
            WeekDetailsDto.serializer().descriptor,
        ).forEach { descriptor ->
            assertEquals("icons", descriptor.getElementName(descriptor.elementsCount - 1), descriptor.serialName)
        }
    }

    @Test
    fun `AC-35 view settings saved before Vis ikoner existed read it as off`() {
        val json =
            """{"next":{"time":true,"anchorIcon":true,"energy":true,"priorityMark":false,"thenLine":false,""" +
                """"doneCount":false,"movedMark":false,"taskNote":false},""" +
                """"today":{"time":false},"week":{"dayLoad":false}}"""

        val read = StowJson.decodeFromString(ViewSettingsDto.serializer(), json)

        assertTrue(read.next.energy)
        assertFalse(read.next.icons)
        assertFalse(read.today.icons)
        assertFalse(read.week.icons)
    }

    @Test
    fun `AC-35 Vis ikoner turned on in one view survives the trip and leaves the others off`() {
        val settings = ViewSettingsDto(today = TodayDetailsDto(icons = true))

        val read = roundTrip(ViewSettingsDto.serializer(), settings)

        assertEquals(settings, read)
        assertTrue(read.today.icons)
        assertFalse(read.next.icons)
        assertFalse(read.week.icons)
    }

    @Test
    fun `AC-35 Vis ikoner is written as the icons field`() {
        val json = StowJson.encodeToString(NextDetailsDto.serializer(), NextDetailsDto(icons = true))

        assertTrue("\"icons\":true" in json, json)
    }

    // ---- JSON ----

    @Test
    fun `AC-49 the default view settings survive the trip`() {
        assertEquals(ViewSettingsDto(), roundTrip(ViewSettingsDto.serializer(), ViewSettingsDto()))
    }

    @Test
    fun `AC-49 view settings with every switch flipped survive the trip`() {
        assertEquals(flipped, roundTrip(ViewSettingsDto.serializer(), flipped))
    }

    @Test
    fun `AC-49 every start view survives the trip`() {
        AppViewDto.entries.forEach { view ->
            val settings = ViewSettingsDto(startView = view)
            assertEquals(settings, roundTrip(ViewSettingsDto.serializer(), settings))
        }
    }

    @Test
    fun `AC-49 the start view can be Next Today or Week`() {
        assertEquals(setOf("NEXT", "TODAY", "WEEK"), AppViewDto.entries.map { it.name }.toSet())
    }

    @Test
    fun `AC-49 view settings hold no text so they can hold no task content`() {
        val leaves = leafKinds(ViewSettingsDto.serializer().descriptor)

        assertTrue(leaves.isNotEmpty())
        leaves.forEach { (path, kind) ->
            assertTrue(kind == PrimitiveKind.BOOLEAN || kind == SerialKind.ENUM, "$path is $kind")
        }
    }

    // ---- UpdateViewSettings ----

    @Test
    fun `AC-49 UpdateViewSettings survives the trip as an action`() {
        val action: Action = Action.UpdateViewSettings("v-1", flipped)

        assertEquals(action, roundTrip(Action.serializer(), action))
    }

    @Test
    fun `AC-49 UpdateViewSettings is written with its pinned type name`() {
        val action: Action = Action.UpdateViewSettings("v-1", ViewSettingsDto())

        assertEquals("update_view_settings", ApiFixtures.typeOf(Action.serializer(), action))
    }

    @Test
    fun `AC-49 UpdateViewSettings carries the id the client chose`() {
        assertEquals("v-7", Action.UpdateViewSettings("v-7", ViewSettingsDto()).clientActionId)
    }

    // ---- Change feed ----

    @Test
    fun `AC-49 a change feed with view settings survives the trip`() {
        val feed = emptyFeed().copy(viewSettings = flipped)

        assertEquals(feed, roundTrip(ChangeFeed.serializer(), feed))
    }

    @Test
    fun `AC-49 a change feed without view settings has none`() {
        val feed = emptyFeed()

        assertNull(feed.viewSettings)
        assertEquals(feed, roundTrip(ChangeFeed.serializer(), feed))
    }

    @Test
    fun `AC-49 a change feed from a server that sends no view settings field reads as none`() {
        val json = """{"cursor":3,"tasks":[],"occurrences":[],"moves":[],"settings":null,"tombstones":[]}"""

        assertNull(StowJson.decodeFromString(ChangeFeed.serializer(), json).viewSettings)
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

    /** Every leaf of [descriptor] (primitive or enum) with its path, walking into classes, lists and maps. */
    private fun leafKinds(
        descriptor: SerialDescriptor,
        path: String = descriptor.serialName,
    ): List<Pair<String, SerialKind>> =
        when (descriptor.kind) {
            is PrimitiveKind, SerialKind.ENUM -> {
                listOf(path to descriptor.kind)
            }

            StructureKind.CLASS, StructureKind.OBJECT, StructureKind.LIST, StructureKind.MAP -> {
                descriptor.elementDescriptors.flatMapIndexed { i, element ->
                    leafKinds(element, "$path/${descriptor.getElementName(i)}")
                }
            }

            else -> {
                listOf(path to descriptor.kind)
            }
        }
}
