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

/** How a task repeats. The remaining rules and their expansion come in T-3 (AC-4). */
sealed interface RepeatRule {
    data object None : RepeatRule

    data object Daily : RepeatRule

    /** Every year on the task's date. */
    data object Yearly : RepeatRule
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
 * alert is off, [cancelNearNextRepeatDays] is null when cancel near next repeat is off,
 * and [autoMoveOff] true means auto-move is off for this task (false follows the user's default).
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
    val cancelNearNextRepeatDays: Int?,
    val doneBy: LocalDate?,
    val autoMoveOff: Boolean,
    val alertHelperAfter: Duration?,
    val ifNotDone: IfNotDone,
    val private: Boolean,
    val note: String?,
) {
    init {
        require(title.isNotBlank()) { "A task needs a title" }
    }

    companion object {
        /**
         * Creates a task from a title and a date. Every field left out takes its
         * default from [type] (AC-2); every field given overrides it (AC-3).
         * The preferred time of day, if not given, is taken from [time] using
         * [timesOfDay], else any.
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
            cancelNearNextRepeatDays: Int? = 2,
            doneBy: LocalDate? = null,
            autoMoveOff: Boolean = false,
            alertHelperAfter: Duration? = null,
            ifNotDone: IfNotDone? = null,
            private: Boolean = false,
            note: String? = null,
            timesOfDay: TimesOfDay = TimesOfDay.DEFAULT,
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
                preferredTime = preferredTime ?: fixedTime?.let(timesOfDay::at) ?: PreferredTime.ANY,
                duration = duration,
                anchored = anchored ?: defaults.anchored,
                priority = priority,
                energy = energy ?: defaults.energy,
                restAfter = restAfter,
                repeat = repeat ?: defaults.repeat,
                cancelNearNextRepeatDays = cancelNearNextRepeatDays,
                doneBy = doneBy,
                autoMoveOff = autoMoveOff,
                alertHelperAfter = alertHelperAfter ?: defaults.alertHelperAfter,
                ifNotDone = ifNotDone ?: defaults.ifNotDone,
                private = private,
                note = note,
            )
        }
    }
}
