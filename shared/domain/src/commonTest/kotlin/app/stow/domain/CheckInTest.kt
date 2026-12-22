package app.stow.domain

import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Slice 004 T-3 check-in answers (spec 004 AC-17 to AC-20; plan 004 "Domain
 * and API": `CheckIn(kind, taskId?, date, answer?, dismissed)`; OQ-2 decided:
 * end-of-day answers are kept on the server, for the user only).
 *
 * Expected API (plan 004 names `CheckIn` and the three kinds; the answer enum
 * and the helpers on the kind are fixed here):
 *
 *     enum class CheckInKind { APPOINTMENT, KEEPS_SLIDING, DAY_FEELING }
 *         val CheckInKind.answers: Set<CheckInAnswer>
 *             // APPOINTMENT: YES, NO
 *             // KEEPS_SLIDING: KEEP, SMALLER, LET_GO
 *             // DAY_FEELING: LIGHTER, AS_PLANNED, HEAVIER
 *         val CheckInKind.taskBound: Boolean   // true for APPOINTMENT and KEEPS_SLIDING
 *     enum class CheckInAnswer { YES, NO, KEEP, SMALLER, LET_GO, LIGHTER, AS_PLANNED, HEAVIER }
 *     data class CheckIn(
 *         val kind: CheckInKind,
 *         val taskId: TaskId?,        // set for a task-bound kind, null for DAY_FEELING
 *         val date: LocalDate,        // the day the question is about
 *         val answer: CheckInAnswer?, // null = dismissed without an answer (AC-20)
 *     ) { val dismissed: Boolean }    // true exactly when answer is null
 *
 * An answer that does not belong to the kind, or a task id where the kind
 * has none (or none where it needs one), is refused with
 * [IllegalArgumentException], as the other domain types refuse values.
 * A check-in holds only ids, a date and enums: never task text.
 */
class CheckInTest {
    private val tuesday = LocalDate(2026, 12, 15)
    private val dentist = TaskId("task-dentist")

    @Test
    fun `AC-17 the appointment question is answered yes or no`() {
        assertEquals(setOf(CheckInAnswer.YES, CheckInAnswer.NO), CheckInKind.APPOINTMENT.answers)
    }

    @Test
    fun `AC-18 the keeps sliding question is answered keep make smaller or let it go`() {
        assertEquals(
            setOf(CheckInAnswer.KEEP, CheckInAnswer.SMALLER, CheckInAnswer.LET_GO),
            CheckInKind.KEEPS_SLIDING.answers,
        )
    }

    @Test
    fun `AC-19 the end-of-day question is answered lighter as planned or heavier`() {
        assertEquals(
            setOf(CheckInAnswer.LIGHTER, CheckInAnswer.AS_PLANNED, CheckInAnswer.HEAVIER),
            CheckInKind.DAY_FEELING.answers,
        )
    }

    @Test
    fun `AC-17 every answer belongs to exactly one kind of question`() {
        CheckInAnswer.entries.forEach { answer ->
            assertEquals(1, CheckInKind.entries.count { answer in it.answers }, "$answer")
        }
    }

    @Test
    fun `AC-17 the appointment and keeps sliding questions are about a task and the end-of-day one is not`() {
        assertTrue(CheckInKind.APPOINTMENT.taskBound)
        assertTrue(CheckInKind.KEEPS_SLIDING.taskBound)
        assertFalse(CheckInKind.DAY_FEELING.taskBound)
    }

    @Test
    fun `AC-17 an appointment answer names its task and day`() {
        val checkIn = CheckIn(CheckInKind.APPOINTMENT, dentist, tuesday, CheckInAnswer.YES)

        assertEquals(dentist, checkIn.taskId)
        assertEquals(tuesday, checkIn.date)
        assertEquals(CheckInAnswer.YES, checkIn.answer)
        assertFalse(checkIn.dismissed)
    }

    @Test
    fun `AC-19 an end-of-day answer names only its day`() {
        val checkIn = CheckIn(CheckInKind.DAY_FEELING, null, tuesday, CheckInAnswer.HEAVIER)

        assertNull(checkIn.taskId)
        assertEquals(CheckInAnswer.HEAVIER, checkIn.answer)
        assertFalse(checkIn.dismissed)
    }

    @Test
    fun `AC-20 a check-in without an answer is dismissed`() {
        val dismissed =
            listOf(
                CheckIn(CheckInKind.APPOINTMENT, dentist, tuesday, null),
                CheckIn(CheckInKind.KEEPS_SLIDING, dentist, tuesday, null),
                CheckIn(CheckInKind.DAY_FEELING, null, tuesday, null),
            )

        dismissed.forEach { assertTrue(it.dismissed, "${it.kind}") }
    }

    @Test
    fun `AC-17 every right answer for each kind is accepted`() {
        CheckInKind.entries.forEach { kind ->
            val taskId = if (kind.taskBound) dentist else null
            kind.answers.forEach { answer ->
                assertEquals(answer, CheckIn(kind, taskId, tuesday, answer).answer, "$kind $answer")
            }
        }
    }

    @Test
    fun `AC-17 an answer from another kind of question is refused`() {
        CheckInKind.entries.forEach { kind ->
            val taskId = if (kind.taskBound) dentist else null
            (CheckInAnswer.entries - kind.answers).forEach { answer ->
                assertFailsWith<IllegalArgumentException>("$kind $answer") {
                    CheckIn(kind, taskId, tuesday, answer)
                }
            }
        }
    }

    @Test
    fun `AC-17 an appointment or keeps sliding check-in without a task is refused`() {
        assertFailsWith<IllegalArgumentException> {
            CheckIn(CheckInKind.APPOINTMENT, null, tuesday, CheckInAnswer.YES)
        }
        assertFailsWith<IllegalArgumentException> {
            CheckIn(CheckInKind.KEEPS_SLIDING, null, tuesday, CheckInAnswer.KEEP)
        }
        assertFailsWith<IllegalArgumentException> {
            CheckIn(CheckInKind.APPOINTMENT, null, tuesday, null)
        }
    }

    @Test
    fun `AC-19 an end-of-day check-in that names a task is refused`() {
        assertFailsWith<IllegalArgumentException> {
            CheckIn(CheckInKind.DAY_FEELING, dentist, tuesday, CheckInAnswer.LIGHTER)
        }
        assertFailsWith<IllegalArgumentException> {
            CheckIn(CheckInKind.DAY_FEELING, dentist, tuesday, null)
        }
    }
}
