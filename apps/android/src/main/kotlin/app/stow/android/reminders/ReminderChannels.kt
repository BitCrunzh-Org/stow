package app.stow.android.reminders

import app.stow.client.reminders.NotificationKind
import app.stow.client.reminders.PlannedNotification
import app.stow.client.sync.ShownPlan
import app.stow.domain.ReminderSettings
import app.stow.domain.ReminderSound
import app.stow.domain.TaskType

/** The kinds of notification channel (spec 004 AC-10). */
enum class ReminderChannel { REMINDERS, ANCHORED_CARE, BUNDLE_AND_NOTES, QUESTIONS }

/** One notification channel as Android should have it; the id changes with the sound and Do Not Disturb flag. */
data class ChannelSpec(
    val id: String,
    val kind: ReminderChannel,
    val sound: Boolean,
    val vibrate: Boolean,
    val bypassDnd: Boolean,
)

/**
 * The channels for the reminder settings and the channel of each notification (spec 004 AC-10, AC-12).
 *
 * Android cannot change a channel's sound or Do Not Disturb flag once made, so both are part of the id. Only
 * Anchored daily care asks to pass Do Not Disturb, and only when the user allowed it.
 */
object ReminderChannels {
    fun specs(settings: ReminderSettings): List<ChannelSpec> =
        ReminderChannel.entries.map { kind ->
            val bypassDnd = kind == ReminderChannel.ANCHORED_CARE && settings.anchoredThroughFocus
            val sound = settings.sound.name.lowercase()
            val dnd = if (bypassDnd) ".dnd" else ""
            ChannelSpec(
                id = "stow.${kind.name.lowercase()}.$sound$dnd",
                kind = kind,
                sound = settings.sound == ReminderSound.DEFAULT,
                vibrate = settings.sound != ReminderSound.SILENT,
                bypassDnd = bypassDnd,
            )
        }

    /**
     * The channel [notification] rings on: the daily bundle and the morning note on "daily bundle and notes",
     * the check-in questions on "questions", Anchored daily care on its own, else the reminders channel.
     */
    fun of(
        notification: PlannedNotification,
        plan: ShownPlan?,
    ): ReminderChannel =
        when (notification.kind) {
            NotificationKind.DAILY_BUNDLE, NotificationKind.MORNING_NOTE -> ReminderChannel.BUNDLE_AND_NOTES
            NotificationKind.APPOINTMENT_QUESTION, NotificationKind.DAY_FEELING_QUESTION -> ReminderChannel.QUESTIONS
            else -> taskChannel(notification, plan)
        }

    /** Anchored daily care on its own channel, every other task reminder on the reminders channel. */
    private fun taskChannel(
        notification: PlannedNotification,
        plan: ShownPlan?,
    ): ReminderChannel {
        val occurrence = plan?.occurrences?.firstOrNull { it.id == notification.occurrenceId }
        val task = occurrence?.let { found -> plan.tasks.firstOrNull { it.id == found.taskId } }
        val anchoredCare = task != null && task.anchored && task.type == TaskType.DAILY_CARE
        return if (anchoredCare) ReminderChannel.ANCHORED_CARE else ReminderChannel.REMINDERS
    }
}
