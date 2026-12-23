package app.stow.domain

import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlin.jvm.JvmInline
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

@JvmInline
value class TaskId(
    val value: String,
)

/** Energy cost of a task: 1 light, 2 medium, 3 heavy. */
@JvmInline
value class Energy(
    val value: Int,
) {
    init {
        require(value in MIN..MAX) { "Energy must be 1, 2 or 3" }
    }

    companion object {
        const val MIN = 1
        const val MAX = 3
    }
}

enum class TaskType { DAILY_CARE, APPOINTMENT, HOUSEHOLD, BIRTHDAY, OTHER }

enum class Priority { LOW, NORMAL, HIGH }

enum class TimeMode { FIXED_TIME, OPEN_FOR_DAY }

enum class PreferredTime { MORNING, AFTERNOON, EVENING, ANY }

enum class IfNotDone { NOTHING, SUGGEST_FOLLOW_UP, TELL_HELPER }

/** How long before a fixed-time task's time it reminds (*Views*: Reminders; spec 004 AC-1). */
enum class RemindBefore { AT_TIME, MIN_5, MIN_15, MIN_30, MIN_60 }

/**
 * A task's "Cancel near next repeat" setting (AC-19). By default it follows the
 * user's setting (owner answer to #13); the task may override it with [Off] or
 * its own number of days.
 */
sealed interface CancelNearNextRepeat {
    /** Use [UserSettings.cancelNearNextRepeatDays]. */
    data object FollowUser : CancelNearNextRepeat

    /** Off for this task, whatever the user's setting. */
    data object Off : CancelNearNextRepeat

    /** On for this task with [n] days, whatever the user's setting. */
    data class Days(
        val n: Int,
    ) : CancelNearNextRepeat {
        init {
            require(n >= 0) { "Cancel near next repeat needs a number of days of at least 0" }
        }
    }
}

/** The number of days for cancel near next repeat for this task under [settings], or null when it is off (AC-19). */
fun Task.cancelNearNextRepeatDays(settings: UserSettings): Int? =
    when (val setting = cancelNearNextRepeat) {
        CancelNearNextRepeat.FollowUser -> settings.cancelNearNextRepeatDays
        CancelNearNextRepeat.Off -> null
        is CancelNearNextRepeat.Days -> setting.n
    }

/** The defaults one task type sets (*Tasks*: Task types). */
data class TypeDefaults(
    val anchored: Boolean,
    val energy: Energy,
    val timeMode: TimeMode,
    val repeat: RepeatRule,
    val alertHelperAfter: Duration?,
    val ifNotDone: IfNotDone,
) {
    companion object {
        fun of(type: TaskType): TypeDefaults =
            when (type) {
                TaskType.DAILY_CARE -> {
                    TypeDefaults(true, Energy(1), TimeMode.FIXED_TIME, RepeatRule.Daily, null, IfNotDone.NOTHING)
                }

                TaskType.APPOINTMENT -> {
                    TypeDefaults(
                        true,
                        Energy(2),
                        TimeMode.FIXED_TIME,
                        RepeatRule.None,
                        null,
                        IfNotDone.SUGGEST_FOLLOW_UP,
                    )
                }

                TaskType.HOUSEHOLD -> {
                    TypeDefaults(false, Energy(2), TimeMode.OPEN_FOR_DAY, RepeatRule.None, null, IfNotDone.NOTHING)
                }

                TaskType.BIRTHDAY -> {
                    TypeDefaults(true, Energy(1), TimeMode.OPEN_FOR_DAY, RepeatRule.Yearly, null, IfNotDone.NOTHING)
                }

                TaskType.OTHER -> {
                    TypeDefaults(false, Energy(1), TimeMode.OPEN_FOR_DAY, RepeatRule.None, null, IfNotDone.NOTHING)
                }
            }
    }
}

/**
 * A task with every field from the *Tasks* "Task fields" table. Use [create] to fill
 * omitted fields from the type defaults.
 *
 * [time] is only set with [TimeMode.FIXED_TIME]. [alertHelperAfter] is null when the
 * alert is off, [cancelNearNextRepeat] follows the user's setting unless the task
 * overrides it (see [cancelNearNextRepeatDays]), and [autoMoveOff] true means
 * auto-move is off for this task (false follows the user's default).
 * [remindBefore] is when a fixed-time task reminds; [ownReminder] is the clock
 * time of a reminder the user chose and is only allowed on a task open for
 * the day (spec 004 AC-1). [subtasks] is the task's ordered list of at most
 * [Subtask.MAX_PER_TASK] steps with unique ids; it belongs to the task, not to
 * one occurrence (spec 006 AC-1).
 */
@Suppress("LongParameterList")
data class Task(
    val id: TaskId,
    val title: String,
    val date: LocalDate,
    val type: TaskType,
    val timeMode: TimeMode,
    val time: LocalTime?,
    val preferredTime: PreferredTime,
    val duration: Duration,
    val anchored: Boolean,
    val priority: Priority,
    val energy: Energy,
    val restAfter: Duration,
    val repeat: RepeatRule,
    val cancelNearNextRepeat: CancelNearNextRepeat,
    val doneBy: LocalDate?,
    val autoMoveOff: Boolean,
    val alertHelperAfter: Duration?,
    val ifNotDone: IfNotDone,
    val private: Boolean,
    val note: String?,
    val remindBefore: RemindBefore = RemindBefore.AT_TIME,
    val ownReminder: LocalTime? = null,
    val subtasks: List<Subtask> = emptyList(),
) {
    init {
        require(title.isNotBlank()) { "A task needs a title" }
        require(ownReminder == null || timeMode == TimeMode.OPEN_FOR_DAY) {
            "Only a task open for the day can have an own reminder"
        }
        require(subtasks.size <= Subtask.MAX_PER_TASK) { "A task has at most ${Subtask.MAX_PER_TASK} subtasks" }
        require(subtasks.distinctBy { it.id }.size == subtasks.size) { "Each subtask of a task needs its own id" }
    }

    companion object {
        /**
         * Creates a task from a title and a date. Every field left out takes its
         * default from [type] (AC-2); every field given overrides it (AC-3).
         * The preferred time of day, if not given, is the one [time] falls in or is
         * nearest to in [timesOfDay] (owner answer to #12), else any. A fixed-time
         * task with no time prefers any and is planned as open for the day (#11).
         */
        @Suppress("LongParameterList")
        fun create(
            id: TaskId,
            title: String,
            date: LocalDate,
            type: TaskType = TaskType.OTHER,
            timeMode: TimeMode? = null,
            time: LocalTime? = null,
            preferredTime: PreferredTime? = null,
            duration: Duration = 30.minutes,
            anchored: Boolean? = null,
            priority: Priority = Priority.NORMAL,
            energy: Energy? = null,
            restAfter: Duration = Duration.ZERO,
            repeat: RepeatRule? = null,
            cancelNearNextRepeat: CancelNearNextRepeat = CancelNearNextRepeat.FollowUser,
            doneBy: LocalDate? = null,
            autoMoveOff: Boolean = false,
            alertHelperAfter: Duration? = null,
            ifNotDone: IfNotDone? = null,
            private: Boolean = false,
            note: String? = null,
            timesOfDay: TimesOfDay = TimesOfDay.DEFAULT,
            remindBefore: RemindBefore = RemindBefore.AT_TIME,
            ownReminder: LocalTime? = null,
            subtasks: List<Subtask> = emptyList(),
        ): Task {
            val defaults = TypeDefaults.of(type)
            val mode = timeMode ?: defaults.timeMode
            val fixedTime = if (mode == TimeMode.FIXED_TIME) time else null
            return Task(
                id = id,
                title = title,
                date = date,
                type = type,
                timeMode = mode,
                time = fixedTime,
                preferredTime = preferredTime ?: fixedTime?.let(timesOfDay::nearest) ?: PreferredTime.ANY,
                duration = duration,
                anchored = anchored ?: defaults.anchored,
                priority = priority,
                energy = energy ?: defaults.energy,
                restAfter = restAfter,
                repeat = repeat ?: defaults.repeat,
                cancelNearNextRepeat = cancelNearNextRepeat,
                doneBy = doneBy,
                autoMoveOff = autoMoveOff,
                alertHelperAfter = alertHelperAfter ?: defaults.alertHelperAfter,
                ifNotDone = ifNotDone ?: defaults.ifNotDone,
                private = private,
                note = note,
                remindBefore = remindBefore,
                ownReminder = ownReminder,
                subtasks = subtasks,
            )
        }
    }
}
