package app.stow.api.helper

import app.stow.api.ActionResult
import app.stow.api.ApiFixtures
import app.stow.api.Routes
import app.stow.api.StowJson
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse

/**
 * Spec 005 T-16, first part, AC-13: "Ask me first" and proposals on the wire. The contract is on
 * `HelperProposalsServerTest` in the server.
 */
class HelperProposalsTest {
    private val plan =
        """{"today": "2026-12-15", "permissions": [], "tasks": [], "occurrences": [], "days": [], "busy": [],
            "waiting": null, "moves": null, "expired": [], "viewSettings": {}"""

    private val task =
        """{"id": "h", "title": "Indkøb", "date": "2026-12-16", "type": "OTHER", "timeMode": "OPEN_FOR_DAY",
            "time": null, "preferredTime": "ANY", "durationMinutes": 30, "anchored": false, "priority": "NORMAL",
            "energy": 1, "restAfterMinutes": 0, "repeat": {"type": "none"},
            "cancelNearNextRepeat": {"type": "follow_user"}, "doneBy": null, "autoMoveOff": false,
            "alertHelperAfterMinutes": null, "ifNotDone": "NOTHING", "note": null, "remindBefore": "AT_TIME",
            "ownReminder": null, "pictogram": null, "addedByHelper": true}"""

    private val helper = """{"nickname": "Bo", "waiting": false, "permissions": ["SEE_PLAN"], "request": null"""

    @Test
    fun `AC-13 a task that waits for the user has a result of its own`() {
        val proposed: ActionResult = ActionResult.Proposed("a-1")

        val json = ApiFixtures.jsonObjectOf(ActionResult.serializer(), proposed)

        assertEquals(StowJson.parseToJsonElement("""{"type": "proposed", "clientActionId": "a-1"}"""), json)
        assertEquals(proposed, StowJson.decodeFromJsonElement(ActionResult.serializer(), json))
    }

    @Test
    fun `AC-13 a helper's plan holds the choice and the proposals and without them reads as off and none`() {
        val old = StowJson.decodeFromString(HelperPlan.serializer(), "$plan}")
        assertEquals(false to emptyList(), old.askFirst to old.proposals)

        val more = """"askFirst": true, "proposals": [{"id": 7, "madeAt": "2026-12-15T08:00:00Z", "task": $task}]"""
        val now = StowJson.decodeFromString(HelperPlan.serializer(), "$plan, $more}")

        assertEquals(true, now.askFirst)
        assertEquals(listOf("Indkøb"), now.proposals.map { it.task.title })
        assertEquals(now, StowJson.decodeFromString(StowJson.encodeToString(HelperPlan.serializer(), now)))
        val written = StowJson.encodeToJsonElement(HelperProposalDto.serializer(), now.proposals.single()).jsonObject
        assertEquals(setOf("id", "madeAt", "task"), written.keys)
    }

    @Test
    fun `AC-13 Ask me first is left out of the user's answer while it is off`() {
        val off = StowJson.decodeFromString(ConnectedHelperDto.serializer(), "$helper}")
        val on = StowJson.decodeFromString(ConnectedHelperDto.serializer(), """$helper, "askFirst": true}""")

        assertEquals(false to true, off.askFirst to on.askFirst)
        assertFalse("askFirst" in StowJson.encodeToJsonElement(ConnectedHelperDto.serializer(), off).jsonObject)
        assertEquals(on, StowJson.decodeFromString(StowJson.encodeToString(ConnectedHelperDto.serializer(), on)))
    }

    @Test
    fun `AC-13 a choice or an answer that is left out is never taken for a yes or a no`() {
        listOf<DeserializationStrategy<Any>>(AskFirstRequest.serializer(), AnswerProposalRequest.serializer()).forEach {
            assertFailsWith<SerializationException> { StowJson.decodeFromString(it, "{}") }
        }
    }

    @Test
    fun `AC-13 Routes names the paths of Ask me first and of the proposals`() {
        assertEquals("/api/helpers/ask-first", Routes.HELPERS_ASK_FIRST)
        assertEquals("/api/helpers/proposals", Routes.HELPERS_PROPOSALS)
        assertEquals("/api/helpers/proposals/{id}", Routes.HELPERS_PROPOSAL)
    }
}
