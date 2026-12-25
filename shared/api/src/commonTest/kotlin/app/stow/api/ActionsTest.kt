package app.stow.api

import app.stow.api.ApiFixtures.MONDAY
import app.stow.api.ApiFixtures.TUESDAY
import app.stow.api.ApiFixtures.roundTrip
import app.stow.domain.CheckInAnswer
import app.stow.domain.CheckInKind
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.serialization.builtins.ListSerializer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * T-3 (spec 002 AC-12, with the action set of AC-14, AC-15 and the results of
 * AC-16): every action and action result survives a JSON round trip as its
 * base type, and each is written with a stable type name so clients of other
 * versions keep working.
 */
class ActionsTest {
    /** One action of every kind AC-15 lists. */
    private val allActions: List<Action> =
        listOf(
            Action.AddTask("a-1", ApiFixtures.fullTask.toDto()),
            Action.EditTask("a-2", ApiFixtures.plainTask.toDto()),
            Action.DeleteTask("a-3", taskId = "task-laundry"),
            Action.MarkDone("a-4", taskId = "task-laundry", repeatDate = MONDAY),
            Action.MarkSkipped("a-5", taskId = "task-laundry", repeatDate = LocalDate(2026, 12, 8)),
            Action.PostponeReminder("a-6", taskId = "task-dentist", repeatDate = TUESDAY, minutes = 15),
            Action.MoveByHand("a-7", "task-laundry", repeatDate = MONDAY, toDate = TUESDAY, toTime = LocalTime(18, 0)),
            Action.Unanchor("a-8", taskId = "task-dentist"),
            Action.PushRestOfToday("a-9", date = TUESDAY),
            Action.UndoMoves("a-10", moveIds = listOf(7L, 8L)),
            Action.ReplanExpired("a-11", taskId = "task-laundry", repeatDate = MONDAY),
            Action.UpdatePlanSettings("a-12", settings = ApiFixtures.settingsDto),
            Action.PostponeToAnotherDay("a-13", taskId = "task-laundry", repeatDate = MONDAY),
            Action.EditOccurrence(
                "a-14",
                taskId = "task-dentist",
                repeatDate = TUESDAY,
                title = "Tandlæge – tag bussen",
                energy = 3,
                durationMinutes = 90,
                note = "Husk kortet",
            ),
            Action.UpdateViewSettings("a-15", settings = ViewSettingsDto()),
            // Slice 004 T-2 (AC-3).
            Action.UpdateReminderSettings("a-16", settings = ReminderSettingsDto()),
            // Slice 004 T-3 (AC-17 to AC-20).
            Action.AnswerCheckIn(
                "a-17",
                kind = CheckInKind.APPOINTMENT,
                taskId = "task-dentist",
                date = MONDAY,
                answer = CheckInAnswer.YES,
            ),
            // Slice 006 T-1 (AC-3).
            Action.MarkSubtask("a-18", taskId = "task-laundry", repeatDate = MONDAY, subtaskId = "s-1", done = true),
            // Slice 003 T-42 (AC-39a).
            Action.UnmarkDone("a-19", taskId = "task-laundry", repeatDate = MONDAY),
        )

    private val actionList = ListSerializer(Action.serializer())

    @Test
    fun `AC-12 a list of every action kind survives the trip as the action base type`() {
        assertEquals(allActions, roundTrip(actionList, allActions))
    }

    @Test
    fun `AC-12 every action kind is written with its pinned type name`() {
        allActions.forEach { action ->
            assertEquals(wireName(action), ApiFixtures.typeOf(Action.serializer(), action))
        }
        assertEquals(allActions.size, allActions.map(::wireName).toSet().size, "one action of each kind")
    }

    @Test
    fun `AC-12 every action carries the id the client chose`() {
        val back = roundTrip(actionList, allActions)

        assertEquals((1..19).map { "a-$it" }, back.map { it.clientActionId })
    }

    @Test
    fun `AC-12 mark done is written in the pinned wire format`() {
        val json = ApiFixtures.jsonObjectOf(Action.serializer(), Action.MarkDone("a-4", "task-laundry", MONDAY))

        val expected =
            StowJson.parseToJsonElement(
                """{"type":"mark_done","clientActionId":"a-4","taskId":"task-laundry","repeatDate":"2026-12-14"}""",
            )
        assertEquals(expected, json)
    }

    @Test
    fun `AC-12 a mark done written by a client is read back as mark done`() {
        val text = """{"type":"mark_done","clientActionId":"x-1","taskId":"t-1","repeatDate":"2026-12-01"}"""

        val action = StowJson.decodeFromString(Action.serializer(), text)

        assertEquals(Action.MarkDone("x-1", "t-1", LocalDate(2026, 12, 1)), action)
    }

    @Test
    fun `AC-39a taking a mark as done back is written and read in the pinned wire format`() {
        val text = """{"type":"unmark_done","clientActionId":"u-1","taskId":"task-laundry","repeatDate":"2026-12-14"}"""
        val action: Action = Action.UnmarkDone("u-1", "task-laundry", MONDAY)

        assertEquals(StowJson.parseToJsonElement(text), ApiFixtures.jsonObjectOf(Action.serializer(), action))
        assertEquals(action, StowJson.decodeFromString(Action.serializer(), text))
    }

    @Test
    fun `AC-15 marking done or skipped keeps the occurrence date a week back for late marking`() {
        val weekAgo = LocalDate(2026, 12, 8)
        val actions: List<Action> =
            listOf(Action.MarkDone("d", "task-laundry", weekAgo), Action.MarkSkipped("s", "task-laundry", weekAgo))

        val back = roundTrip(actionList, actions)

        assertEquals(actions, back)
    }

    @Test
    fun `AC-15 a reminder can be postponed by 15 30 or 60 minutes`() {
        listOf(15, 30, 60).forEach { minutes ->
            val action: Action = Action.PostponeReminder("p-$minutes", "task-dentist", TUESDAY, minutes)

            assertEquals(action, roundTrip(Action.serializer(), action), "$minutes minutes")
        }
    }

    @Test
    fun `AC-15 postponing a reminder by any other number of minutes is refused`() {
        listOf(0, 10, 20, 45, 90).forEach { minutes ->
            assertFailsWith<IllegalArgumentException>("$minutes minutes") {
                Action.PostponeReminder("p", "task-dentist", TUESDAY, minutes)
            }
        }
    }

    @Test
    fun `AC-15 a postpone by 20 minutes from a client is refused when read`() {
        val text =
            """{"type":"postpone_reminder","clientActionId":"p","taskId":"t","repeatDate":"2026-12-15","minutes":20}"""

        assertFailsWith<IllegalArgumentException> { StowJson.decodeFromString(Action.serializer(), text) }
    }

    @Test
    fun `AC-15 a hand move to a day with no time for an open task survives the trip`() {
        val action: Action =
            Action.MoveByHand("m", "task-laundry", MONDAY, toDate = LocalDate(2027, 1, 5), toTime = null)

        assertEquals(action, roundTrip(Action.serializer(), action))
    }

    @Test
    fun `AC-15 undo needs at least one move`() {
        assertFailsWith<IllegalArgumentException> { Action.UndoMoves("u", moveIds = emptyList()) }
    }

    @Test
    fun `AC-34 of spec 005 undo names either moves or the action that pushed the day`() {
        val push: Action = Action.UndoMoves("u", pushActionId = "p")

        assertEquals(push, roundTrip(Action.serializer(), push))
        val fromOlderPhone = """{"type":"undo_moves","clientActionId":"u","moveIds":[7]}"""
        assertEquals(
            Action.UndoMoves("u", moveIds = listOf(7L)),
            StowJson.decodeFromString(Action.serializer(), fromOlderPhone),
        )
        assertFailsWith<IllegalArgumentException> { Action.UndoMoves("u", listOf(7L), pushActionId = "p") }
    }

    @Test
    fun `AC-47 postpone to another day is written in the pinned wire format`() {
        val action = Action.PostponeToAnotherDay("a-13", taskId = "task-laundry", repeatDate = MONDAY)

        val json = ApiFixtures.jsonObjectOf(Action.serializer(), action)

        val expected =
            StowJson.parseToJsonElement(
                """{"type":"postpone_to_another_day","clientActionId":"a-13","taskId":"task-laundry",""" +
                    """"repeatDate":"2026-12-14"}""",
            )
        assertEquals(expected, json)
    }

    @Test
    fun `AC-47 a postpone to another day written by a client is read back with its task and repeat date`() {
        val text =
            """{"type":"postpone_to_another_day","clientActionId":"x-2","taskId":"t-1","repeatDate":"2026-12-15"}"""

        val action = StowJson.decodeFromString(Action.serializer(), text)

        assertEquals(Action.PostponeToAnotherDay("x-2", "t-1", LocalDate(2026, 12, 15)), action)
    }

    @Test
    fun `AC-48 an edit of one time is written in the pinned wire format`() {
        val action =
            Action.EditOccurrence(
                "a-14",
                taskId = "task-dentist",
                repeatDate = TUESDAY,
                title = "Tandlæge – tag bussen",
                energy = 3,
                durationMinutes = 90,
                note = "Husk kortet",
            )

        val json = ApiFixtures.jsonObjectOf(Action.serializer(), action)

        val expected =
            StowJson.parseToJsonElement(
                """{"type":"edit_occurrence","clientActionId":"a-14","taskId":"task-dentist",""" +
                    """"repeatDate":"2026-12-15","title":"Tandlæge – tag bussen","energy":3,""" +
                    """"durationMinutes":90,"note":"Husk kortet","ownReminder":null}""",
            )
        assertEquals(expected, json)
    }

    @Test
    fun `AC-48 an edit of one time that changes only the energy keeps the other fields empty on the trip`() {
        val action: Action = Action.EditOccurrence("e-1", taskId = "task-laundry", repeatDate = MONDAY, energy = 1)

        val back = roundTrip(Action.serializer(), action) as Action.EditOccurrence

        assertEquals(action, back)
        assertEquals(listOf(null, 1, null, null), listOf(back.title, back.energy, back.durationMinutes, back.note))
    }

    @Test
    fun `AC-48 an edit of one time written by a client with only some fields is read back with the rest empty`() {
        val text =
            """{"type":"edit_occurrence","clientActionId":"x-3","taskId":"t-1","repeatDate":"2026-12-15",""" +
                """"title":"Kun i dag"}"""

        val action = StowJson.decodeFromString(Action.serializer(), text)

        assertEquals(Action.EditOccurrence("x-3", "t-1", LocalDate(2026, 12, 15), title = "Kun i dag"), action)
    }

    @Test
    fun `AC-48 an edit of one time with every field empty means all the same as the series`() {
        val action = Action.EditOccurrence("e-2", taskId = "task-laundry", repeatDate = MONDAY)

        val fields = listOf(action.title, action.energy, action.durationMinutes, action.note)
        assertEquals(listOf(null, null, null, null), fields)
        assertEquals(action, roundTrip(Action.serializer(), action))
    }

    @Test
    fun `AC-15 changing plan settings carries the time zone day limits waking hours and busy time`() {
        val action = Action.UpdatePlanSettings("s", ApiFixtures.settingsDto)

        val back = roundTrip(Action.serializer(), action) as Action.UpdatePlanSettings

        assertEquals(ApiFixtures.TIME_ZONE, back.settings.timeZone)
        assertEquals(ApiFixtures.customLimits, back.settings.toDayLimits())
        assertEquals(ApiFixtures.customSettings.wakingHours, back.settings.toUserSettings().wakingHours)
        assertEquals(ApiFixtures.customBusy.size, back.settings.toBusyBlocks().size)
    }

    // Results

    @Test
    fun `AC-16 applied and rejected results with every reason survive the trip`() {
        val results: List<ActionResult> =
            listOf<ActionResult>(ActionResult.Applied("a-1")) +
                RejectReason.entries.mapIndexed { i, reason -> ActionResult.Rejected("r-$i", reason) }

        assertEquals(results, roundTrip(ListSerializer(ActionResult.serializer()), results))
    }

    @Test
    fun `AC-16 results are written with the pinned type names`() {
        assertEquals("applied", ApiFixtures.typeOf(ActionResult.serializer(), ActionResult.Applied("a")))
        assertEquals(
            "rejected",
            ApiFixtures.typeOf(ActionResult.serializer(), ActionResult.Rejected("a", RejectReason.ANCHORED)),
        )
    }

    @Test
    fun `AC-16 a rejected result is written with its reason code`() {
        val rejected = ActionResult.Rejected("a-7", RejectReason.ANCHORED)

        val json = ApiFixtures.jsonObjectOf(ActionResult.serializer(), rejected)

        val expected = StowJson.parseToJsonElement("""{"type":"rejected","clientActionId":"a-7","reason":"ANCHORED"}""")
        assertEquals(expected, json)
    }

    @Test
    fun `AC-16 the reject reasons cover a deleted task an Anchored task too late and not applicable`() {
        val names = RejectReason.entries.map { it.name }

        assertTrue(
            names.containsAll(listOf("TASK_NOT_FOUND", "ANCHORED", "TOO_LATE", "NOT_APPLICABLE")),
            "reject reasons were $names",
        )
    }

    @Test
    fun `AC-29 of spec 005 a helper without permission has a reason of its own and a helper is an actor`() {
        assertTrue("NOT_ALLOWED" in RejectReason.entries.map { it.name })
        assertEquals(listOf("PLANNER", "USER", "HELPER"), ActorDto.entries.map { it.name })
    }

    /** Exhaustive, so a new action fails to compile here until its wire name is pinned. */
    @Suppress("CyclomaticComplexMethod") // one branch per action kind, by design
    private fun wireName(action: Action): String =
        when (action) {
            is Action.AddTask -> "add_task"
            is Action.EditTask -> "edit_task"
            is Action.DeleteTask -> "delete_task"
            is Action.MarkDone -> "mark_done"
            is Action.MarkSkipped -> "mark_skipped"
            is Action.PostponeReminder -> "postpone_reminder"
            is Action.MoveByHand -> "move_by_hand"
            is Action.Unanchor -> "unanchor"
            is Action.PushRestOfToday -> "push_rest_of_today"
            is Action.UndoMoves -> "undo_moves"
            is Action.ReplanExpired -> "replan_expired"
            is Action.UpdatePlanSettings -> "update_plan_settings"
            is Action.PostponeToAnotherDay -> "postpone_to_another_day"
            is Action.EditOccurrence -> "edit_occurrence"
            is Action.UpdateViewSettings -> "update_view_settings"
            is Action.UpdateReminderSettings -> "update_reminder_settings"
            is Action.AnswerCheckIn -> "answer_check_in"
            is Action.MarkSubtask -> "mark_subtask"
            is Action.UnmarkDone -> "unmark_done"
        }
}
