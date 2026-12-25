package app.stow.android.reminders

import app.stow.api.Action
import app.stow.api.CancelNearNextRepeatDto
import app.stow.api.OccurrenceDto
import app.stow.api.ReminderSettingsDto
import app.stow.api.RepeatRuleDto
import app.stow.api.TaskDto
import app.stow.client.reminders.NotificationAnswers
import app.stow.client.reminders.NotificationKind
import app.stow.client.reminders.PlannedNotification
import app.stow.client.reminders.ReminderScheduler
import app.stow.client.reminders.ReminderSync
import app.stow.client.reminders.planReminders
import app.stow.client.sync.ShownPlan
import app.stow.client.views.LocalSnooze
import app.stow.domain.IfNotDone
import app.stow.domain.OccurrenceStatus
import app.stow.domain.PreferredTime
import app.stow.domain.Priority
import app.stow.domain.ReminderSettings
import app.stow.domain.TaskType
import app.stow.domain.TimeMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.UtcOffset
import kotlinx.datetime.asTimeZone
import kotlinx.datetime.toInstant
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * Plans, fakes and a rig for the Android scheduler tests (spec 004 T-13). The phone is in Copenhagen in
 * winter (UTC+01:00, a fixed offset); it is Tuesday 15 December 2026. Waking hours and the grace period are
 * the defaults (08:00 to 22:00, 30 minutes), because the plans carry no plan settings.
 *
 * The fakes stand in for the Android-facing ports that the real app backs with `AlarmManager`,
 * `NotificationManager` and `SharedPreferences`. Android unit tests run against a stubbed `android.jar`, and
 * Robolectric is not in the library table (plan 003 "Test strategy"; `docs/architecture.md`), so every class
 * under test here must be plain Kotlin with no `android.*` calls.
 */
internal object Kit {
    val TUESDAY: LocalDate = LocalDate(2026, 12, 15)
    val WEDNESDAY: LocalDate = LocalDate(2026, 12, 16)
    val zone: TimeZone = UtcOffset(hours = 1).asTimeZone()

    fun at(
        date: LocalDate,
        hour: Int,
        minute: Int = 0,
    ): Instant = LocalDateTime(date, LocalTime(hour, minute)).toInstant(zone)

    /** Tuesday 07:30, before any reminder of the day. */
    val earlyTuesday: Instant = at(TUESDAY, 7, 30)

    fun task(
        id: String,
        type: TaskType = TaskType.HOUSEHOLD,
        time: LocalTime? = null,
        anchored: Boolean = false,
        private: Boolean = false,
    ): TaskDto =
        TaskDto(
            id = "task-$id",
            title = id,
            date = TUESDAY,
            type = type,
            timeMode = if (time == null) TimeMode.OPEN_FOR_DAY else TimeMode.FIXED_TIME,
            time = time,
            preferredTime = PreferredTime.ANY,
            durationMinutes = 30,
            anchored = anchored,
            priority = Priority.NORMAL,
            energy = 2,
            restAfterMinutes = 0,
            repeat = RepeatRuleDto.None,
            cancelNearNextRepeat = CancelNearNextRepeatDto.FollowUser,
            doneBy = null,
            autoMoveOff = false,
            alertHelperAfterMinutes = null,
            ifNotDone = IfNotDone.NOTHING,
            private = private,
            note = "secret note of $id",
        )

    /** A fixed-time appointment on Tuesday at [hour]. */
    fun appointment(
        id: String,
        hour: Int,
        anchored: Boolean = false,
        private: Boolean = false,
    ): TaskDto {
        val time = LocalTime(hour, 0)
        return task(id, type = TaskType.APPOINTMENT, time = time, anchored = anchored, private = private)
    }

    /** Anchored daily care (medicine) on Tuesday at [hour]. */
    fun medicine(
        id: String = "medicine",
        hour: Int = 9,
    ): TaskDto = task(id, type = TaskType.DAILY_CARE, time = LocalTime(hour, 0), anchored = true)

    fun occurrenceOf(
        task: TaskDto,
        date: LocalDate = task.date,
        time: LocalTime? = task.time,
        status: OccurrenceStatus = OccurrenceStatus.PLANNED,
    ): OccurrenceDto =
        OccurrenceDto(
            id = "occ-${task.id.removePrefix("task-")}-${task.date}",
            taskId = task.id,
            repeatDate = task.date,
            date = date,
            time = time,
            status = status,
            moveCount = 0,
            handPlaced = false,
            waitingSince = null,
            notMoved = false,
            postponedTo = null,
        )

    fun planOf(
        vararg tasks: TaskDto,
        settings: ReminderSettingsDto? = null,
    ): ShownPlan {
        val occurrences = tasks.map { occurrenceOf(it) }
        return ShownPlan(tasks.toList(), occurrences, emptyList(), null, reminderSettings = settings)
    }

    /** The real reminder planning (T-5, T-6) for [plan] at [now]. */
    fun planned(
        plan: ShownPlan,
        now: Instant = earlyTuesday,
    ): List<PlannedNotification> = planReminders(plan, plan.reminders, zone, now)

    fun List<PlannedNotification>.first(kind: NotificationKind): PlannedNotification = first { it.kind == kind }

    fun clockAt(now: Instant): Clock =
        object : Clock {
            override fun now(): Instant = now
        }
}

/** AlarmManager stand-in: the pending alarms by request code. */
internal class FakeAlarms(
    var exactAllowed: Boolean = true,
) : ReminderAlarms {
    data class Alarm(
        val notificationId: String,
        val at: Instant,
        val exact: Boolean,
    )

    val pending = mutableMapOf<Int, Alarm>()

    override fun exactAllowed(): Boolean = exactAllowed

    override fun set(
        requestCode: Int,
        notificationId: String,
        at: Instant,
        exact: Boolean,
    ) {
        pending[requestCode] = Alarm(notificationId, at, exact)
    }

    override fun cancel(requestCode: Int) {
        pending.remove(requestCode)
    }

    fun idsPending(): Set<String> = pending.values.map { it.notificationId }.toSet()
}

/** NotificationManager stand-in: the channels that exist and the notifications on screen. */
internal class FakeNotifications : ReminderNotifications {
    var channels: List<ChannelSpec> = emptyList()
    val shown = mutableListOf<ShownReminder>()

    override fun createChannels(channels: List<ChannelSpec>) {
        this.channels = channels
    }

    override fun show(reminder: ShownReminder) {
        shown.removeAll { it.requestCode == reminder.requestCode }
        shown += reminder
    }

    override fun remove(notificationId: String) {
        shown.removeAll { it.notificationId == notificationId }
    }

    override fun removeFor(occurrenceId: String) {
        shown.removeAll { it.occurrenceId == occurrenceId }
    }
}

/** SharedPreferences stand-in: what was scheduled last, kept across process restarts and reboots. */
internal class FakeScheduledStore : ScheduledReminders {
    var saved: List<PlannedNotification> = emptyList()

    override fun load(): List<PlannedNotification> = saved

    override fun save(notifications: List<PlannedNotification>) {
        saved = notifications
    }
}

/** The "already asked" marks of the permission flow, kept across app starts. */
internal class FakePermissionMarks : PermissionMarks {
    val asked = mutableSetOf<PermissionAsk>()

    override fun asked(ask: PermissionAsk): Boolean = ask in asked

    override fun markAsked(ask: PermissionAsk) {
        asked += ask
    }
}

/** A scheduler that only remembers the last list, for the parts that need a [ReminderSync] but test something else. */
internal class LastListScheduler : ReminderScheduler {
    var last: List<PlannedNotification>? = null

    override suspend fun replace(notifications: List<PlannedNotification>) {
        last = notifications
    }

    override suspend fun cancelAll() {
        last = emptyList()
    }
}

/**
 * The receiver side wired as the app wires it: the real [ReminderSync] (the AC-22 check) and
 * [NotificationAnswers] (Done and Postpone into the action queue, here a list), over [plan], with fake ports.
 * [text] stands in for `NotificationText.text` from `shared/ui` and returns the text key's name, so tests
 * can see which text was chosen without Compose resources. [syncRequests] counts the background syncs asked
 * for after an answer (T-14).
 */
internal class FiringRig(
    plan: ShownPlan,
    now: Instant,
) {
    val plans = MutableStateFlow<ShownPlan?>(plan)
    val alarms = FakeAlarms()
    val notifications = FakeNotifications()
    val store = FakeScheduledStore()
    val queue = mutableListOf<Action>()
    val snoozes = mutableListOf<LocalSnooze>()

    /** How many times a background sync was asked for soon (T-14: `SyncSchedule.requestSoon`). */
    var syncRequests = 0
    private val clock = Kit.clockAt(now)
    val sync = ReminderSync(plans, LastListScheduler(), clock, { Kit.zone }, { snoozes.toList() })
    val answers =
        NotificationAnswers(
            plans = plans,
            enqueue = { action -> action.also { queue += it } },
            keepSnooze = { snooze, _ -> snoozes += snooze },
            reminders = sync,
            clock = clock,
            zone = { Kit.zone },
        )
    val fired =
        FiredReminders(
            store = store,
            plan = { plans.value },
            sync = sync,
            answers = answers,
            alarms = alarms,
            notifications = notifications,
            text = { notification, _ -> "text:${notification.textKey}" },
            syncSoon = { syncRequests++ },
        )

    /** Schedules [notifications] as the scheduler would, so the receiver finds them. */
    suspend fun schedule(notifications: List<PlannedNotification>) {
        val scheduler = AndroidReminderScheduler(alarms, this.notifications, store) { currentSettings() }
        scheduler.replace(notifications)
    }

    fun currentSettings(): ReminderSettings = plans.value?.reminders ?: ReminderSettings()
}
