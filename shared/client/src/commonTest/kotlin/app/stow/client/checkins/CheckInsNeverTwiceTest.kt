package app.stow.client.checkins

import app.stow.api.Action
import app.stow.api.CheckInDto
import app.stow.api.ReminderSettingsDto
import app.stow.api.SignalDto
import app.stow.api.SignalKindDto
import app.stow.client.checkins.CheckInFixtures.MONDAY
import app.stow.client.checkins.CheckInFixtures.TUESDAY
import app.stow.client.checkins.CheckInFixtures.appointment
import app.stow.client.checkins.CheckInFixtures.occurrenceOf
import app.stow.client.checkins.CheckInFixtures.openTask
import app.stow.client.checkins.CheckInFixtures.zone
import app.stow.client.store.ServerCopy
import app.stow.client.store.StoreFixtures
import app.stow.client.sync.LocalApply
import app.stow.client.sync.ShownPlan
import app.stow.domain.CheckInAnswer
import app.stow.domain.CheckInKind
import app.stow.domain.FollowUpLevel
import app.stow.domain.Now
import app.stow.domain.OccurrenceStatus
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * T-9 questions are never asked twice, on any phone (spec 004 AC-20), through
 * the shown plan: answers and dismissals from the server copy (made on another
 * phone and synced) and the unsent ones made on this phone
 * (`LocalApply.shownPlan`, slice 004 T-4) both stop a question.
 *
 * API: `CheckIns.due`, see [CheckInsAppointmentTest].
 *
 * Scenario: Tuesday 15 December 2026 at 09:00 at Daily. The phone has a
 * Missed Anchored doctor's appointment from Monday, laundry that keeps
 * sliding, and Tuesday's end-of-day question, so all three kinds are due.
 */
class CheckInsNeverTwiceTest {
    private val doctor = appointment("doctor", MONDAY)
    private val laundry = openTask("laundry", MONDAY)
    private val tuesdayMorning = Now(TUESDAY, LocalTime(9, 0))

    private val copy =
        ServerCopy(
            tasks = listOf(doctor, laundry),
            occurrences =
                listOf(
                    occurrenceOf(doctor, status = OccurrenceStatus.MISSED),
                    occurrenceOf(laundry, TUESDAY),
                ),
            moves = emptyList(),
            settings = StoreFixtures.settings(),
            reminderSettings = ReminderSettingsDto(followUp = FollowUpLevel.DAILY),
            signals = listOf(SignalDto(SignalKindDto.KEEPS_SLIDING, laundry.id, TUESDAY)),
        )

    private val dismissDoctor = Action.AnswerCheckIn("c1", CheckInKind.APPOINTMENT, doctor.id, MONDAY, null)
    private val dismissSliding = Action.AnswerCheckIn("c2", CheckInKind.KEEPS_SLIDING, laundry.id, TUESDAY, null)
    private val dismissDay = Action.AnswerCheckIn("c3", CheckInKind.DAY_FEELING, null, TUESDAY, null)

    private fun kindsDue(plan: ShownPlan): Set<CheckInKind> {
        val kinds = CheckIns.due(plan = plan, date = TUESDAY, zone = zone).map { it.kind }.toSet()
        return kinds
    }

    private fun shown(
        copy: ServerCopy,
        vararg unsent: Action,
    ): ShownPlan {
        val plan = LocalApply.shownPlan(copy, unsent.toList(), tuesdayMorning)
        return plan
    }

    @Test
    fun `AC-20 with nothing answered all three questions are due`() {
        assertEquals(CheckInKind.entries.toSet(), kindsDue(shown(copy)))
    }

    @Test
    fun `AC-20 dismissals made on this phone stop the questions before they are sent`() {
        assertEquals(emptySet(), kindsDue(shown(copy, dismissDoctor, dismissSliding, dismissDay)))
    }

    @Test
    fun `AC-20 a dismissal on this phone stops only its own question`() {
        val due = kindsDue(shown(copy, dismissSliding))

        assertEquals(setOf(CheckInKind.APPOINTMENT, CheckInKind.DAY_FEELING), due)
    }

    @Test
    fun `AC-20 answers and dismissals made on another phone stop the questions here`() {
        val fromOtherPhone =
            copy.copy(
                checkIns =
                    listOf(
                        CheckInDto(CheckInKind.APPOINTMENT, doctor.id, MONDAY, CheckInAnswer.YES),
                        CheckInDto(CheckInKind.KEEPS_SLIDING, laundry.id, TUESDAY, null),
                        CheckInDto(CheckInKind.DAY_FEELING, null, TUESDAY, CheckInAnswer.AS_PLANNED),
                    ),
            )

        assertEquals(emptySet(), kindsDue(shown(fromOtherPhone)))
    }
}
