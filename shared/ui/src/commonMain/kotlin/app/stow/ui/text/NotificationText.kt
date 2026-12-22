package app.stow.ui.text

import app.stow.client.reminders.NotificationAction
import app.stow.client.reminders.NotificationTextKey
import app.stow.client.reminders.PlannedNotification
import app.stow.client.sync.ShownPlan
import app.stow.ui.resources.Res
import app.stow.ui.resources.next_done
import app.stow.ui.resources.next_postpone
import app.stow.ui.resources.notification_bundle_count
import app.stow.ui.resources.notification_open
import app.stow.ui.resources.notification_private_task
import app.stow.ui.resources.notification_titles_hidden
import org.jetbrains.compose.resources.getPluralString
import org.jetbrains.compose.resources.getString

/**
 * The words of a planned notification (plan 004; spec 004 AC-7, AC-23;
 * *Views* "Lock screen"), from Compose resources, for the phone shells.
 *
 * The title is looked up in the phone's copy of the plan by occurrence id:
 * the "only this time" title, else the task's. The note is never shown. A
 * title notification whose occurrence is gone reads the neutral text.
 */
object NotificationText {
    /** The one line [notification] shows, chosen by its text key. */
    suspend fun text(
        notification: PlannedNotification,
        plan: ShownPlan,
    ): String =
        when (notification.textKey) {
            NotificationTextKey.TASK_TITLE -> titleOf(notification, plan) ?: neutral()
            NotificationTextKey.PRIVATE_TASK -> getString(Res.string.notification_private_task)
            NotificationTextKey.TITLES_HIDDEN -> neutral()
            NotificationTextKey.BUNDLE_COUNT -> bundle(notification.count ?: 0)
        }

    /** The words on the button for [action]. */
    suspend fun actionLabel(action: NotificationAction): String =
        when (action) {
            NotificationAction.DONE -> getString(Res.string.next_done)
            NotificationAction.POSTPONE -> getString(Res.string.next_postpone)
            NotificationAction.OPEN -> getString(Res.string.notification_open)
        }

    private suspend fun neutral(): String = getString(Res.string.notification_titles_hidden)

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
