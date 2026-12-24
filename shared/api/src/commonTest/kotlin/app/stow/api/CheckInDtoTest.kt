package app.stow.api

import app.stow.api.ApiFixtures.MONDAY
import app.stow.api.ApiFixtures.TUESDAY
import app.stow.api.ApiFixtures.jsonObjectOf
import app.stow.api.ApiFixtures.roundTrip
import app.stow.domain.CheckIn
import app.stow.domain.CheckInAnswer
import app.stow.domain.CheckInKind
import app.stow.domain.TaskId
import kotlinx.serialization.SerializationException
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.SerialKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Slice 004 T-3 check-in answers on the wire (spec 004 AC-17 to AC-20; plan
 * 004 "Domain and API": `CheckIn`, `AnswerCheckIn(kind, taskId?, date,
 * answer?)` with "answer null = dismissed"; plan "Server": "the feed sends
 * `KEEPS_SLIDING`"; OQ-2 decided: end-of-day answers on the server, user only).
 *
 * Expected API:
 *
 *     @Serializable data class CheckInDto(
 *         val kind: CheckInKind,
 *         val taskId: String? = null,
 *         val date: LocalDate,
 *         val answer: CheckInAnswer? = null,
 *     ) { val dismissed: Boolean }           // answer == null; not a JSON field of its own
 *     fun CheckIn.toDto(): CheckInDto
 *     fun CheckInDto.toDomain(): CheckIn     // throws IllegalArgumentException like CheckIn does
 *     Action.AnswerCheckIn(
 *         clientActionId: String,
 *         kind: CheckInKind,
 *         taskId: String? = null,
 *         date: LocalDate,
 *         answer: CheckInAnswer? = null,     // null = dismissed
 *     )                                      // type name "answer_check_in"
 *     ChangeFeed(...,
 *         val checkIns: List<CheckInDto> = emptyList(),
 *         val signals: List<SignalDto> = emptyList(),
 *     )                                      // both after reminderSettings
 *
 * The kinds and answers are the domain enums, written by name. The DTO and
 * the action do not refuse a wrong answer for the kind themselves (so the
 * server can answer `400 invalid_actions`); [toDomain] does. A feed from an
 * older server, without the two new lists, reads as empty lists.
 */
class CheckInDtoTest {
    private val appointmentYes = CheckInDto(CheckInKind.APPOINTMENT, "task-dentist", MONDAY, CheckInAnswer.YES)
    private val dayHeavier = CheckInDto(CheckInKind.DAY_FEELING, null, TUESDAY, CheckInAnswer.HEAVIER)
    private val slidingDismissed = CheckInDto(CheckInKind.KEEPS_SLIDING, "task-laundry", TUESDAY, null)

    // ---------------------------------------------------------------- CheckInDto

    @Test
    fun `AC-17 an appointment answer is written in the pinned wire format`() {
        val expected =
            StowJson.parseToJsonElement(
                """{"kind":"APPOINTMENT","taskId":"task-dentist","date":"2026-12-14","answer":"YES"}""",
            )

        assertEquals(expected, jsonObjectOf(CheckInDto.serializer(), appointmentYes))
    }

    @Test
    fun `AC-19 an end-of-day answer without a task survives the trip`() {
        assertEquals(dayHeavier, roundTrip(CheckInDto.serializer(), dayHeavier))
    }

    @Test
    fun `AC-20 a dismissed check-in survives the trip and is dismissed`() {
        val back = roundTrip(CheckInDto.serializer(), slidingDismissed)

        assertEquals(slidingDismissed, back)
        assertNull(back.answer)
        assertTrue(back.dismissed)
        assertFalse(appointmentYes.dismissed)
    }

    @Test
    fun `AC-20 check-in JSON without a task or an answer reads as a dismissed end-of-day check-in`() {
        val read = StowJson.decodeFromString(CheckInDto.serializer(), """{"kind":"DAY_FEELING","date":"2026-12-15"}""")

        assertEquals(CheckInDto(CheckInKind.DAY_FEELING, null, TUESDAY, null), read)
        assertTrue(read.dismissed)
    }

    @Test
    fun `AC-17 every kind with each of its answers survives the trip`() {
        CheckInKind.entries.forEach { kind ->
            val taskId = if (kind.taskBound) "task-laundry" else null
            kind.answers.forEach { answer ->
                val dto = CheckInDto(kind, taskId, TUESDAY, answer)
                assertEquals(dto, roundTrip(CheckInDto.serializer(), dto), "$kind $answer")
            }
        }
    }

    @Test
    fun `AC-17 an unknown kind or answer in JSON is refused`() {
        assertFailsWith<SerializationException> {
            StowJson.decodeFromString(CheckInDto.serializer(), """{"kind":"MOOD","date":"2026-12-15"}""")
        }
        assertFailsWith<SerializationException> {
            StowJson.decodeFromString(
                CheckInDto.serializer(),
                """{"kind":"DAY_FEELING","date":"2026-12-15","answer":"GREAT"}""",
            )
        }
    }

    @Test
    fun `AC-19 a check-in holds only a task id a date and enums so it can hold no task text`() {
        val descriptor = CheckInDto.serializer().descriptor
        val names = (0 until descriptor.elementsCount).map { descriptor.getElementName(it) }.toSet()

        assertEquals(setOf("kind", "taskId", "date", "answer"), names)

        fun kindOf(name: String) = descriptor.getElementDescriptor(descriptor.getElementIndex(name)).kind

        assertEquals(SerialKind.ENUM, kindOf("kind"))
        assertEquals(SerialKind.ENUM, kindOf("answer"))
        assertEquals(PrimitiveKind.STRING, kindOf("taskId"))
    }

    // ---------------------------------------------------------------- domain mapping

    @Test
    fun `AC-17 a check-in maps to the domain and back unchanged`() {
        listOf(appointmentYes, dayHeavier, slidingDismissed).forEach { dto ->
            val domain = dto.toDomain()

            assertEquals(dto.kind, domain.kind)
            assertEquals(dto.taskId, domain.taskId?.value)
            assertEquals(dto.date, domain.date)
            assertEquals(dto.answer, domain.answer)
            assertEquals(dto, domain.toDto())
        }
    }

    @Test
    fun `AC-17 a domain check-in maps to the DTO with its task id`() {
        val domain = CheckIn(CheckInKind.KEEPS_SLIDING, TaskId("task-laundry"), TUESDAY, CheckInAnswer.LET_GO)

        assertEquals(
            CheckInDto(CheckInKind.KEEPS_SLIDING, "task-laundry", TUESDAY, CheckInAnswer.LET_GO),
            domain.toDto(),
        )
    }

    @Test
    fun `AC-17 a DTO with an answer from another kind is refused when mapped to the domain`() {
        assertFailsWith<IllegalArgumentException> {
            CheckInDto(CheckInKind.APPOINTMENT, "task-dentist", MONDAY, CheckInAnswer.KEEP).toDomain()
        }
        assertFailsWith<IllegalArgumentException> {
            CheckInDto(CheckInKind.DAY_FEELING, null, MONDAY, CheckInAnswer.YES).toDomain()
        }
    }

    @Test
    fun `AC-17 a DTO whose task id does not fit its kind is refused when mapped to the domain`() {
        assertFailsWith<IllegalArgumentException> {
            CheckInDto(CheckInKind.APPOINTMENT, null, MONDAY, CheckInAnswer.YES).toDomain()
        }
        assertFailsWith<IllegalArgumentException> {
            CheckInDto(CheckInKind.DAY_FEELING, "task-dentist", MONDAY, CheckInAnswer.LIGHTER).toDomain()
        }
    }

    // ---------------------------------------------------------------- AnswerCheckIn

    @Test
    fun `AC-17 AnswerCheckIn is written in the pinned wire format`() {
        val action: Action =
            Action.AnswerCheckIn("c-1", CheckInKind.APPOINTMENT, "task-dentist", MONDAY, CheckInAnswer.NO)

        val expected =
            StowJson.parseToJsonElement(
                """{"type":"answer_check_in","clientActionId":"c-1","kind":"APPOINTMENT",""" +
                    """"taskId":"task-dentist","date":"2026-12-14","answer":"NO"}""",
            )
        assertEquals(expected, jsonObjectOf(Action.serializer(), action))
    }

    @Test
    fun `AC-19 an end-of-day AnswerCheckIn without a task survives the trip as an action`() {
        val action: Action = Action.AnswerCheckIn("c-2", CheckInKind.DAY_FEELING, null, TUESDAY, CheckInAnswer.LIGHTER)

        assertEquals(action, roundTrip(Action.serializer(), action))
    }

    @Test
    fun `AC-20 an AnswerCheckIn without an answer is a dismissal and survives the trip`() {
        val action: Action = Action.AnswerCheckIn("c-3", CheckInKind.KEEPS_SLIDING, "task-laundry", TUESDAY, null)

        val back = roundTrip(Action.serializer(), action)

        assertEquals(action, back)
        assertNull((back as Action.AnswerCheckIn).answer)
    }

    @Test
    fun `AC-20 AnswerCheckIn JSON without a task or an answer reads them as none`() {
        val text = """{"type":"answer_check_in","clientActionId":"x-1","kind":"DAY_FEELING","date":"2026-12-15"}"""

        val action = StowJson.decodeFromString(Action.serializer(), text)

        assertEquals(Action.AnswerCheckIn("x-1", CheckInKind.DAY_FEELING, null, TUESDAY, null), action)
    }

    @Test
    fun `AC-17 AnswerCheckIn carries the id the client chose`() {
        val action = Action.AnswerCheckIn("c-9", CheckInKind.DAY_FEELING, null, TUESDAY, CheckInAnswer.AS_PLANNED)

        assertEquals("c-9", action.clientActionId)
    }

    /** Slice 005 T-24. The formats above are also those without a smaller task. */
    @Test
    fun `AC-39 a smaller task is sent with its answer as only a title and an energy`() {
        val smaller = SmallerTaskDto("Halvdelen", 1)
        val action: Action =
            Action.AnswerCheckIn("c-4", CheckInKind.KEEPS_SLIDING, "t", TUESDAY, CheckInAnswer.SMALLER, smaller)

        val expected =
            StowJson.parseToJsonElement(
                """{"type":"answer_check_in","clientActionId":"c-4","kind":"KEEPS_SLIDING","taskId":"t",""" +
                    """"date":"2026-12-15","answer":"SMALLER","smaller":{"title":"Halvdelen","energy":1}}""",
            )
        assertEquals(expected, jsonObjectOf(Action.serializer(), action))
        assertEquals(action, roundTrip(Action.serializer(), action))
    }

    // ---------------------------------------------------------------- change feed

    @Test
    fun `AC-20 a change feed with check-ins survives the trip`() {
        val feed = emptyFeed().copy(checkIns = listOf(appointmentYes, dayHeavier, slidingDismissed))

        assertEquals(feed, roundTrip(ChangeFeed.serializer(), feed))
    }

    @Test
    fun `AC-18 a change feed with a keeps sliding signal survives the trip`() {
        val signal = SignalDto(SignalKindDto.KEEPS_SLIDING, "task-laundry", TUESDAY)
        val feed = emptyFeed().copy(signals = listOf(signal))

        assertEquals(listOf(signal), roundTrip(ChangeFeed.serializer(), feed).signals)
    }

    @Test
    fun `AC-20 a change feed has no check-ins and no signals unless they are given`() {
        val feed = emptyFeed()

        assertEquals(emptyList(), feed.checkIns)
        assertEquals(emptyList(), feed.signals)
    }

    @Test
    fun `AC-20 a change feed from a server that sends no check-ins or signals reads them as empty`() {
        val json =
            """{"cursor":3,"tasks":[],"occurrences":[],"moves":[],"settings":null,"tombstones":[],""" +
                """"viewSettings":null,"reminderSettings":null}"""

        val read = StowJson.decodeFromString(ChangeFeed.serializer(), json)

        assertEquals(emptyList(), read.checkIns)
        assertEquals(emptyList(), read.signals)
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
}
