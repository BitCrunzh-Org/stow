package app.stow.client.views

import app.stow.api.Action
import app.stow.api.OccurrenceDto
import app.stow.api.TaskDto
import app.stow.api.toDomain
import app.stow.domain.Now
import app.stow.domain.coversEveryDay
import kotlinx.datetime.LocalTime

private const val SECONDS_PER_MINUTE = 60
private const val LAST_MINUTE_OF_DAY = 24 * 60 - 1

private const val LATER_SHORT = 15
private const val LATER_MEDIUM = 30
private const val LATER_LONG = 60

/** The Later today choices in minutes (Views "Reminders" — Postpone). */
private val LATER_MINUTES = listOf(LATER_SHORT, LATER_MEDIUM, LATER_LONG)

/**
 * The postpone choices a task gets (AC-24). [laterMinutes] are the Later
 * today choices; [pickATime] is whether "pick a time" is offered;
 * [anotherDay] is the Another day choice's label, null when it is not
 * offered. Skip this time is always offered, so it has no field.
 */
data class PostponeChoices(
    val laterMinutes: List<Int>,
    val pickATime: Boolean,
    val anotherDay: AnotherDayChoice?,
)

/** The label of the Another day choice: "Skip today" for a task that repeats every day (OQ-15 b). */
enum class AnotherDayChoice { ANOTHER_DAY, SKIP_TODAY }

/** What a Later today choice does: send an action, or snooze on this phone only (OQ-3 a). */
sealed interface PostponeEffect {
    data class Send(
        val action: Action,
    ) : PostponeEffect

    data class Snooze(
        val snooze: LocalSnooze,
    ) : PostponeEffect
}

/**
 * Postpone choices and the action each sends (plan 003 "views/Postpone.kt";
 * spec 003 AC-24): pure, no I/O, time passed in. Actions carry
 * `clientActionId = ""`; the queue fills it in. Every action names the
 * occurrence by its repeat date.
 *
 * - Fixed time, not Anchored: 15/30/60 send `PostponeReminder` (the task
 *   keeps its slot); a picked time sends `MoveByHand` to today at that time.
 * - Open for the day (the occurrence has no time), not Anchored: 15/30/60
 *   and a picked time give a [LocalSnooze] until then.
 * - Anchored: only 15/30/60 and Skip; nothing here moves an Anchored task.
 * - Another day sends `PostponeToAnotherDay`, or `MarkSkipped` ("Skip today")
 *   when the task's repeat covers every day.
 *
 * A snooze that would run past midnight ends at 23:59 the same day: it is a
 * "later today" choice and applies only on its own date.
 */
object Postpone {
    /** The choices for [occurrence] of [task]. */
    fun choices(
        task: TaskDto,
        occurrence: OccurrenceDto,
    ): PostponeChoices {
        require(occurrence.taskId == task.id) { "The occurrence is not of this task" }
        return if (task.anchored) {
            PostponeChoices(LATER_MINUTES, pickATime = false, anotherDay = null)
        } else {
            val label = if (coversEveryDay(task)) AnotherDayChoice.SKIP_TODAY else AnotherDayChoice.ANOTHER_DAY
            PostponeChoices(LATER_MINUTES, pickATime = true, anotherDay = label)
        }
    }

    /** Later today by [minutes] (15, 30 or 60) at [now]. */
    fun later(
        task: TaskDto,
        occurrence: OccurrenceDto,
        minutes: Int,
        now: Now,
    ): PostponeEffect {
        require(minutes in LATER_MINUTES) { "Later today is 15, 30 or 60 minutes" }
        return if (occurrence.time == null) {
            snooze(occurrence, now, addMinutes(now.time, minutes))
        } else {
            PostponeEffect.Send(Action.PostponeReminder("", task.id, occurrence.repeatDate, minutes))
        }
    }

    /** Later today until the picked [time]; not offered for an Anchored task. */
    fun atTime(
        task: TaskDto,
        occurrence: OccurrenceDto,
        time: LocalTime,
        now: Now,
    ): PostponeEffect {
        require(!task.anchored) { "An Anchored task is not moved to a picked time" }
        return if (occurrence.time == null) {
            snooze(occurrence, now, time)
        } else {
            PostponeEffect.Send(Action.MoveByHand("", task.id, occurrence.repeatDate, now.date, time))
        }
    }

    /** Another day, or Skip today for a task that repeats every day; not offered for an Anchored task. */
    fun anotherDay(
        task: TaskDto,
        occurrence: OccurrenceDto,
    ): Action {
        require(!task.anchored) { "Another day is not offered for an Anchored task" }
        return if (coversEveryDay(task)) {
            Action.MarkSkipped("", task.id, occurrence.repeatDate)
        } else {
            Action.PostponeToAnotherDay("", task.id, occurrence.repeatDate)
        }
    }

    /** Skip this time, for every kind of task. */
    fun skip(
        task: TaskDto,
        occurrence: OccurrenceDto,
    ): Action.MarkSkipped = Action.MarkSkipped("", task.id, occurrence.repeatDate)

    private fun coversEveryDay(task: TaskDto): Boolean = task.repeat.toDomain().coversEveryDay

    private fun snooze(
        occurrence: OccurrenceDto,
        now: Now,
        until: LocalTime,
    ): PostponeEffect = PostponeEffect.Snooze(LocalSnooze(occurrence.id, now.date, until))

    private fun addMinutes(
        time: LocalTime,
        minutes: Int,
    ): LocalTime {
        val total = (time.toSecondOfDay() / SECONDS_PER_MINUTE + minutes).coerceAtMost(LAST_MINUTE_OF_DAY)
        return LocalTime.fromSecondOfDay(total * SECONDS_PER_MINUTE)
    }
}
