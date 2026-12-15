package app.stow.client.sync

import app.stow.api.Action
import app.stow.api.OccurrenceDto
import app.stow.api.OccurrenceOverridesDto
import app.stow.api.RepeatRuleDto
import app.stow.client.store.ServerCopy
import app.stow.client.store.StoreFixtures.MONDAY
import app.stow.client.store.StoreFixtures.TUESDAY
import app.stow.client.store.StoreFixtures.WEDNESDAY
import app.stow.client.store.StoreFixtures.occurrence
import app.stow.client.store.StoreFixtures.settings
import app.stow.client.store.StoreFixtures.task
import app.stow.domain.Now
import app.stow.domain.OccurrenceStatus
import app.stow.domain.TaskType
import app.stow.domain.TimeMode
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * T-35 local apply of `EditOccurrence` (spec 003 AC-48, AC-13; plan 003
 * "sync/LocalApply.kt" lists "edit one occurrence (overrides)"; T-7 deferred
 * it).
 *
 * The phone shows an unsent "only this time" edit at once (AC-13), by the
 * same rules the server uses: the changed values are kept in that one
 * occurrence's `overrides`; the series and its other times keep theirs; a
 * later `EditTask` of the series leaves the changed fields of this time as
 * they are; a null field means "same as the series", so an edit with every
 * field empty leaves the time with no changes (`overrides == null`); planning
 * on the phone (the postpone) uses the changed energy. An edit naming an
 * occurrence the plan does not have is left out and the actions after it
 * still apply (AC-16).
 *
 * API used: `LocalApply.shownPlan(copy, unsent, now)` and `ShownPlan` (T-7);
 * `Action.EditOccurrence(clientActionId, taskId, repeatDate, title = null,
 * energy = null, durationMinutes = null, note = null)` and
 * `OccurrenceOverridesDto(title, energy, durationMinutes, note)` with null
 * defaults on `OccurrenceDto.overrides` (T-35).
 *
 * Scenario: Monday 14 December 2026, 15:00, in Copenhagen; school Monday to
 * Wednesday 08:00 to 14:00 (3 points) with an hour's rest; waking 08:00 to
 * 22:00; 8 energy points and 6 tasks a day unless a test says otherwise.
 * Laundry and dishes (2 points each) are open on Monday; medicine at 20:00
 * every day is Anchored, with a time on Monday and on Tuesday.
 */
class LocalApplyEditOccurrenceTest {
    private val mondayAfternoon = Now(MONDAY, LocalTime(15, 0))

    private val laundry = task("task-laundry", title = "Vasketøj")
    private val dishes = task("task-dishes", title = "Opvask")

    private val medicine =
        task("task-medicine", title = "Medicin").copy(
            type = TaskType.DAILY_CARE,
            timeMode = TimeMode.FIXED_TIME,
            time = LocalTime(20, 0),
            anchored = true,
            energy = 1,
            durationMinutes = 5,
            repeat = RepeatRuleDto.Daily,
        )

    private val medicineMonday = occurrence("occ-medicine-mon", "task-medicine").copy(time = LocalTime(20, 0))
    private val medicineTuesday =
        occurrence("occ-medicine-tue", "task-medicine", date = TUESDAY).copy(time = LocalTime(20, 0))

    private val monday: ServerCopy =
        ServerCopy(
            tasks = listOf(laundry, dishes, medicine),
            occurrences =
                listOf(
                    occurrence("occ-laundry-mon", "task-laundry"),
                    occurrence("occ-dishes-mon", "task-dishes"),
                    medicineMonday,
                    medicineTuesday,
                ),
            moves = emptyList(),
            settings = settings(),
        )

    private val doubleDose =
        OccurrenceOverridesDto(title = "Medicin – dobbelt dosis", energy = 3, durationMinutes = 15, note = "Med mad")

    private fun shown(
        copy: ServerCopy,
        vararg unsent: Action,
    ): ShownPlan = LocalApply.shownPlan(copy, unsent.toList(), mondayAfternoon)

    private fun ShownPlan.occurrenceOf(
        taskId: String,
        repeatDate: LocalDate = MONDAY,
    ): OccurrenceDto = occurrences.single { it.taskId == taskId && it.repeatDate == repeatDate }

    private fun editTuesdayMedicine(
        id: String,
        changes: OccurrenceOverridesDto = doubleDose,
    ): Action =
        Action.EditOccurrence(
            id,
            taskId = "task-medicine",
            repeatDate = TUESDAY,
            title = changes.title,
            energy = changes.energy,
            durationMinutes = changes.durationMinutes,
            note = changes.note,
        )

    @Test
    fun `AC-48 shows the values changed for one time at once`() {
        val plan = shown(monday, editTuesdayMedicine("a1"))

        assertEquals(medicineTuesday.copy(overrides = doubleDose), plan.occurrenceOf("task-medicine", TUESDAY))
    }

    @Test
    fun `AC-48 keeps the series and its other times as they were when one time is edited`() {
        val plan = shown(monday, editTuesdayMedicine("a1"))

        assertEquals(monday.tasks, plan.tasks)
        assertEquals(medicineMonday, plan.occurrenceOf("task-medicine", MONDAY))
        assertNull(plan.occurrenceOf("task-medicine", MONDAY).overrides)
    }

    @Test
    fun `AC-48 an edit that changes only the energy leaves the other fields as the series`() {
        val plan = shown(monday, editTuesdayMedicine("a1", OccurrenceOverridesDto(energy = 2)))

        assertEquals(OccurrenceOverridesDto(energy = 2), plan.occurrenceOf("task-medicine", TUESDAY).overrides)
    }

    @Test
    fun `AC-48 a later edit of the same time replaces the values changed before`() {
        val plan =
            shown(
                monday,
                editTuesdayMedicine("a1"),
                editTuesdayMedicine("a2", OccurrenceOverridesDto(title = "Kun den lille pille")),
            )

        assertEquals(
            OccurrenceOverridesDto(title = "Kun den lille pille"),
            plan.occurrenceOf("task-medicine", TUESDAY).overrides,
        )
    }

    @Test
    fun `AC-48 an edit with every field empty makes this time the same as the series again`() {
        val changedOnServer = medicineTuesday.copy(overrides = doubleDose)
        val copy = monday.copy(occurrences = monday.occurrences - medicineTuesday + changedOnServer)

        val plan = shown(copy, editTuesdayMedicine("a1", OccurrenceOverridesDto()))

        assertEquals(medicineTuesday, plan.occurrenceOf("task-medicine", TUESDAY))
    }

    @Test
    fun `AC-48 a later edit of the series keeps the values changed for this time`() {
        val renamed = medicine.copy(title = "Medicin og vitaminer", energy = 2, note = "Efter aftensmad")

        val plan = shown(monday, editTuesdayMedicine("a1"), Action.EditTask("a2", renamed))

        assertEquals(renamed, plan.tasks.single { it.id == "task-medicine" })
        val tuesday = plan.occurrenceOf("task-medicine", TUESDAY)
        assertEquals(doubleDose, tuesday.overrides)
        assertEquals(medicineTuesday.id, tuesday.id)
        assertNull(plan.occurrenceOf("task-medicine", MONDAY).overrides)
    }

    @Test
    fun `AC-48 an unsent edit of the series keeps the values the server already has for one time`() {
        val onlyTitle = OccurrenceOverridesDto(title = "Medicin – dobbelt dosis")
        val changedOnServer = medicineTuesday.copy(overrides = onlyTitle)
        val copy = monday.copy(occurrences = monday.occurrences - medicineTuesday + changedOnServer)
        val renamed = medicine.copy(title = "Medicin og vitaminer", energy = 2)

        val plan = shown(copy, Action.EditTask("a1", renamed))

        assertEquals(onlyTitle, plan.occurrenceOf("task-medicine", TUESDAY).overrides)
    }

    @Test
    fun `AC-48 shows the edit of one time of an Anchored task without moving it`() {
        val plan = shown(monday, editTuesdayMedicine("a1"))

        val tuesday = plan.occurrenceOf("task-medicine", TUESDAY)
        assertEquals(TUESDAY, tuesday.date)
        assertEquals(LocalTime(20, 0), tuesday.time)
        assertEquals(0, tuesday.moveCount)
        assertEquals(OccurrenceStatus.PLANNED, tuesday.status)
    }

    @Test
    fun `AC-48 a time moved by hand after it was edited keeps its changed values`() {
        val edit = Action.EditOccurrence("a1", "task-laundry", MONDAY, title = "Vasketøj og håndklæder")

        val plan = shown(monday, edit, Action.MoveByHand("a2", "task-laundry", MONDAY, WEDNESDAY, null))

        val moved = plan.occurrenceOf("task-laundry")
        assertEquals(WEDNESDAY, moved.date)
        assertEquals(OccurrenceOverridesDto(title = "Vasketøj og håndklæder"), moved.overrides)
    }

    @Test
    fun `AC-48 a postpone on the phone counts the changed energy of another time on that day`() {
        // 7 points a day. Tuesday holds school (3) and medicine, changed from 1 to 3 points this time.
        // Laundry (2) would fit next to 1 point (3 + 1 + 2 = 6) but not next to 3 (3 + 3 + 2 = 8),
        // so it goes to Wednesday.
        val copy = monday.copy(settings = settings(energyPerDay = 7))

        val plan =
            shown(
                copy,
                editTuesdayMedicine("a1", OccurrenceOverridesDto(energy = 3)),
                Action.PostponeToAnotherDay("a2", "task-laundry", MONDAY),
            )

        assertEquals(WEDNESDAY, plan.occurrenceOf("task-laundry").date)
    }

    @Test
    fun `AC-48 without the edit the same postpone lands on Tuesday`() {
        val copy = monday.copy(settings = settings(energyPerDay = 7))

        val plan = shown(copy, Action.PostponeToAnotherDay("a1", "task-laundry", MONDAY))

        assertEquals(TUESDAY, plan.occurrenceOf("task-laundry").date)
    }

    @Test
    fun `AC-16 leaves out an edit of one time the plan does not have and still applies the next action`() {
        val plan =
            shown(
                monday,
                Action.EditOccurrence("a1", "task-deleted-on-server", MONDAY, title = "Gammel"),
                Action.EditOccurrence("a2", "task-laundry", LocalDate(2026, 12, 30), energy = 1),
                Action.EditOccurrence("a3", "task-dishes", MONDAY, energy = 1),
            )

        assertTrue(plan.tasks.none { it.id == "task-deleted-on-server" })
        assertTrue(plan.occurrences.none { it.taskId == "task-deleted-on-server" })
        assertNull(plan.occurrenceOf("task-laundry").overrides)
        assertEquals(1, plan.occurrences.count { it.taskId == "task-laundry" })
        assertEquals(OccurrenceOverridesDto(energy = 1), plan.occurrenceOf("task-dishes").overrides)
    }

    @Test
    fun `AC-13 gives the same shown plan for the same copy and unsent edits of one time`() {
        val unsent =
            arrayOf(
                editTuesdayMedicine("a1"),
                Action.EditOccurrence("a2", "task-laundry", MONDAY, energy = 3),
                Action.PostponeToAnotherDay("a3", "task-dishes", MONDAY),
            )

        assertEquals(shown(monday, *unsent), shown(monday, *unsent))
    }
}
