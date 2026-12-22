package app.stow.client.checkins

import app.stow.api.ActorDto
import app.stow.api.MoveReasonDto
import app.stow.api.MoveTargetDto
import app.stow.client.checkins.CheckInFixtures.THURSDAY
import app.stow.client.checkins.CheckInFixtures.TUESDAY
import app.stow.client.checkins.CheckInFixtures.WEDNESDAY
import app.stow.client.checkins.CheckInFixtures.appointment
import app.stow.client.checkins.CheckInFixtures.at
import app.stow.client.checkins.CheckInFixtures.hoursOn
import app.stow.client.checkins.CheckInFixtures.move
import app.stow.client.checkins.CheckInFixtures.occurrenceOf
import app.stow.client.checkins.CheckInFixtures.openTask
import app.stow.client.checkins.CheckInFixtures.plan
import app.stow.client.checkins.CheckInFixtures.zone
import app.stow.client.sync.ShownPlan
import app.stow.domain.FollowUpLevel
import app.stow.domain.FollowUpLevel.DAILY
import app.stow.domain.FollowUpLevel.LIGHT
import app.stow.domain.FollowUpLevel.NONE
import app.stow.domain.OccurrenceStatus
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * T-9 morning note (spec 004 AC-16; *Views* "Follow-up levels and check-ins",
 * "Morning note"; plan 004 "checkins/MorningNote.kt").
 *
 * Required API (package `app.stow.client.checkins`, pure, no I/O, time passed in):
 * - `data class MorningNote(val at: Instant, val moved: Int, val waiting: Int, val today: Int)`:
 *   when the note comes and its three counts; it holds no task text.
 * - `fun morningNote(plan: ShownPlan, date: LocalDate, zone: TimeZone): MorningNote?`:
 *   the note for the morning of [date] at the plan's follow-up level
 *   (`plan.reminders.followUp`), or null when that level sends none.
 *
 * Readings chosen where the spec is open:
 * - The note comes at the start of [date]'s waking hours (that weekday's, from
 *   the plan settings).
 * - "Since the last note" is the time from the start of the previous day's
 *   waking hours (start included) to the start of [date]'s (end excluded),
 *   by the move's `madeAt`. At Light a skipped morning had nothing to tell, so
 *   this gives the same counts as "since the last note that was sent"; the
 *   phone keeps no record of sent notes.
 * - Only the planner's moves count (actor PLANNER, as for the moved mark in
 *   slice 003 AC-34); the user's own moves (by hand, postponed, undo) are not
 *   news to them.
 * - Counts are of tasks, not moves: a task moved twice counts once, in the
 *   bucket of its latest planner move in the window: a move to a slot counts
 *   as moved, a move to the waiting list as waiting; a move to Cancelled or
 *   Expired counts in neither.
 * - Today's count is the Planned occurrences dated [date] whose task is in the
 *   plan (done, waiting or other days' tasks are not counted).
 * - Light sends the note when moved or waiting is above 0; Daily every
 *   morning, also with all counts 0; None never.
 *
 * Scenario: the note for Wednesday 16 December 2026; waking hours 08:00 to
 * 22:00, so the note comes at 08:00 and counts what the planner did from
 * Tuesday 08:00 up to Wednesday 08:00 (for example the server's re-planning
 * Tuesday night at 23:00).
 */
class MorningNoteTest {
    private val laundry = openTask("laundry", TUESDAY)
    private val dishes = openTask("dishes", TUESDAY)
    private val bins = openTask("bins", TUESDAY)

    private val tuesdayNight = at(TUESDAY, 23)

    private fun noteOn(
        plan: ShownPlan,
        date: LocalDate = WEDNESDAY,
    ): MorningNote? {
        val note = morningNote(plan = plan, date = date, zone = zone)
        return note
    }

    /** A plan at [level] where the planner moved laundry to Thursday on Tuesday night. */
    private fun oneMoved(level: FollowUpLevel): ShownPlan {
        val plan =
            plan(
                level,
                tasks = listOf(laundry),
                occurrences = listOf(occurrenceOf(laundry, THURSDAY)),
                moves = listOf(move(1, laundry.id, tuesdayNight)),
            )
        return plan
    }

    /** A plan at [level] where the planner put laundry on the waiting list on Tuesday night. */
    private fun oneWaiting(level: FollowUpLevel): ShownPlan {
        val plan =
            plan(
                level,
                tasks = listOf(laundry),
                occurrences = listOf(occurrenceOf(laundry, TUESDAY, OccurrenceStatus.WAITING)),
                moves = listOf(move(1, laundry.id, tuesdayNight, to = MoveTargetDto.Waiting)),
            )
        return plan
    }

    // Follow-up levels

    @Test
    fun `AC-16 Daily sends the note every morning also when nothing moved`() {
        val note = noteOn(plan(DAILY))

        assertEquals(MorningNote(at = at(WEDNESDAY, 8), moved = 0, waiting = 0, today = 0), note)
    }

    @Test
    fun `AC-16 Light sends no note when nothing moved or entered the waiting list`() {
        val wednesdayTask = openTask("post", WEDNESDAY)

        assertNull(noteOn(plan(LIGHT, tasks = listOf(wednesdayTask))))
    }

    @Test
    fun `AC-16 Light sends the note when the planner moved a task`() {
        val note = noteOn(oneMoved(LIGHT))

        assertEquals(MorningNote(at = at(WEDNESDAY, 8), moved = 1, waiting = 0, today = 0), note)
    }

    @Test
    fun `AC-16 Light sends the note when a task entered the waiting list`() {
        val note = noteOn(oneWaiting(LIGHT))

        assertEquals(MorningNote(at = at(WEDNESDAY, 8), moved = 0, waiting = 1, today = 0), note)
    }

    @Test
    fun `AC-16 None never sends the note even when tasks moved`() {
        assertNull(noteOn(oneMoved(NONE)))
        assertNull(noteOn(oneWaiting(NONE)))
    }

    @Test
    fun `AC-16 with no reminder settings synced yet the note follows the default level Light`() {
        val noSettings = oneMoved(DAILY).copy(reminderSettings = null)

        assertEquals(1, noteOn(noSettings)?.moved)
        assertNull(noteOn(plan(DAILY).copy(reminderSettings = null)))
    }

    // The counts

    @Test
    fun `AC-16 the note gives moved tasks new waiting tasks and today's count together`() {
        val post = openTask("post", WEDNESDAY)
        val shop = openTask("shop", WEDNESDAY)
        val plan =
            plan(
                DAILY,
                tasks = listOf(laundry, dishes, bins, post, shop),
                occurrences =
                    listOf(
                        occurrenceOf(laundry, THURSDAY),
                        occurrenceOf(dishes, WEDNESDAY),
                        occurrenceOf(bins, TUESDAY, OccurrenceStatus.WAITING),
                        occurrenceOf(post),
                        occurrenceOf(shop),
                    ),
                moves =
                    listOf(
                        move(1, laundry.id, tuesdayNight),
                        move(2, dishes.id, tuesdayNight, to = MoveTargetDto.Slot(WEDNESDAY, null)),
                        move(3, bins.id, tuesdayNight, to = MoveTargetDto.Waiting),
                    ),
            )

        assertEquals(MorningNote(at = at(WEDNESDAY, 8), moved = 2, waiting = 1, today = 3), noteOn(plan))
    }

    @Test
    fun `AC-16 a task the planner moved twice since the last note counts once`() {
        val plan =
            oneMoved(DAILY).copy(
                moves =
                    listOf(
                        move(1, laundry.id, at(TUESDAY, 12), to = MoveTargetDto.Slot(WEDNESDAY, null)),
                        move(2, laundry.id, tuesdayNight),
                    ),
            )

        assertEquals(1, noteOn(plan)?.moved)
    }

    @Test
    fun `AC-16 a task moved to the waiting list and then given a slot counts as moved not waiting`() {
        val plan =
            oneMoved(DAILY).copy(
                moves =
                    listOf(
                        move(1, laundry.id, at(TUESDAY, 12), to = MoveTargetDto.Waiting),
                        move(2, laundry.id, tuesdayNight),
                    ),
            )

        val note = noteOn(plan)

        assertEquals(1, note?.moved)
        assertEquals(0, note?.waiting)
    }

    @Test
    fun `AC-16 the user's own moves are not counted`() {
        val plan =
            oneMoved(LIGHT).copy(
                moves =
                    listOf(
                        move(1, laundry.id, tuesdayNight, reason = MoveReasonDto.ByHand, actor = ActorDto.USER),
                        move(2, laundry.id, tuesdayNight, reason = MoveReasonDto.Postponed, actor = ActorDto.USER),
                        move(3, laundry.id, tuesdayNight, reason = MoveReasonDto.Undo, actor = ActorDto.USER),
                    ),
            )

        assertNull(noteOn(plan))
    }

    @Test
    fun `AC-16 a task the planner cancelled or let expire is neither moved nor waiting`() {
        val plan =
            plan(
                DAILY,
                tasks = listOf(laundry, dishes),
                occurrences =
                    listOf(
                        occurrenceOf(laundry, TUESDAY, OccurrenceStatus.CANCELLED),
                        occurrenceOf(dishes, TUESDAY, OccurrenceStatus.EXPIRED),
                    ),
                moves =
                    listOf(
                        move(1, laundry.id, tuesdayNight, to = MoveTargetDto.Cancelled),
                        move(2, dishes.id, tuesdayNight, MoveTargetDto.Expired, MoveReasonDto.DoneByPassed),
                    ),
            )

        val note = noteOn(plan)

        assertEquals(0, note?.moved)
        assertEquals(0, note?.waiting)
    }

    @Test
    fun `AC-16 today's count holds only Planned tasks of that day`() {
        val post = openTask("post", WEDNESDAY)
        val doctor = appointment("doctor", WEDNESDAY, hour = 11)
        val shop = openTask("shop", WEDNESDAY)
        val plan =
            plan(
                DAILY,
                tasks = listOf(laundry, dishes, bins, post, doctor, shop),
                occurrences =
                    listOf(
                        occurrenceOf(post),
                        occurrenceOf(doctor),
                        occurrenceOf(shop, status = OccurrenceStatus.DONE),
                        occurrenceOf(laundry, WEDNESDAY, OccurrenceStatus.SKIPPED),
                        occurrenceOf(dishes, TUESDAY, OccurrenceStatus.WAITING),
                        occurrenceOf(bins, THURSDAY),
                    ),
            )

        assertEquals(2, noteOn(plan)?.today)
    }

    // Since the last note

    @Test
    fun `AC-16 moves before the previous morning's note were told then and are not counted again`() {
        val plan = oneMoved(LIGHT).copy(moves = listOf(move(1, laundry.id, at(TUESDAY, 7, 59))))

        assertNull(noteOn(plan))
    }

    @Test
    fun `AC-16 a move made right at the previous morning's note is counted in the next note`() {
        val plan = oneMoved(LIGHT).copy(moves = listOf(move(1, laundry.id, at(TUESDAY, 8))))

        assertEquals(1, noteOn(plan)?.moved)
    }

    @Test
    fun `AC-16 a move made at or after this morning's note waits for the next note`() {
        val plan = oneMoved(LIGHT).copy(moves = listOf(move(1, laundry.id, at(WEDNESDAY, 8))))

        assertNull(noteOn(plan))
        assertEquals(1, noteOn(plan, THURSDAY)?.moved)
    }

    // Waking hours

    @Test
    fun `AC-16 the note comes at the start of that weekday's waking hours`() {
        val lateWednesday = hoursOn(DayOfWeek.WEDNESDAY, LocalTime(9, 30), LocalTime(22, 0))
        val plan = plan(DAILY, settings = lateWednesday)

        assertEquals(at(WEDNESDAY, 9, 30), noteOn(plan)?.at)
    }

    @Test
    fun `AC-16 a move before a late start of waking hours is still in this morning's note`() {
        val lateWednesday = hoursOn(DayOfWeek.WEDNESDAY, LocalTime(9, 30), LocalTime(22, 0))
        val moves = listOf(move(1, laundry.id, at(WEDNESDAY, 9)))
        val plan = oneMoved(LIGHT).copy(settings = lateWednesday, moves = moves)

        assertEquals(1, noteOn(plan)?.moved)
    }

    @Test
    fun `AC-16 the window starts at the previous day's own start of waking hours`() {
        val earlyTuesday = hoursOn(DayOfWeek.TUESDAY, LocalTime(7, 0), LocalTime(22, 0))
        val moves = listOf(move(1, laundry.id, at(TUESDAY, 7, 30)))
        val plan = oneMoved(LIGHT).copy(settings = earlyTuesday, moves = moves)

        assertEquals(1, noteOn(plan)?.moved)
    }

    @Test
    fun `AC-16 the same plan and day always give the same note`() {
        val plan = oneMoved(DAILY)

        assertEquals(noteOn(plan), noteOn(plan.copy(moves = plan.moves.reversed())))
        assertEquals(noteOn(plan), noteOn(plan))
    }
}
