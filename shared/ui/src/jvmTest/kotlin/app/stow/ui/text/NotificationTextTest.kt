package app.stow.ui.text

import app.stow.api.OccurrenceDto
import app.stow.api.OccurrenceOverridesDto
import app.stow.api.TaskDto
import app.stow.client.checkins.MorningNote
import app.stow.client.reminders.NotificationAction
import app.stow.client.reminders.NotificationKind
import app.stow.client.reminders.NotificationTextKey
import app.stow.client.reminders.PlannedNotification
import app.stow.client.sync.ShownPlan
import app.stow.ui.next.NextFixtures
import app.stow.ui.resources.Res
import app.stow.ui.resources.notification_note_moved
import app.stow.ui.resources.notification_note_today
import app.stow.ui.resources.notification_note_waiting
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalTime
import org.jetbrains.compose.resources.getPluralString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Instant

/**
 * T-7 notification text, the `shared/ui` half (spec 004 AC-7, AC-23; *Views*
 * "Lock screen"; design §6, §8.2): the phone shells turn a planned
 * notification into Danish words from Compose resources, looking the title
 * up in the phone's copy of the plan by occurrence id (plan 004: "the client
 * stays free of text; Android and iOS shells call a small NotificationText
 * helper from shared/ui").
 *
 * Intended API, package `app.stow.ui.text`:
 * - `object NotificationText`
 *   - `suspend fun text(notification: PlannedNotification, plan: ShownPlan): String` - the
 *     one line the notification shows, chosen by `notification.textKey`
 *     (see `ReminderPlanTextTest` in `shared/client`)
 *   - `suspend fun actionLabel(action: NotificationAction): String` - the button words
 *
 * Readings chosen where the spec is open:
 * - The title is the one the user sees in the app: the occurrence's "only
 *   this time" title when it has one, else the task's.
 * - A title notification whose occurrence is no longer in the plan (a stale
 *   alarm) reads the neutral "Stow: tid til en opgave" instead of failing.
 * - "ting" stays the same for one: "1 ting i dag".
 * - The buttons read "Færdig", "Udsæt" and "Åbn".
 *
 * T-13a (spec 004 AC-7, AC-16, AC-17, AC-19, AC-23; OQ-5, issue 180) adds the morning note and the
 * question notifications:
 * - `MORNING_NOTE` reads the note's three counts from `PlannedNotification.note`, each from its own new
 *   plural resource (`notification_note_moved`, `notification_note_waiting`, `notification_note_today`),
 *   joined by one space, as in the spec's "2 opgaver er flyttet. 1 venter på plads. 5 i dag."; all three
 *   parts are always there, also with a count of 0 (Daily sends the note every morning).
 * - `APPOINTMENT_QUESTION` reads "Var du til <titel>?" (the existing `checkin_appointment_question`) with the
 *   title looked up as for a reminder; when the occurrence is gone it reads the neutral question text.
 * - `DAY_FEELING_QUESTION` reads the existing `checkin_day_question`.
 * - `QUESTION_HIDDEN` reads "Stow: et spørgsmål" (a new resource); a private task's question uses
 *   `PRIVATE_TASK`, "En privat opgave".
 *
 * Runs on the JVM target only: resources are read with the suspend `getString`.
 */
class NotificationTextTest {
    private val dentist: TaskDto =
        NextFixtures.fixedTask("dentist", "Tandlæge Hansen", LocalTime(9, 0)).copy(note = "Husk sygesikringskort 4711")
    private val dentistVisit: OccurrenceDto = NextFixtures.occurrenceOf(dentist)
    private val plan = ShownPlan(listOf(dentist), listOf(dentistVisit), emptyList(), null)

    private fun notification(
        key: NotificationTextKey,
        kind: NotificationKind = NotificationKind.FIXED_TIME,
        occurrenceId: String? = dentistVisit.id,
        count: Int? = null,
    ): PlannedNotification =
        PlannedNotification(
            id = "n-$kind",
            at = Instant.parse("2026-12-15T08:00:00Z"),
            kind = kind,
            actions = listOf(NotificationAction.DONE, NotificationAction.POSTPONE),
            occurrenceId = occurrenceId,
            count = count,
            textKey = key,
        )

    private fun bundle(count: Int): PlannedNotification {
        val key = NotificationTextKey.BUNDLE_COUNT
        return notification(key, NotificationKind.DAILY_BUNDLE, occurrenceId = null, count = count)
    }

    private fun morningNote(
        moved: Int,
        waiting: Int,
        today: Int,
    ): PlannedNotification {
        val at = Instant.parse("2026-12-16T07:00:00Z")
        val note = MorningNote(at = at, moved = moved, waiting = waiting, today = today)
        return notification(NotificationTextKey.MORNING_NOTE, NotificationKind.MORNING_NOTE, occurrenceId = null)
            .copy(note = note, actions = listOf(NotificationAction.OPEN))
    }

    /** A notification of [key] filled in as planning makes it: a count for the bundle, counts for the note. */
    private fun sample(key: NotificationTextKey): PlannedNotification =
        when (key) {
            NotificationTextKey.BUNDLE_COUNT -> bundle(2)
            NotificationTextKey.MORNING_NOTE -> morningNote(2, 1, 5)
            else -> notification(key)
        }

    private fun text(
        notification: PlannedNotification,
        shown: ShownPlan = plan,
    ): String = runBlocking { NotificationText.text(notification, shown) }

    private fun label(action: NotificationAction): String = runBlocking { NotificationText.actionLabel(action) }

    @Test
    fun `AC-7 a reminder reads the task title`() {
        assertEquals("Tandlæge Hansen", text(notification(NotificationTextKey.TASK_TITLE)))
    }

    @Test
    fun `AC-7 a reminder reads the only-this-time title when the occurrence has one`() {
        val changed = dentistVisit.copy(overrides = OccurrenceOverridesDto(title = "Tandlæge i dag"))

        val words = text(notification(NotificationTextKey.TASK_TITLE), plan.copy(occurrences = listOf(changed)))

        assertEquals("Tandlæge i dag", words)
    }

    @Test
    fun `AC-7 every kind of task reminder reads the task title`() {
        val kinds =
            listOf(
                NotificationKind.FIXED_TIME,
                NotificationKind.GENTLE_REPEAT,
                NotificationKind.OWN_REMINDER,
                NotificationKind.BIRTHDAY,
                NotificationKind.OPEN_TASK,
            )

        kinds.forEach { kind ->
            assertEquals("Tandlæge Hansen", text(notification(NotificationTextKey.TASK_TITLE, kind)), "$kind")
        }
    }

    @Test
    fun `AC-7 a private task reads En privat opgave and not its title`() {
        val words = text(notification(NotificationTextKey.PRIVATE_TASK))

        assertEquals("En privat opgave", words)
    }

    @Test
    fun `AC-7 with titles hidden a reminder reads Stow tid til en opgave`() {
        val words = text(notification(NotificationTextKey.TITLES_HIDDEN))

        assertEquals("Stow: tid til en opgave", words)
    }

    @Test
    fun `AC-7 the note is never shown`() {
        NotificationTextKey.entries.forEach { key ->
            val words = text(sample(key))
            assertFalse("4711" in words, "$key shows the note: $words")
        }
    }

    @Test
    fun `AC-7 the daily bundle reads its count of things today`() {
        assertEquals("3 ting i dag", text(bundle(3)))
    }

    @Test
    fun `AC-7 the daily bundle with one task reads 1 ting i dag`() {
        assertEquals("1 ting i dag", text(bundle(1)))
    }

    @Test
    fun `AC-7 a reminder whose occurrence is gone reads the neutral text`() {
        val gone = notification(NotificationTextKey.TASK_TITLE, occurrenceId = "occ-deleted")

        assertEquals("Stow: tid til en opgave", text(gone))
    }

    @Test
    fun `AC-7 a private reminder whose occurrence is gone still reads En privat opgave`() {
        val gone = notification(NotificationTextKey.PRIVATE_TASK, occurrenceId = "occ-deleted")

        assertEquals("En privat opgave", text(gone))
    }

    @Test
    fun `AC-23 the notification buttons read Faerdig Udsaet and Aabn`() {
        assertEquals("Færdig", label(NotificationAction.DONE))
        assertEquals("Udsæt", label(NotificationAction.POSTPONE))
        assertEquals("Åbn", label(NotificationAction.OPEN))
    }

    @Test
    fun `AC-23 every text key has its own Danish words without a placeholder`() {
        val words =
            NotificationTextKey.entries.associateWith { key ->
                text(sample(key))
            }

        words.forEach { (key, line) ->
            assertTrue(line.isNotBlank(), "$key has no words")
            assertFalse("%" in line, "$key has an unfilled placeholder: $line")
        }
        assertEquals(words.size, words.values.toSet().size, "two text keys share the same words: $words")
    }

    @Test
    fun `AC-23 every notification button has its own words`() {
        val labels = NotificationAction.entries.associateWith { label(it) }

        labels.forEach { (action, words) -> assertTrue(words.isNotBlank(), "$action has no words") }
        assertEquals(labels.size, labels.values.toSet().size, "two buttons share the same words: $labels")
    }

    // T-13a morning note and questions

    private fun noteWords(
        moved: Int,
        waiting: Int,
        today: Int,
    ): String =
        runBlocking {
            listOf(
                getPluralString(Res.plurals.notification_note_moved, moved, moved),
                getPluralString(Res.plurals.notification_note_waiting, waiting, waiting),
                getPluralString(Res.plurals.notification_note_today, today, today),
            ).joinToString(" ")
        }

    private fun question(
        key: NotificationTextKey,
        kind: NotificationKind = NotificationKind.APPOINTMENT_QUESTION,
        occurrenceId: String? = dentistVisit.id,
    ): PlannedNotification {
        val open = listOf(NotificationAction.OPEN)
        return notification(key, kind, occurrenceId = occurrenceId).copy(actions = open)
    }

    @Test
    fun `AC-16 the morning note reads the spec's example sentence`() {
        assertEquals("2 opgaver er flyttet. 1 venter på plads. 5 i dag.", text(morningNote(2, 1, 5)))
    }

    @Test
    fun `AC-16 the morning note is made of its three counts from the resources`() {
        assertEquals(noteWords(moved = 1, waiting = 3, today = 1), text(morningNote(1, 3, 1)))
    }

    @Test
    fun `AC-16 the morning note on a quiet Daily morning still gives all three counts`() {
        assertEquals(noteWords(moved = 0, waiting = 0, today = 4), text(morningNote(0, 0, 4)))
    }

    @Test
    fun `AC-23 the three parts of the morning note are different words`() {
        val parts =
            runBlocking {
                listOf(
                    getPluralString(Res.plurals.notification_note_moved, 2, 2),
                    getPluralString(Res.plurals.notification_note_waiting, 2, 2),
                    getPluralString(Res.plurals.notification_note_today, 2, 2),
                )
            }

        assertEquals(3, parts.toSet().size, "$parts")
        parts.forEach { assertFalse("%" in it, "unfilled placeholder: $it") }
    }

    @Test
    fun `AC-17 the appointment question reads Var du til and the title`() {
        assertEquals("Var du til Tandlæge Hansen?", text(question(NotificationTextKey.APPOINTMENT_QUESTION)))
    }

    @Test
    fun `AC-17 the appointment question uses the only-this-time title`() {
        val changed = dentistVisit.copy(overrides = OccurrenceOverridesDto(title = "Tandlæge i dag"))
        val shown = plan.copy(occurrences = listOf(changed))

        assertEquals("Var du til Tandlæge i dag?", text(question(NotificationTextKey.APPOINTMENT_QUESTION), shown))
    }

    @Test
    fun `AC-7 an appointment question whose occurrence is gone reads Stow et spoergsmaal`() {
        val gone = question(NotificationTextKey.APPOINTMENT_QUESTION, occurrenceId = "occ-deleted")

        assertEquals("Stow: et spørgsmål", text(gone))
    }

    @Test
    fun `AC-7 a private task's question reads En privat opgave`() {
        assertEquals("En privat opgave", text(question(NotificationTextKey.PRIVATE_TASK)))
    }

    @Test
    fun `AC-7 with titles hidden a question reads Stow et spoergsmaal`() {
        assertEquals("Stow: et spørgsmål", text(question(NotificationTextKey.QUESTION_HIDDEN)))
        val day = question(NotificationTextKey.QUESTION_HIDDEN, NotificationKind.DAY_FEELING_QUESTION, null)
        assertEquals("Stow: et spørgsmål", text(day))
    }

    @Test
    fun `AC-19 the end-of-day question reads the question about the day`() {
        val day = question(NotificationTextKey.DAY_FEELING_QUESTION, NotificationKind.DAY_FEELING_QUESTION, null)

        assertEquals("Hvordan føltes i dag i forhold til planen?", text(day))
    }

    @Test
    fun `AC-7 no question shows the note`() {
        val keys =
            listOf(
                NotificationTextKey.APPOINTMENT_QUESTION,
                NotificationTextKey.PRIVATE_TASK,
                NotificationTextKey.QUESTION_HIDDEN,
            )

        keys.forEach { key -> assertFalse("4711" in text(question(key)), "$key") }
    }
}
