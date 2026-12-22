package app.stow.client.reminders

import kotlin.time.Instant

/**
 * What a planned notification reminds of (spec 004 AC-4; *Views* "Reminders"
 * table); [OPEN_TASK] is the reminder of a task without a time in a free slot
 * (AC-4a).
 */
enum class NotificationKind { FIXED_TIME, GENTLE_REPEAT, DAILY_BUNDLE, OWN_REMINDER, BIRTHDAY, OPEN_TASK }

/** The buttons on a notification (spec 004 AC-4). */
enum class NotificationAction { DONE, POSTPONE, OPEN }

/**
 * One notification the phone should schedule (plan 004
 * "reminders/PlannedNotification.kt"; spec 004 AC-4, AC-8).
 *
 * [id] is built from the occurrence (or the day, for the daily bundle), the
 * [kind] and the repeat number only, so it stays the same while the plan does
 * and does not depend on now or on the notification's place in the list.
 * [occurrenceId] is null for the daily bundle; [count] is the bundle's number
 * of tasks and null for every other kind. [textKey] says which kind of text
 * the notification shows; it holds no task text.
 */
data class PlannedNotification(
    val id: String,
    val at: Instant,
    val kind: NotificationKind,
    val actions: List<NotificationAction>,
    val occurrenceId: String?,
    val count: Int? = null,
    val textKey: NotificationTextKey,
)
