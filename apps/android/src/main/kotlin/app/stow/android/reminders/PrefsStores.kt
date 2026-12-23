package app.stow.android.reminders

import android.content.Context
import app.stow.client.reminders.NotificationAction
import app.stow.client.reminders.NotificationKind
import app.stow.client.reminders.NotificationTextKey
import app.stow.client.reminders.PlannedNotification
import org.json.JSONArray
import org.json.JSONObject
import kotlin.time.Instant

private const val PREFS = "stow.reminders"
private const val SCHEDULED = "scheduled"

/**
 * [ScheduledReminders] in the app's private `SharedPreferences` (spec 004 AC-9, AC-22), as JSON with
 * `org.json` from the platform. A planned notification holds ids, times and kinds only, never task text.
 * Backups are off for the whole app (slice 003 AC-44).
 */
internal class PrefsScheduledReminders(
    context: Context,
) : ScheduledReminders {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    override fun load(): List<PlannedNotification> {
        val stored = prefs.getString(SCHEDULED, null) ?: return emptyList()
        // A list this build cannot read counts as nothing scheduled; the next reschedule writes it again.
        return runCatching {
            val array = JSONArray(stored)
            (0 until array.length()).map { decode(array.getJSONObject(it)) }
        }.getOrDefault(emptyList())
    }

    override fun save(notifications: List<PlannedNotification>) {
        val array = JSONArray(notifications.map(::encode))
        // Written at once: a receiver's process may end right after.
        val _ = prefs.edit().putString(SCHEDULED, array.toString()).commit()
    }

    private fun encode(notification: PlannedNotification): JSONObject =
        JSONObject()
            .put("id", notification.id)
            .put("at", notification.at.toEpochMilliseconds())
            .put("kind", notification.kind.name)
            .put("actions", JSONArray(notification.actions.map { it.name }))
            .put("occurrence", notification.occurrenceId)
            .put("count", notification.count)
            .put("text", notification.textKey.name)

    private fun decode(json: JSONObject): PlannedNotification {
        val actions = json.getJSONArray("actions")
        return PlannedNotification(
            id = json.getString("id"),
            at = Instant.fromEpochMilliseconds(json.getLong("at")),
            kind = NotificationKind.valueOf(json.getString("kind")),
            actions = (0 until actions.length()).map { NotificationAction.valueOf(actions.getString(it)) },
            occurrenceId = json.optString("occurrence").takeIf { json.has("occurrence") },
            count = json.optInt("count").takeIf { json.has("count") },
            textKey = NotificationTextKey.valueOf(json.getString("text")),
        )
    }
}

/** [PermissionMarks] in the same private `SharedPreferences` (spec 004 AC-10). */
internal class PrefsPermissionMarks(
    context: Context,
) : PermissionMarks {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    override fun asked(ask: PermissionAsk): Boolean = prefs.getBoolean(key(ask), false)

    override fun markAsked(ask: PermissionAsk) {
        val _ = prefs.edit().putBoolean(key(ask), true).commit()
    }

    private fun key(ask: PermissionAsk) = "asked.${ask.name}"
}
