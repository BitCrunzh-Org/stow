package app.stow.client.reminders

import app.stow.api.TaskDto
import app.stow.domain.ReminderSettings

/**
 * Which kind of text a notification shows (plan 004 "title text key"; spec
 * 004 AC-7; *Views* "Lock screen"). The words themselves are made in
 * `shared/ui`, so a planned notification holds no task text. A private
 * task's question reads [PRIVATE_TASK]; with titles hidden every question
 * reads [QUESTION_HIDDEN] (OQ-5).
 */
enum class NotificationTextKey {
    TASK_TITLE,
    PRIVATE_TASK,
    TITLES_HIDDEN,
    BUNDLE_COUNT,
    MORNING_NOTE,
    APPOINTMENT_QUESTION,
    DAY_FEELING_QUESTION,
    QUESTION_HIDDEN,
}

/**
 * The text key of a reminder of [task]: with titles hidden every task
 * reminder reads the neutral text, private or not; else a private task reads
 * as a private task; else the title is shown.
 */
internal fun taskTextKey(
    task: TaskDto,
    settings: ReminderSettings,
): NotificationTextKey =
    when {
        !settings.showTitles -> NotificationTextKey.TITLES_HIDDEN
        task.private -> NotificationTextKey.PRIVATE_TASK
        else -> NotificationTextKey.TASK_TITLE
    }
