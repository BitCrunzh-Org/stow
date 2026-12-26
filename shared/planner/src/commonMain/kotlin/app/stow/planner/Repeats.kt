// Named Repeats.kt as in plan.md: it holds the repeat rules for re-planning.
@file:Suppress("MatchingDeclarationName", "ktlint:standard:filename")

package app.stow.planner

import app.stow.domain.Now
import app.stow.domain.Occurrence
import app.stow.domain.Task
import app.stow.domain.UserSettings
import app.stow.domain.cancelNearNextRepeatDays
import app.stow.domain.nextOccurrenceAfter
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus

/**
 * How far a repeating occurrence may move to another day (AC-19): its series'
 * [nextDate], and the [lastDay] it may be moved to. With cancel near next repeat on
 * ([cancelNear]) for N days, a day N days or fewer before [nextDate] is too
 * close (owner answer to #25), so [lastDay] is N + 1 days before it; with it
 * off, [lastDay] is the day before [nextDate]. Either way an occurrence never
 * moves onto or past its next repeat, so two never show at once.
 */
internal data class RepeatLimit(
    val nextDate: LocalDate,
    val lastDay: LocalDate,
    val cancelNear: Boolean,
)

/**
 * The [RepeatLimit] of [occurrence] of [task] under [settings], or null for a
 * task that does not repeat. The next occurrence is the first one after the
 * occurrence's date. The task's N follows [settings] unless the task overrides
 * it (owner answer to #13).
 */
internal fun repeatLimit(
    task: Task,
    occurrence: Occurrence,
    settings: UserSettings,
): RepeatLimit? {
    val next = nextOccurrenceAfter(task, occurrence.date)?.date ?: return null
    val days = task.cancelNearNextRepeatDays(settings)
    return RepeatLimit(next, next.minus((days ?: 0) + 1, DateTimeUnit.DAY), days != null)
}

/**
 * True if the series of [occurrence] has its next occurrence dated today or
 * earlier (AC-17, AC-19). A movable occurrence still waiting or due then is
 * cancelled instead of placed. A one-off task has no next occurrence.
 */
internal fun nextRepeatArrived(
    now: Now,
    task: Task,
    occurrence: Occurrence,
): Boolean {
    val next = nextOccurrenceAfter(task, occurrence.date)
    return next != null && next.date <= now.date
}
