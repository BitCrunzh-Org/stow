package app.stow.client.reminders

/**
 * The phone's notification system (plan 004 "reminders/ReminderScheduler.kt";
 * spec 004 AC-9): the Android and iOS shells implement it.
 */
interface ReminderScheduler {
    /**
     * Makes [notifications] the full set of pending notifications: what is not
     * in the list is cancelled, what is in it is (re)scheduled by
     * [PlannedNotification.id].
     */
    suspend fun replace(notifications: List<PlannedNotification>)

    /** Cancels every pending notification. */
    suspend fun cancelAll()
}
