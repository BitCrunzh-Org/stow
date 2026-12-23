package app.stow.android.reminders

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import app.stow.client.reminders.ReminderSync
import app.stow.client.sync.SyncEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.koin.mp.KoinPlatform

/** A reminder's alarm went off (spec 004 AC-9, AC-22): shows it if the phone's plan still has it. */
class ReminderAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        val id = intent.getStringExtra(ReminderIntents.EXTRA_NOTIFICATION) ?: return
        runAsync { KoinPlatform.getKoin().get<FiredReminders>().fire(id) }
    }
}

/** A button on a reminder was pressed (spec 004 AC-13, AC-14): answered without opening the app. */
class ReminderButtonReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        val id = intent.getStringExtra(ReminderIntents.EXTRA_NOTIFICATION) ?: return
        val button = ReminderIntents.buttonOf(intent.action) ?: return
        runAsync { KoinPlatform.getKoin().get<FiredReminders>().press(id, button) }
    }
}

/** A reboot, a clock or time-zone change, or a changed exact-alarm permission (spec 004 AC-9, AC-10). */
class RescheduleReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        RescheduleTriggers.of(intent.action) ?: return
        runAsync {
            val koin = KoinPlatform.getKoin()
            koin.get<SyncEngine>().load()
            koin.get<ReminderSync>().reschedule()
        }
    }
}

/** Runs [block] off the main thread and keeps the receiver alive until it ends. */
private fun BroadcastReceiver.runAsync(block: suspend () -> Unit) {
    val pending = goAsync()
    CoroutineScope(Dispatchers.Default).launch {
        try {
            block()
        } finally {
            pending.finish()
        }
    }
}
