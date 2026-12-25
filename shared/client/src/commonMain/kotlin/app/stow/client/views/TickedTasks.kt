// The tasks ticked on their cards, and taking a mark as done back (spec 003 AC-39a): pure, time passed in.
@file:Suppress("ktlint:standard:filename")

package app.stow.client.views

import app.stow.api.OccurrenceDto
import app.stow.client.sync.ShownPlan
import app.stow.client.sync.isTooLateToUnmark
import app.stow.domain.Now
import app.stow.domain.OccurrenceStatus

/** The late-marking limit before there are plan settings (Tasks "Task status and repetition" rule 4). */
internal const val DEFAULT_LATE_MARKING_DAYS = 7

/**
 * This plan with the occurrences [ticked] as they were before they were marked done, for what stays in its place on
 * the page while its tick can be taken back. One of them that is not Done is as it is in the plan.
 */
fun ShownPlan.beforeTicks(ticked: Set<String>): ShownPlan =
    if (ticked.isEmpty()) this else copy(occurrences = occurrences.map { if (it.id in ticked) it.beforeTick() else it })

private fun OccurrenceDto.beforeTick(): OccurrenceDto =
    if (status == OccurrenceStatus.DONE) {
        copy(status = beforeDone?.status ?: OccurrenceStatus.PLANNED, waitingSince = beforeDone?.waitingSince)
    } else {
        this
    }

/** Whether occurrence [occurrenceId] is Done and `UnmarkDone` can still be sent for it at [now]. */
fun ShownPlan.canUntick(
    occurrenceId: String,
    now: Now,
): Boolean {
    val occurrence = occurrences.firstOrNull { it.id == occurrenceId && it.status == OccurrenceStatus.DONE }
    val days = settings?.lateMarkingDays ?: DEFAULT_LATE_MARKING_DAYS
    return occurrence != null && !occurrence.isTooLateToUnmark(now, days)
}
