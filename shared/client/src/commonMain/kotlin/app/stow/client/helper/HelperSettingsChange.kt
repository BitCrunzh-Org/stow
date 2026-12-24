package app.stow.client.helper

import app.stow.api.BusyBlockDto
import app.stow.api.PlanSettingsDto

/**
 * What the helper changes in the user's capacity, waking hours and busy time (slice 005 AC-33). Settings are sent
 * whole, so only the change itself is put onto the user's settings as they are when it is sent.
 */
sealed interface HelperSettingsChange {
    /** The settings as they were when the helper began. */
    val opened: PlanSettingsDto

    /** The settings [now] with the change; the same when it is there already, null when what it changes is gone. */
    fun onto(now: PlanSettingsDto): PlanSettingsDto?

    /** The day limits and waking hours of [chosen] that differ from those of [opened]. */
    data class Days(
        override val opened: PlanSettingsDto,
        val chosen: PlanSettingsDto,
    ) : HelperSettingsChange {
        override fun onto(now: PlanSettingsDto): PlanSettingsDto =
            now.copy(
                dayLimits =
                    now.dayLimits.mapValues { (day, limit) ->
                        val before = opened.dayLimits[day]
                        val after = chosen.dayLimits[day]
                        limit.copy(
                            energy = newest(before?.energy, after?.energy, limit.energy),
                            tasks = newest(before?.tasks, after?.tasks, limit.tasks),
                        )
                    },
                wakingHours =
                    now.wakingHours.mapValues { (day, hours) ->
                        newest(opened.wakingHours[day], chosen.wakingHours[day], hours)
                    },
            )

        /** The helper's [chosen] value if they changed it, else the user's own. */
        private fun <T : Any> newest(
            opened: T?,
            chosen: T?,
            now: T,
        ): T = if (chosen == null || chosen == opened) now else chosen
    }

    /** The busy time [original] becomes [block]. Without an [original] it is added, without a [block] removed. */
    data class Busy(
        override val opened: PlanSettingsDto,
        val original: BusyBlockDto?,
        val block: BusyBlockDto?,
    ) : HelperSettingsChange {
        override fun onto(now: PlanSettingsDto): PlanSettingsDto? {
            val place = now.busy.indexOf(original)
            return when {
                hasArrived(now) -> now
                original == null -> now.copy(busy = now.busy + listOfNotNull(block))
                place < 0 -> null
                block == null -> now.copy(busy = now.busy.filterIndexed { index, _ -> index != place })
                else -> now.copy(busy = now.busy.mapIndexed { index, old -> if (index == place) block else old })
            }
        }

        /** Busy blocks have no id: [block] is there once more than before, or the removed one once less. */
        private fun hasArrived(now: PlanSettingsDto): Boolean =
            if (block == null) {
                now.busy.count { it == original } < opened.busy.count { it == original }
            } else {
                now.busy.count { it == block } > opened.busy.count { it == block }
            }
    }
}
