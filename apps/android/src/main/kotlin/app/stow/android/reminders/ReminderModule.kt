package app.stow.android.reminders

import android.content.Context
import app.stow.client.reminders.ExactAlarms
import app.stow.client.reminders.NotificationAnswers
import app.stow.client.reminders.ReminderSync
import app.stow.client.sync.ShownPlan
import app.stow.client.sync.SyncEngine
import app.stow.client.sync.SyncSchedule
import app.stow.domain.ReminderSettings
import app.stow.ui.next.StoredSnoozes
import app.stow.ui.text.NotificationText
import kotlinx.coroutines.flow.StateFlow
import kotlinx.datetime.IllegalTimeZoneException
import kotlinx.datetime.TimeZone
import org.koin.core.module.Module
import org.koin.dsl.module

/**
 * The Android reminder pieces (spec 004 T-13): the scheduler over `AlarmManager`, `NotificationManager` and
 * the phone's store, the [ReminderSync] the app starts, [NotificationAnswers] and [FiredReminders] for the
 * receivers. Reminders work in the plan's zone, as the views do; snoozes are the Next view's.
 */
fun reminderModule(context: Context): Module =
    module {
        single { SystemNotifications(context) }
        single { SystemAlarms(context) }
        single { PrefsScheduledReminders(context) }
        single { PrefsPermissionMarks(context) }
        single {
            val engine = get<SyncEngine>()
            AndroidReminderScheduler(get<SystemAlarms>(), get<SystemNotifications>(), get<PrefsScheduledReminders>()) {
                engine.plan.value?.reminders ?: ReminderSettings()
            }
        }
        single<ExactAlarms> { get<AndroidReminderScheduler>() }
        single { StoredSnoozes(get(), planZone(get<SyncEngine>().plan)) }
        single {
            val engine = get<SyncEngine>()
            val scheduler = get<AndroidReminderScheduler>()
            ReminderSync(engine.plan, scheduler, get(), planZone(engine.plan), get<StoredSnoozes>()::snoozes)
        }
        single {
            val engine = get<SyncEngine>()
            val keepSnooze = get<StoredSnoozes>()::keep
            NotificationAnswers(engine.plan, engine::enqueue, keepSnooze, get(), get(), planZone(engine.plan))
        }
        single {
            val engine = get<SyncEngine>()
            FiredReminders(
                store = get<PrefsScheduledReminders>(),
                plan = {
                    engine.load()
                    engine.plan.value
                },
                sync = get(),
                answers = get(),
                alarms = get<SystemAlarms>(),
                notifications = get<SystemNotifications>(),
                text = NotificationText::text,
                syncSoon = get<SyncSchedule>()::requestSoon,
            )
        }
    }

/** The plan settings' zone, else the phone's, read again on every call (as the views' zone). */
private fun planZone(plan: StateFlow<ShownPlan?>): () -> TimeZone =
    {
        plan.value?.settings?.let { zoneOrNull(it.timeZone) } ?: TimeZone.currentSystemDefault()
    }

private fun zoneOrNull(id: String): TimeZone? =
    try {
        TimeZone.of(id)
    } catch (_: IllegalTimeZoneException) {
        null
    }
