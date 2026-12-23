package app.stow.ui.text

import app.stow.client.checkins.MorningNote
import app.stow.client.reminders.NotificationAction
import app.stow.client.reminders.NotificationTextKey
import app.stow.client.reminders.PlannedNotification
import app.stow.client.sync.ShownPlan
import app.stow.ui.resources.Res
import app.stow.ui.resources.checkin_appointment_question
import app.stow.ui.resources.checkin_day_question
import app.stow.ui.resources.next_done
import app.stow.ui.resources.next_postpone
import app.stow.ui.resources.notification_bundle_count
import app.stow.ui.resources.notification_note_moved
import app.stow.ui.resources.notification_note_today
import app.stow.ui.resources.notification_note_waiting
import app.stow.ui.resources.notification_open
import app.stow.ui.resources.notification_private_task
import app.stow.ui.resources.notification_question_hidden
import app.stow.ui.resources.notification_titles_hidden
import org.jetbrains.compose.resources.getPluralString
import org.jetbrains.compose.resources.getString

/**
 * The words of a planned notification (plan 004; spec 004 AC-7, AC-23;
 * *Views* "Lock screen"), from Compose resources, for the phone shells.
 *
 * The title is looked up in the phone's copy of the plan by occurrence id:
 * the "only this time" title, else the task's. The note is never shown. A
 * title notification whose occurrence is gone reads the neutral text; an
 * appointment question whose occurrence is gone reads the neutral question.
 * The morning note reads its three counts (spec 004 AC-16).
 */
object NotificationText {
    /** The one line [notification] shows, chosen by its text key. */
    suspend fun text(
        notification: PlannedNotification,
        plan: ShownPlan,
    ): String =
        when (notification.textKey) {
            NotificationTextKey.TASK_TITLE -> {
                titleOf(notification, plan) ?: neutral()
            }

            NotificationTextKey.PRIVATE_TASK -> {
                getString(Res.string.notification_private_task)
            }

            NotificationTextKey.TITLES_HIDDEN -> {
                neutral()
            }

            NotificationTextKey.BUNDLE_COUNT -> {
                bundle(notification.count ?: 0)
            }

            NotificationTextKey.MORNING_NOTE -> {
                note(notification.note)
            }

            NotificationTextKey.APPOINTMENT_QUESTION -> {
                titleOf(notification, plan)?.let { getString(Res.string.checkin_appointment_question, it) }
                    ?: neutralQuestion()
            }

            NotificationTextKey.DAY_FEELING_QUESTION -> {
                getString(Res.string.checkin_day_question)
            }

            NotificationTextKey.QUESTION_HIDDEN -> {
                neutralQuestion()
            }
        }

    /** The words on the button for [action]. */
    suspend fun actionLabel(action: NotificationAction): String =
        when (action) {
            NotificationAction.DONE -> getString(Res.string.next_done)
            NotificationAction.POSTPONE -> getString(Res.string.next_postpone)
            NotificationAction.OPEN -> getString(Res.string.notification_open)
        }

    private suspend fun neutral(): String = getString(Res.string.notification_titles_hidden)

    private suspend fun neutralQuestion(): String = getString(Res.string.notification_question_hidden)

    /** All three counts, also a count of 0, joined by one space; no note counts as nothing to tell. */
    private suspend fun note(note: MorningNote?): String {
        val moved = note?.moved ?: 0
        val waiting = note?.waiting ?: 0
        val today = note?.today ?: 0
        val parts =
            listOf(
                getPluralString(Res.plurals.notification_note_moved, moved, moved),
                getPluralString(Res.plurals.notification_note_waiting, waiting, waiting),
                getPluralString(Res.plurals.notification_note_today, today, today),
            )
        return parts.joinToString(" ")
    }

    private suspend fun bundle(count: Int): String {
        val words = Res.plurals.notification_bundle_count
        return getPluralString(words, count, count)
    }

    private fun titleOf(
        notification: PlannedNotification,
        plan: ShownPlan,
    ): String? {
        val occurrence = plan.occurrences.firstOrNull { it.id == notification.occurrenceId } ?: return null
        val task = plan.tasks.firstOrNull { it.id == occurrence.taskId }
        return occurrence.overrides?.title ?: task?.title
    }
}
