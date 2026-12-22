package app.stow.client.reminders

import app.stow.api.Action
import app.stow.client.sync.ShownPlan
import app.stow.client.views.LocalSnooze
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Instant

/**
 * A [ReminderScheduler] standing in for the phone's notification system
 * (plan 004 "reminders/ReminderScheduler.kt"; the Android and iOS `actual`s
 * come in T-13 and T-15). [pending] is what the phone would ring: the last
 * list given to `replace`, empty after `cancelAll` or a [reboot].
 */
class FakeReminderScheduler(
    initial: List<PlannedNotification> = emptyList(),
) : ReminderScheduler {
    var pending: List<PlannedNotification> = initial
        private set

    override suspend fun replace(notifications: List<PlannedNotification>) {
        pending = notifications
    }

    override suspend fun cancelAll() {
        pending = emptyList()
    }

    /** Android forgets every alarm when the phone restarts. */
    fun reboot() {
        pending = emptyList()
    }

    /** The pending notifications of [occurrenceId]. */
    fun of(occurrenceId: String): List<PlannedNotification> = pending.filter { it.occurrenceId == occurrenceId }
}

/** A clock the test sets by hand: the user changing the phone's clock is [now] jumping. */
class HandClock(
    var now: Instant,
) : Clock {
    override fun now(): Instant = now

    fun advance(by: Duration) {
        now += by
    }
}

/** The phone's "Later today" snoozes, kept in memory (in the app: `StoredSnoozes` in `shared/ui`). */
class MemorySnoozes {
    val kept = mutableListOf<LocalSnooze>()

    /** The `snoozes` port of [ReminderSync]: the snoozes of occurrences in the plan. */
    suspend fun snoozes(plan: ShownPlan): List<LocalSnooze> {
        val ids = plan.occurrences.map { it.id }.toSet()
        return kept.filter { it.occurrenceId in ids }
    }

    /** The `keepSnooze` port of [NotificationAnswers]; a second snooze of the same occurrence replaces the first. */
    suspend fun keep(
        snooze: LocalSnooze,
        plan: ShownPlan,
    ) {
        if (plan.occurrences.none { it.id == snooze.occurrenceId }) return
        kept.removeAll { it.occurrenceId == snooze.occurrenceId && it.date == snooze.date }
        kept += snooze
    }
}

/** An action queue stand-in that keeps every action it is given, in order. */
class RecordingQueue {
    val actions = mutableListOf<Action>()

    suspend fun enqueue(action: Action): Action {
        actions += action
        return action
    }
}

/**
 * Everything a [ReminderSync] test needs: the shown plan as a flow (in the
 * app: `SyncEngine.plan`), the fake scheduler, a hand clock, the phone's
 * zone (changeable) and snoozes. [sync] and [answers] are the classes under
 * test, wired as the app wires them.
 */
class ReminderRig(
    plan: ShownPlan?,
    now: Instant = ReminderFixtures.earlyTuesday,
    scheduled: List<PlannedNotification> = emptyList(),
) {
    val plans = MutableStateFlow(plan)
    val scheduler = FakeReminderScheduler(scheduled)
    val clock = HandClock(now)
    var zone = ReminderFixtures.zone
    val snoozes = MemorySnoozes()
    val queue = RecordingQueue()

    val sync =
        ReminderSync(
            plans = plans,
            scheduler = scheduler,
            clock = clock,
            zone = { zone },
            snoozes = snoozes::snoozes,
        )

    val answers =
        NotificationAnswers(
            plans = plans,
            enqueue = queue::enqueue,
            keepSnooze = snoozes::keep,
            reminders = sync,
            clock = clock,
            zone = { zone },
        )

    /** What planning gives for [shown] at the clock's now in the rig's zone with the rig's snoozes. */
    suspend fun expected(shown: ShownPlan = checkNotNull(plans.value)): List<PlannedNotification> =
        planReminders(shown, shown.reminders, zone, clock.now(), snoozes.snoozes(shown))
}
