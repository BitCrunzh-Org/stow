package app.stow.api

import kotlinx.datetime.LocalDate
import kotlinx.serialization.ExperimentalSerializationApi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * T-3 (spec 002 AC-12): the one JSON configuration the server and the clients
 * share, and the pinned wire format of a task, so both ends read each other
 * and older or newer clients keep working.
 */
@OptIn(ExperimentalSerializationApi::class)
class StowJsonTest {
    @Test
    fun `AC-12 the shared JSON ignores unknown fields and names types with type`() {
        assertTrue(StowJson.configuration.ignoreUnknownKeys, "ignoreUnknownKeys")
        assertEquals("type", StowJson.configuration.classDiscriminator)
        assertTrue(StowJson.configuration.encodeDefaults, "encodeDefaults")
    }

    @Test
    fun `AC-12 a task from a newer version with an unknown field is read and the field ignored`() {
        val withExtra =
            StowJson
                .encodeToString(TaskDto.serializer(), ApiFixtures.fullTask.toDto())
                .replaceFirst("{", """{"colour":"blue","checklist":[{"title":"x"}],""")

        val dto = StowJson.decodeFromString(TaskDto.serializer(), withExtra)

        assertEquals(ApiFixtures.fullTask, dto.toDomain())
    }

    @Test
    fun `AC-12 an action from a newer version with an unknown field is read and the field ignored`() {
        val text =
            """{"type":"mark_done","clientActionId":"a","taskId":"t","repeatDate":"2026-12-15","source":"watch"}"""

        val action = StowJson.decodeFromString(Action.serializer(), text)

        assertEquals(Action.MarkDone("a", "t", LocalDate(2026, 12, 15)), action)
    }

    @Test
    fun `AC-12 a task is written in the pinned wire format with ISO dates and times`() {
        val json = ApiFixtures.jsonObjectOf(TaskDto.serializer(), ApiFixtures.fullTask.toDto())

        assertEquals(StowJson.parseToJsonElement(FULL_TASK_JSON), json)
    }

    @Test
    fun `AC-12 an open task is written with null for its empty fields and the follow-user setting`() {
        val json = ApiFixtures.jsonObjectOf(TaskDto.serializer(), ApiFixtures.plainTask.toDto())

        assertEquals(StowJson.parseToJsonElement(PLAIN_TASK_JSON), json)
    }

    @Test
    fun `AC-12 every repeat rule and cancel setting is written with its pinned type name`() {
        val repeatNames =
            listOf("none", "daily", "weekdays", "every_n_days", "monthly_on_day", "monthly_last_day", "yearly")
        val written =
            ApiFixtures.allRepeatRules.map {
                ApiFixtures.plainTask
                    .copy(repeat = it)
                    .toDto()
                    .repeat
            }

        assertEquals(repeatNames, written.map { ApiFixtures.typeOf(RepeatRuleDto.serializer(), it) })

        val cancelNames = listOf("follow_user", "off", "days", "days")
        val cancels =
            ApiFixtures.allCancelNearNextRepeat.map {
                ApiFixtures.plainTask
                    .copy(cancelNearNextRepeat = it)
                    .toDto()
                    .cancelNearNextRepeat
            }

        assertEquals(cancelNames, cancels.map { ApiFixtures.typeOf(CancelNearNextRepeatDto.serializer(), it) })
    }

    private companion object {
        // Slice 004 AC-1 added "remindBefore" and "ownReminder" to every task;
        // slice 006 AC-1 added "subtasks" (ordered, each with "id" and "title") as the last field.
        val FULL_TASK_JSON =
            """
            {
              "id": "task-dentist",
              "title": "Tandlæge",
              "date": "2026-12-15",
              "type": "APPOINTMENT",
              "timeMode": "FIXED_TIME",
              "time": "08:30",
              "preferredTime": "MORNING",
              "durationMinutes": 45,
              "anchored": true,
              "priority": "HIGH",
              "energy": 3,
              "restAfterMinutes": 15,
              "repeat": {"type": "weekdays", "days": ["MONDAY", "THURSDAY"]},
              "cancelNearNextRepeat": {"type": "days", "n": 2},
              "doneBy": "2026-12-20",
              "autoMoveOff": true,
              "alertHelperAfterMinutes": 90,
              "ifNotDone": "TELL_HELPER",
              "private": true,
              "note": "Husk kortet",
              "remindBefore": "AT_TIME",
              "ownReminder": null,
              "pictogram": null,
              "subtasks": [
                {"id": "s-card", "title": "Find sundhedskortet"},
                {"id": "s-bus", "title": "Tag bus 5A"}
              ]
            }
            """.trimIndent()

        val PLAIN_TASK_JSON =
            """
            {
              "id": "task-laundry",
              "title": "Vasketøj",
              "date": "2026-12-14",
              "type": "HOUSEHOLD",
              "timeMode": "OPEN_FOR_DAY",
              "time": null,
              "preferredTime": "ANY",
              "durationMinutes": 30,
              "anchored": false,
              "priority": "NORMAL",
              "energy": 2,
              "restAfterMinutes": 0,
              "repeat": {"type": "none"},
              "cancelNearNextRepeat": {"type": "follow_user"},
              "doneBy": null,
              "autoMoveOff": false,
              "alertHelperAfterMinutes": null,
              "ifNotDone": "NOTHING",
              "private": false,
              "note": null,
              "remindBefore": "AT_TIME",
              "ownReminder": null,
              "pictogram": null,
              "subtasks": []
            }
            """.trimIndent()
    }
}
