package app.stow.domain.helper

import app.stow.domain.OccurrenceStatus
import app.stow.domain.TimeMode
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

/**
 * Slice 005 T-20, first part: the alert rules (spec 005 AC-35, AC-36; also
 * AC-15, AC-17, AC-19; *Helpers* "Alerts to the helper"; *Tasks* "Helper alerts
 * for undone tasks"). This file: **Late**, and when to look next. The others:
 * [AlertRulesEventsTest] and [AlertRulesClosingTest].
 *
 * Expected API, in `shared/domain`, package `app.stow.domain.helper`:
 *
 *     enum class AlertKind { LATE, NOT_DONE, WAITING, DONE_BY_AT_RISK, KEEPS_SLIDING }
 *
 *     // What an alert is about: ids, days and times, never task text. The day, time
 *     // and Done by date are the ones its text names, null when it names none:
 *     // LATE date + time; NOT_DONE date; DONE_BY_AT_RISK date + doneBy; the others none.
 *     data class AlertFacts(
 *         val kind: AlertKind, val taskId: TaskId, val repeatDate: LocalDate,
 *         val date: LocalDate? = null, val time: LocalTime? = null, val doneBy: LocalDate? = null,
 *     )
 *
 *     // A stored alert. [open] is false when it has closed or was marked Handled.
 *     data class HelperAlert(val id: Long, val facts: AlertFacts, val open: Boolean)
 *
 *     data class AlertOccurrence(val repeatDate: LocalDate, val occurrence: Occurrence)
 *
 *     // Something the planner did: WAITING, DONE_BY_AT_RISK or KEEPS_SLIDING; another kind throws.
 *     data class AlertEvent(val kind: AlertKind, val taskId: TaskId, val repeatDate: LocalDate)
 *
 *     data class AlertInput(
 *         val now: Instant,
 *         val lookedAt: Instant,             // the last look; at first, when the two were connected
 *         val zone: TimeZone,
 *         val access: HelperAccess?,         // null: no connection
 *         val followUp: FollowUpLevel,
 *         val tasks: List<Task>,
 *         val occurrences: List<AlertOccurrence>, // as they are after the change
 *         val alerts: List<HelperAlert>,     // also closed and Handled ones
 *         val events: List<AlertEvent> = emptyList(),  // new since the last look
 *         val answers: List<CheckIn> = emptyList(),    // new since the last look
 *     )
 *
 *     enum class AlertEnd {
 *         DONE, SKIPPED, MOVED, PLACED, DONE_BY_CHANGED, CANCELLED, EXPIRED, DELETED, ANSWERED,
 *     }
 *
 *     data class AlertClosing(val alert: HelperAlert, val end: AlertEnd, val at: Instant)
 *
 *     data class AlertResult(
 *         val opened: List<AlertFacts>, val closed: List<AlertClosing>, val nextLook: Instant?,
 *     )
 *
 *     object AlertRules { fun look(input: AlertInput): AlertResult }
 *
 * Readings (where the spec leaves it open, the smallest one):
 * 1. A wait that ends counts in the first look after it: later than `lookedAt`,
 *    up to and including `now`. So a pause or an old, never marked dose gives no
 *    flood of alerts afterwards. A wait that a changed setting puts before the
 *    last look gives none.
 * 2. The helper must get alerts both at `now` and when the wait ended.
 * 3. "Still not marked" is Planned, Moved, Missed or Expired: the end of the day
 *    does not mark a task. A waiting one has no time, so it is not late.
 * 4. One Late alert for each day and time an occurrence has, also after it closed
 *    or was Handled. At a new time it can be late again.
 * 5. `nextLook` is the next end of a wait, also of a private task and during a
 *    pause: the look then gives nothing, but the moment is behind us and does not
 *    come later. Only without a connection there is none.
 */
class AlertRulesLateTest {
    private val medicine = medicine()
    private val dose = medicine.occurrence(MONDAY)
    private val lateDose = lateFacts(medicine)

    @Test
    fun `AC-35 medicine at 8 with a wait of two hours is late at 10 where the user is`() {
        val result = look(medicine, dose, now = MONDAY.at(10))

        assertEquals(listOf(lateDose), result.opened)
        assertEquals(emptyList(), result.closed)
    }

    @Test
    fun `AC-35 medicine is not late a minute before the wait has passed`() {
        val result = look(medicine, dose, now = MONDAY.at(9, 59))

        assertEquals(emptyList(), result.opened)
        assertEquals(MONDAY.at(10), result.nextLook)
    }

    @Test
    fun `AC-35 a late look still gives the alert when the server was away as the wait passed`() {
        val evening = medicine(time = LocalTime(20, 0))
        val missed = evening.occurrence(MONDAY, status = OccurrenceStatus.MISSED)

        val result = look(evening, missed, lookedAt = MONDAY.at(21), now = TUESDAY.at(7))

        assertEquals(listOf(lateFacts(evening, time = LocalTime(20, 0))), result.opened)
    }

    @Test
    fun `AC-35 the evening dose is late at 22 also when the day ended and made it Missed`() {
        val evening = medicine(time = LocalTime(20, 0))
        val missed = evening.occurrence(MONDAY, status = OccurrenceStatus.MISSED)

        val result = look(evening, missed, lookedAt = MONDAY.at(20), now = MONDAY.at(22))

        assertEquals(listOf(lateFacts(evening, time = LocalTime(20, 0))), result.opened)
    }

    @Test
    fun `AC-35 a wait past midnight ends the next day and the alert names the day of the task`() {
        val late = medicine(time = LocalTime(23, 0))
        val missed = late.occurrence(MONDAY, status = OccurrenceStatus.MISSED)

        val result = look(late, missed, lookedAt = MONDAY.at(23), now = TUESDAY.at(1))

        assertEquals(listOf(lateFacts(late, time = LocalTime(23, 0))), result.opened)
    }

    @Test
    fun `AC-35 a task already done or skipped or cancelled or waiting is not late`() {
        val notLate =
            listOf(
                OccurrenceStatus.DONE,
                OccurrenceStatus.SKIPPED,
                OccurrenceStatus.CANCELLED,
                OccurrenceStatus.WAITING,
            )
        for (status in notLate) {
            val result = look(medicine, medicine.occurrence(MONDAY, status = status))

            assertEquals(emptyList(), result.opened, "$status")
            assertNull(result.nextLook, "$status")
        }
    }

    @Test
    fun `AC-35 a task without Alert helper if late is never late`() {
        val result = look(medicine(alertAfter = null), dose, now = MONDAY.at(7, 30))

        assertNull(result.nextLook)
        assertEquals(emptyList(), look(medicine(alertAfter = null), dose).opened)
    }

    @Test
    fun `AC-35 a task open for the day is never late`() {
        val open = medicine(time = null, timeMode = TimeMode.OPEN_FOR_DAY)
        // The second still has the time from before the task was made open for the day.
        for (occurrence in listOf(open.occurrence(MONDAY), open.occurrence(MONDAY, time = EIGHT))) {
            assertEquals(emptyList(), look(open, occurrence).opened)
            assertNull(look(open, occurrence, now = MONDAY.at(7, 30)).nextLook)
        }
    }

    @Test
    fun `AC-35 a fixed time task that has no time yet is never late`() {
        val noTime = medicine(time = null)

        val result = look(noTime, noTime.occurrence(MONDAY))

        assertEquals(emptyList(), result.opened)
        assertNull(result.nextLook)
    }

    @Test
    fun `AC-35 postponing the reminder does not stretch the wait`() {
        val postponed = medicine.occurrence(MONDAY, postponedTo = LocalTime(9, 45))

        assertEquals(MONDAY.at(10), look(medicine, postponed, now = MONDAY.at(9, 30)).nextLook)
        assertEquals(listOf(lateDose), look(medicine, postponed, now = MONDAY.at(10)).opened)
    }

    @Test
    fun `AC-35 the wait of a moved task counts from its new day and time`() {
        val moved = medicine.occurrence(MONDAY, date = TUESDAY, time = TEN)

        val before = look(medicine, moved, now = MONDAY.at(12))
        val after = look(medicine, moved, lookedAt = MONDAY.at(12), now = TUESDAY.at(12))

        assertEquals(emptyList(), before.opened)
        assertEquals(TUESDAY.at(12), before.nextLook)
        assertEquals(listOf(lateFacts(medicine, MONDAY, date = TUESDAY, time = TEN)), after.opened)
    }

    @Test
    fun `AC-35 a repeated look at the same state gives no second Late alert`() {
        val stored = lateDose.stored()

        val sameMoment = look(medicine, dose, now = MONDAY.at(10), lookedAt = MONDAY.at(10), alerts = listOf(stored))
        val sameSpan = look(medicine, dose, now = MONDAY.at(10), alerts = listOf(stored))
        val later = look(medicine, dose, now = MONDAY.at(11), lookedAt = MONDAY.at(10), alerts = listOf(stored))

        for (result in listOf(sameMoment, sameSpan, later)) {
            assertEquals(emptyList(), result.opened)
            assertEquals(emptyList(), result.closed)
        }
    }

    @Test
    fun `AC-35 a wait that ended before the last look gives no alert`() {
        // Such as when the helper was connected at 11, or old doses nobody ever marked.
        val result = look(medicine, dose, lookedAt = MONDAY.at(11), now = MONDAY.at(12))

        assertEquals(emptyList(), result.opened)
    }

    @Test
    fun `AC-35 a longer wait after the alert neither closes it nor gives a second one`() {
        val longer = medicine(alertAfter = 4.hours)

        val result = look(longer, dose, lookedAt = MONDAY.at(11), alerts = listOf(lateDose.stored()))

        assertEquals(emptyList(), result.opened)
        assertEquals(emptyList(), result.closed)
    }

    @Test
    fun `AC-36 a Handled or closed Late alert does not come again for the same day and time`() {
        val result = look(medicine, dose, alerts = listOf(lateDose.stored(open = false)))

        assertEquals(emptyList(), result.opened)
        assertEquals(emptyList(), result.closed)
    }

    @Test
    fun `AC-36 a task that was late and moved can be late again at its new time`() {
        val moved = medicine.occurrence(MONDAY, date = TUESDAY)

        val result =
            look(
                medicine,
                moved,
                lookedAt = TUESDAY.at(7),
                now = TUESDAY.at(10),
                alerts = listOf(lateDose.stored(open = false)),
            )

        assertEquals(listOf(lateFacts(medicine, MONDAY, date = TUESDAY)), result.opened)
    }

    @Test
    fun `AC-35 each day of a repeating task is late on its own`() {
        val result =
            look(
                medicine,
                medicine.occurrence(MONDAY, status = OccurrenceStatus.DONE),
                medicine.occurrence(TUESDAY),
                medicine.occurrence(WEDNESDAY),
                lookedAt = TUESDAY.at(7),
                now = TUESDAY.at(10),
            )

        assertEquals(listOf(lateFacts(medicine, TUESDAY)), result.opened)
        assertEquals(WEDNESDAY.at(10), result.nextLook)
    }

    @Test
    fun `AC-35 the next look is the first wait still to end`() {
        val soon = medicine(alertAfter = 15.minutes)

        val result =
            look(soon, soon.occurrence(TUESDAY), soon.occurrence(MONDAY), now = MONDAY.at(7, 30))

        assertEquals(MONDAY.at(8, 15), result.nextLook)
    }

    @Test
    fun `AC-17 a private task is never late for the helper`() {
        assertEquals(emptyList(), look(medicine(private = true), dose).opened)
    }

    @Test
    fun `AC-19 a wait that ended while the task was private does not come later`() {
        val private = look(medicine(private = true), dose, now = MONDAY.at(9))
        val shared = look(medicine, dose, lookedAt = MONDAY.at(10), now = MONDAY.at(12))

        assertEquals(MONDAY.at(10), private.nextLook)
        assertEquals(emptyList(), shared.opened)
    }

    @Test
    fun `AC-35 without a connection there is no alert and no next look`() {
        assertEquals(emptyList(), look(medicine, dose, access = null).opened)
        assertNull(look(medicine, dose, access = null, now = MONDAY.at(9)).nextLook)
    }

    @Test
    fun `AC-35 a helper without Get alerts gets none and one with only that gets the Late alert`() {
        val all = Permission.entries.toSet()

        assertEquals(emptyList(), look(medicine, dose, access = access(all - Permission.GET_ALERTS)).opened)
        assertEquals(listOf(lateDose), look(medicine, dose, access = access(setOf(Permission.GET_ALERTS))).opened)
    }

    @Test
    fun `AC-15 during a pause there is no alert but the look goes on so it does not come later`() {
        val paused = access(PermissionPreset.SUPPORT.permissions, pausedUntil = SUNDAY.at(0))

        assertEquals(emptyList(), look(medicine, dose, access = paused).opened)
        assertEquals(MONDAY.at(10), look(medicine, dose, access = paused, now = MONDAY.at(9)).nextLook)
    }

    @Test
    fun `AC-15 a wait that ended during a pause gives no alert when the pause is over`() {
        val paused = access(PermissionPreset.SUPPORT.permissions, pausedUntil = SUNDAY.at(0))
        val missed = medicine.occurrence(SATURDAY, status = OccurrenceStatus.MISSED)
        val today = medicine.occurrence(SUNDAY)

        // No look was made during the pause.
        val result = look(medicine, missed, today, access = paused, lookedAt = FRIDAY.at(12), now = SUNDAY.at(10))

        assertEquals(listOf(lateFacts(medicine, SUNDAY)), result.opened)
    }
}
