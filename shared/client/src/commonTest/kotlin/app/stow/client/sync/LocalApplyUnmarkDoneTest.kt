package app.stow.client.sync

import app.stow.api.Action
import app.stow.api.BeforeDoneDto
import app.stow.api.OccurrenceDto
import app.stow.api.TaskDto
import app.stow.client.reminders.ReminderFixtures
import app.stow.client.reminders.ReminderFixtures.remind
import app.stow.client.store.ServerCopy
import app.stow.client.store.StoreFixtures.MONDAY
import app.stow.client.store.StoreFixtures.TUESDAY
import app.stow.client.store.StoreFixtures.occurrence
import app.stow.client.store.StoreFixtures.settings
import app.stow.client.store.StoreFixtures.task
import app.stow.client.views.NextTask
import app.stow.client.views.TodayModel
import app.stow.domain.Now
import app.stow.domain.OccurrenceStatus
import app.stow.domain.ReminderSettings
import app.stow.domain.TimeMode
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.minus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Slice 003 T-42 (AC-39a, with AC-13 and AC-16): the phone shows a tick that
 * was taken back at once, offline too, by the rules of the server
 * (`UnmarkDoneActionTest`): `Occurrence.unmarkedDone` of `shared/domain`, for a
 * Done occurrence up to the late-marking limit back.
 *
 * Reminders, Next and Today need nothing new. `takenBackAt` is only for the
 * planner; `postponedTo` stays what it was, so the task shows and reminds as if
 * it had never been ticked, and a reminder whose time has gone by does not come.
 *
 * It is Tuesday 15 December 2026, 14:20, and tasks can be marked 3 days late.
 */
class LocalApplyUnmarkDoneTest {
    private val now = Now(TUESDAY, LocalTime(14, 20))
    private val takenBackAt = LocalDateTime(TUESDAY, now.time)

    private val laundry = task("laundry", date = TUESDAY)
    private val gym =
        task("gym", title = "Træning", date = TUESDAY).copy(timeMode = TimeMode.FIXED_TIME, time = LocalTime(14, 0))

    private fun copyOf(
        task: TaskDto,
        vararg occurrences: OccurrenceDto,
    ) = ServerCopy(listOf(task), occurrences.toList(), emptyList(), settings())

    private fun shown(
        copy: ServerCopy,
        vararg unsent: Action,
    ): ShownPlan = LocalApply.shownPlan(copy, unsent.toList(), now)

    private fun done(of: OccurrenceDto) = Action.MarkDone("done", of.taskId, of.repeatDate)

    private fun back(of: OccurrenceDto) = Action.UnmarkDone("back", of.taskId, of.repeatDate)

    private fun daysAgo(days: Int): LocalDate = TUESDAY.minus(days, DateTimeUnit.DAY)

    @Test
    fun `AC-39a a task ticked and taken back offline is where it was with its subtask ticks`() {
        val planned =
            occurrence("occ", "laundry", TUESDAY)
                .copy(moveCount = 2, handPlaced = true, notMoved = true, subtasksDone = listOf("s1"))
        val waiting =
            occurrence("occ", "laundry", MONDAY, OccurrenceStatus.WAITING)
                .copy(waitingSince = LocalDateTime(MONDAY, LocalTime(22, 0)))
        val missed = occurrence("occ", "laundry", MONDAY, OccurrenceStatus.MISSED)

        for (before in listOf(planned, waiting, missed)) {
            val copy = copyOf(laundry, before)

            assertEquals(OccurrenceStatus.DONE, shown(copy, done(before)).occurrences.single().status)
            assertEquals(
                listOf(before.copy(takenBackAt = takenBackAt)),
                shown(copy, done(before), back(before)).occurrences,
                "${before.status}",
            )
        }
    }

    @Test
    fun `AC-39a a mark the server already has is taken back offline to the place that came with it`() {
        val waiting =
            occurrence("occ", "laundry", MONDAY, OccurrenceStatus.WAITING)
                .copy(waitingSince = LocalDateTime(MONDAY, LocalTime(22, 0)), subtasksDone = listOf("s1"))
        val synced = copyOf(laundry, shown(copyOf(laundry, waiting), done(waiting)).occurrences.single())

        assertEquals(listOf(waiting.copy(takenBackAt = takenBackAt)), shown(synced, back(waiting)).occurrences)
    }

    @Test
    fun `AC-39a a mark without a remembered place goes back as Planned and an Anchored one of yesterday as Missed`() {
        val today = occurrence("occ", "laundry", TUESDAY, OccurrenceStatus.DONE)
        val yesterday = occurrence("occ", "laundry", MONDAY, OccurrenceStatus.DONE)

        fun statusOf(
            task: TaskDto,
            occurrence: OccurrenceDto,
        ) = shown(copyOf(task, occurrence), back(occurrence)).occurrences.single().status

        assertEquals(OccurrenceStatus.PLANNED, statusOf(laundry, today))
        assertEquals(OccurrenceStatus.PLANNED, statusOf(laundry, yesterday))
        assertEquals(OccurrenceStatus.MISSED, statusOf(laundry.copy(anchored = true), yesterday))
    }

    @Test
    fun `AC-39a a mark is taken back up to the late-marking limit and one from the waiting list also after that`() {
        fun statusAfter(
            daysAgo: Int,
            before: OccurrenceStatus,
        ): OccurrenceStatus {
            val done =
                occurrence("occ", "laundry", daysAgo(daysAgo), OccurrenceStatus.DONE)
                    .copy(beforeDone = BeforeDoneDto(before))
            return shown(copyOf(laundry, done), back(done)).occurrences.single().status
        }

        assertEquals(OccurrenceStatus.PLANNED, statusAfter(3, OccurrenceStatus.PLANNED))
        assertEquals(OccurrenceStatus.DONE, statusAfter(4, OccurrenceStatus.PLANNED))
        assertEquals(OccurrenceStatus.DONE, statusAfter(4, OccurrenceStatus.MISSED))
        assertEquals(OccurrenceStatus.WAITING, statusAfter(4, OccurrenceStatus.WAITING))
    }

    @Test
    fun `AC-39a taking back a task that is not done or not there changes nothing`() {
        for (status in OccurrenceStatus.entries - OccurrenceStatus.DONE) {
            val before = occurrence("occ", "laundry", TUESDAY, status)
            val copy = copyOf(laundry, before)

            val plan = shown(copy, back(before), Action.UnmarkDone("b", "gone", TUESDAY))

            assertEquals(listOf(before), plan.occurrences, "$status")
        }
    }

    @Test
    fun `AC-39a a task taken back shows and reminds as if it had never been ticked`() {
        val planned = occurrence("occ", "gym", TUESDAY).copy(time = LocalTime(14, 0))
        val postponed = planned.copy(postponedTo = LocalTime(15, 0))
        val threeRepeats = ReminderSettings(gentleRepeats = 3)
        val instant = ReminderFixtures.at(TUESDAY, 14, 20)

        for (before in listOf(planned, postponed)) {
            val never = shown(copyOf(gym, before))
            val back = shown(copyOf(gym, before), done(before), back(before))
            val reminders = remind(back, instant, threeRepeats)

            assertEquals(remind(never, instant, threeRepeats), reminders)
            assertTrue(reminders.isNotEmpty() && reminders.all { it.at > instant }, "none rings at once")
            assertEquals(NextTask.of(never, now), NextTask.of(back, now))
            assertEquals(TodayModel.of(never, now, null), TodayModel.of(back, now, null))
        }
    }

    @Test
    fun `AC-39a AC-40 a movable task of yesterday that is taken back is not marked on that day again`() {
        val yesterday = occurrence("occ", "laundry", MONDAY)

        val plan = shown(copyOf(laundry, yesterday), done(yesterday), back(yesterday))

        val onItsDay = TodayModel.of(plan, now, null, MONDAY)
        assertEquals(listOf("occ"), onItsDay.earlierNotMarked.map { it.occurrenceId })
        assertEquals(emptyList(), TodayModel.of(plan, now, null).earlierNotMarked)
    }

    @Test
    fun `AC-39a AC-25a a task of today that is taken back when its time is over is in Tidligere again`() {
        val planned = occurrence("occ", "gym", TUESDAY).copy(time = LocalTime(8, 0))
        val copy = copyOf(gym, planned)
        val evening = Now(TUESDAY, LocalTime(21, 0))

        fun idsOf(vararg actions: Action): List<String> {
            val today = TodayModel.of(shown(copy, *actions), evening, null)
            return today.earlierNotMarked.map { it.occurrenceId }
        }
        assertEquals(emptyList(), idsOf(done(planned)))
        assertEquals(listOf("occ"), idsOf(done(planned), back(planned)))
    }

    @Test
    fun `AC-39a a task taken back follows a new time of its task as one never ticked and keeps its wait`() {
        val planned = occurrence("occ", "gym", TUESDAY).copy(time = LocalTime(14, 0))
        val later = Action.EditTask("edit", gym.copy(time = LocalTime(19, 0)))

        val plan = shown(copyOf(gym, planned), done(planned), back(planned), later)

        assertEquals(
            listOf(planned.copy(time = LocalTime(19, 0), takenBackAt = takenBackAt)),
            plan.occurrences,
        )
    }
}
