package app.stow.server.helper

import app.stow.api.BusyBlockDto
import app.stow.api.PlanSettingsDto
import app.stow.api.ReminderSettingsDto
import app.stow.api.ViewSettingsDto
import app.stow.api.helper.HelperActivityKind
import app.stow.domain.helper.HelperAction
import app.stow.server.store.PlanSettingsRows
import app.stow.server.store.ReminderSettingsRows
import app.stow.server.store.ViewSettingsRows

/**
 * What the settings a helper sent mean for the [stored] ones (spec 005 AC-33):
 * the time zone and the private busy blocks stay as they are. Null when a sent
 * block is marked private, which no helper can do.
 */
internal fun PlanSettingsDto.sentByHelper(stored: PlanSettingsDto?): PlanSettingsDto? =
    when {
        busy.any { it.private } -> null
        stored == null -> this
        else -> copy(timeZone = stored.timeZone, busy = withPrivate(busy, stored.busy))
    }

/**
 * The busy time [sent] by a helper with the private blocks of [stored] put
 * back in their places; [stored] itself when no shared block changes.
 *
 * A sent block that equals a stored shared one is that one. Of the rest, one
 * for each stored private block that is the same but for its title is taken as
 * that one and left out. So a block the user has just made private is not
 * shared again by an older page, and as the sent title never matters, a helper
 * cannot find out a private title by guessing.
 */
private fun withPrivate(
    sent: List<BusyBlockDto>,
    stored: List<BusyBlockDto>,
): List<BusyBlockDto> {
    val shared = stored.filterNot { it.private }
    val sharedLeft = shared.map { it.daysInOrder() }.toMutableList()
    val privateLeft = stored.filter { it.private }.map { it.untitled() }.toMutableList()
    val rest = sent.filterNot { sharedLeft.remove(it.daysInOrder()) }
    val taken = rest.filter { privateLeft.remove(it.untitled()) }.toMutableList()
    if (sharedLeft.isEmpty() && rest.size == taken.size) return stored
    // Equal blocks are alike, so it does not matter which of them is left out here.
    val result = sent.filterNot { taken.remove(it) }.toMutableList()
    stored.forEachIndexed { index, block -> if (block.private) result.add(minOf(index, result.size), block) }
    return result
}

private fun BusyBlockDto.daysInOrder(): BusyBlockDto = copy(days = days.distinct().sorted())

private fun BusyBlockDto.untitled(): BusyBlockDto = daysInOrder().copy(title = null, private = false)

/** The kinds of plan settings in which these differ from the [stored] ones. */
private fun PlanSettingsDto.changesFrom(stored: PlanSettingsDto): List<HelperActivityKind> {
    val others = copy(dayLimits = stored.dayLimits, wakingHours = stored.wakingHours, busy = stored.busy)
    return listOfNotNull(
        HelperActivityKind.CAPACITY_CHANGED.takeIf { dayLimits != stored.dayLimits },
        HelperActivityKind.WAKING_HOURS_CHANGED.takeIf { wakingHours != stored.wakingHours },
        HelperActivityKind.BUSY_TIME_CHANGED.takeIf { busy != stored.busy },
        HelperActivityKind.PLAN_SETTINGS_CHANGED.takeIf { others != stored },
    )
}

/** What storing these settings instead of the [stored] ones asks for; nothing when they are the same. */
internal fun PlanSettingsDto.rulesFrom(stored: PlanSettingsDto): Set<HelperAction> =
    changesFrom(stored)
        .map {
            if (it == HelperActivityKind.PLAN_SETTINGS_CHANGED) {
                HelperAction.CHANGE_OTHER_PLAN_SETTINGS
            } else {
                HelperAction.CHANGE_CAPACITY_HOURS_OR_BUSY_TIME
            }
        }.toSet()

/** The part of [HelperActivityWatch] about settings: one entry for each kind that changes. */
internal class HelperSettingsWatch(
    private val userId: Long,
) {
    fun plan(settings: PlanSettingsDto): Outcome {
        val stored = PlanSettingsRows.get(userId)
        return changed(stored?.let(settings::changesFrom).orEmpty())
    }

    fun view(settings: ViewSettingsDto): Outcome {
        val same = settings == ViewSettingsRows.get(userId)
        return changed(listOfNotNull(HelperActivityKind.VIEW_SETTINGS_CHANGED.takeUnless { same }))
    }

    fun reminders(settings: ReminderSettingsDto): Outcome {
        val same = settings == ReminderSettingsRows.get(userId)
        return changed(listOfNotNull(HelperActivityKind.REMINDER_SETTINGS_CHANGED.takeUnless { same }))
    }

    private fun changed(kinds: List<HelperActivityKind>): Outcome = { kinds.map { HelperDid(it) } }
}
