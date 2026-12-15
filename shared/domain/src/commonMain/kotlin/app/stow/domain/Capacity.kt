package app.stow.domain

import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlin.time.Duration

/** How much one day can hold: [energy] points and [tasks] tasks (*Tasks*: Daily capacity). */
data class DayLimit(
    val energy: Int,
    val tasks: Int,
) {
    init {
        require(energy >= 0) { "An energy limit cannot be negative" }
        require(tasks >= 0) { "A task limit cannot be negative" }
    }
}

/** Day limits for each weekday, for example lower on work days. Every weekday must have an entry. */
data class DayLimits(
    val byDay: Map<DayOfWeek, DayLimit>,
) {
    init {
        require(byDay.keys.containsAll(DayOfWeek.entries)) { "Day limits need an entry for every weekday" }
    }

    fun on(day: DayOfWeek): DayLimit = byDay.getValue(day)

    companion object {
        /** The same limits on every weekday. */
        fun everyDay(limit: DayLimit): DayLimits = DayLimits(DayOfWeek.entries.associateWith { limit })
    }
}

/** Waking hours for each weekday. Every weekday must have an entry. */
data class WakingHours(
    val byDay: Map<DayOfWeek, TimeRange>,
) {
    init {
        require(byDay.keys.containsAll(DayOfWeek.entries)) { "Waking hours need an entry for every weekday" }
    }

    fun on(day: DayOfWeek): TimeRange = byDay.getValue(day)

    companion object {
        /** The same hours on every weekday. */
        fun everyDay(hours: TimeRange): WakingHours = WakingHours(DayOfWeek.entries.associateWith { hours })
    }
}

/**
 * Recurring busy time such as school or work (*Tasks*: Busy time). It takes
 * place on [days] from [start] to [end], costs [energy] points (but is not a
 * task), and needs [restAfter] before the next task. While a date is inside one
 * of the [pauses] (both ends included), the block does not take place.
 * An optional [title] names it; when [private] is set, the title is private
 * content that a helper never sees (spec 003 AC-50, design §8 rule 2).
 */
data class BusyBlock(
    val days: Set<DayOfWeek>,
    val start: LocalTime,
    val end: LocalTime,
    val energy: Int,
    val restAfter: Duration = Duration.ZERO,
    val pauses: List<ClosedRange<LocalDate>> = emptyList(),
    val title: String? = null,
    val private: Boolean = false,
) {
    init {
        require(days.isNotEmpty()) { "Busy time needs at least one weekday" }
        require(start < end) { "Busy time must end after it starts" }
        require(energy >= 0) { "Busy time energy cannot be negative" }
        require(!restAfter.isNegative()) { "Rest after cannot be negative" }
    }

    /** True if the block takes place on [date]: on one of its weekdays and not paused. */
    fun isOn(date: LocalDate): Boolean = date.dayOfWeek in days && pauses.none { date in it }
}

/**
 * What a helper may see of [busyBlock] (spec 003 AC-50, design §8 rule 2): a
 * private block without its title, so the helper sees only that the time is
 * busy; a block that is not private is unchanged. Phase 6's helper serializer
 * must use this.
 */
fun forHelper(busyBlock: BusyBlock): BusyBlock = if (busyBlock.private) busyBlock.copy(title = null) else busyBlock
