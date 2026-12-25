package app.stow.domain

import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Slice 003 T-42 (AC-39a; *Tasks* "Task status and repetition" rule 4): what a
 * mark as done remembers, and where the occurrence is once it is taken back.
 * The server and the phone both use these, so they give the same result.
 *
 * Expected API in `Occurrence.kt`:
 *
 *     data class BeforeDone(val status: OccurrenceStatus, val waitingSince: LocalDateTime? = null)
 *
 *     Occurrence(..., val beforeDone: BeforeDone? = null, val takenBackAt: LocalDateTime? = null)
 *
 *     // Done, no longer waiting; beforeDone is the status and waitingSince it had. All else stays.
 *     fun Occurrence.markedDone(): Occurrence
 *
 *     // Back as beforeDone says; takenBackAt is now, exactly, and beforeDone is null again. All else stays.
 *     fun Occurrence.unmarkedDone(anchored: Boolean, now: Now): Occurrence
 *
 * `takenBackAt` is in the user's time, as `waitingSince` is. The wait before
 * re-planning starts there. It is a field of its own, as `postponedTo` also
 * moves the reminder and what Next shows.
 *
 * Readings:
 * - One marked before there was a `beforeDone` goes back as Planned.
 * - An Anchored one that goes back as Planned on a day before today is Missed
 *   at once, as the end of that day would have made it.
 */
class OccurrenceTakenBackTest {
    private val monday = LocalDate(2026, 12, 14)
    private val tuesday = LocalDate(2026, 12, 15)
    private val now = Now(tuesday, LocalTime(14, 0, 30))
    private val takenBack = LocalDateTime(tuesday, now.time)

    /** Nothing in it is as in a new occurrence. */
    private val planned =
        Occurrence(
            taskId = TaskId("laundry"),
            date = tuesday,
            time = LocalTime(9, 0),
            moveCount = 2,
            handPlaced = true,
            notMoved = true,
            postponedTo = LocalTime(9, 30),
            ignoresDoneBy = true,
            overrides = OccurrenceOverrides(title = "Only the towels"),
        )

    @Test
    fun `AC-39a a mark as done remembers the status and changes nothing else`() {
        val expected = planned.copy(status = OccurrenceStatus.DONE, beforeDone = BeforeDone(OccurrenceStatus.PLANNED))

        assertEquals(expected, planned.markedDone())
    }

    @Test
    fun `AC-39a a task ticked in its slot goes back to the same slot as it was`() {
        assertEquals(planned.copy(takenBackAt = takenBack), planned.markedDone().unmarkedDone(anchored = false, now))
    }

    @Test
    fun `AC-39a a task ticked on the waiting list waits again since the time it did before`() {
        val since = LocalDateTime(monday, LocalTime(22, 0))
        val waiting = planned.copy(date = monday, status = OccurrenceStatus.WAITING, waitingSince = since)

        val done = waiting.markedDone()

        assertEquals(null, done.waitingSince)
        assertEquals(BeforeDone(OccurrenceStatus.WAITING, since), done.beforeDone)
        assertEquals(waiting.copy(takenBackAt = takenBack), done.unmarkedDone(anchored = false, now))
    }

    @Test
    fun `AC-39a a missed or expired task that was marked late is missed or expired again`() {
        for (status in listOf(OccurrenceStatus.MISSED, OccurrenceStatus.EXPIRED)) {
            val before = planned.copy(date = monday, status = status)

            val after = before.markedDone().unmarkedDone(anchored = status == OccurrenceStatus.MISSED, now)

            assertEquals(before.copy(takenBackAt = takenBack), after, "$status")
        }
    }

    @Test
    fun `AC-39a an Anchored task done on an earlier day is missed when its tick is taken back`() {
        val yesterday = planned.copy(date = monday).markedDone()

        assertEquals(OccurrenceStatus.MISSED, yesterday.unmarkedDone(anchored = true, now).status)
        assertEquals(OccurrenceStatus.PLANNED, yesterday.unmarkedDone(anchored = false, now).status)
        assertEquals(OccurrenceStatus.PLANNED, planned.markedDone().unmarkedDone(anchored = true, now).status)
    }

    @Test
    fun `AC-39a a mark from before the place was remembered goes back as Planned or as Missed on an earlier day`() {
        val today = planned.copy(status = OccurrenceStatus.DONE)
        val yesterday = today.copy(date = monday)

        assertEquals(planned.copy(takenBackAt = takenBack), today.unmarkedDone(anchored = true, now))
        assertEquals(OccurrenceStatus.MISSED, yesterday.unmarkedDone(anchored = true, now).status)
        assertEquals(OccurrenceStatus.PLANNED, yesterday.unmarkedDone(anchored = false, now).status)
    }

    @Test
    fun `AC-39a a task ticked and taken back twice waits from the second time`() {
        val once = planned.markedDone().unmarkedDone(anchored = false, now)
        val later = Now(tuesday, LocalTime(15, 0))

        val twice = once.markedDone().unmarkedDone(anchored = false, later)

        assertEquals(planned.copy(takenBackAt = LocalDateTime(tuesday, later.time)), twice)
    }
}
