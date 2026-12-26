package app.stow.client.helper

import app.stow.api.AppViewDto
import app.stow.api.BusyBlockDto
import app.stow.api.PlanSettingsDto
import app.stow.api.ReminderSettingsDto
import app.stow.api.StowJson
import app.stow.api.ViewSettingsDto
import app.stow.api.helper.AlertSettingsDto
import app.stow.client.views.ViewPrefs
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/**
 * What the helper changes in the user's settings (slice 005 AC-33) or in their own [Alerts] (AC-37). Settings are
 * sent whole, so only the change itself is put onto the settings as they are when it is sent.
 */
sealed interface HelperSettingsChange {
    /** A change of the plan settings. */
    sealed interface OfPlan : HelperSettingsChange {
        /** The settings as they were when the helper began. */
        val opened: PlanSettingsDto

        /** The settings [now] with the change; the same when it is there already, null when what it changes is gone. */
        fun onto(now: PlanSettingsDto): PlanSettingsDto?
    }

    /** The day limits and waking hours of [chosen] that differ from those of [opened]. */
    data class Days(
        override val opened: PlanSettingsDto,
        val chosen: PlanSettingsDto,
    ) : OfPlan {
        override fun onto(now: PlanSettingsDto): PlanSettingsDto =
            now.copy(
                dayLimits =
                    now.dayLimits.mapValues { (day, limit) ->
                        val before = opened.dayLimits[day]
                        val after = chosen.dayLimits[day]
                        limit.copy(
                            energy = newest(before?.energy, after?.energy, limit.energy) ?: limit.energy,
                            tasks = newest(before?.tasks, after?.tasks, limit.tasks) ?: limit.tasks,
                        )
                    },
                wakingHours =
                    now.wakingHours.mapValues { (day, hours) ->
                        newest(opened.wakingHours[day], chosen.wakingHours[day], hours) ?: hours
                    },
            )
    }

    /** The busy time [original] becomes [block]. Without an [original] it is added, without a [block] removed. */
    data class Busy(
        override val opened: PlanSettingsDto,
        val original: BusyBlockDto?,
        val block: BusyBlockDto?,
    ) : OfPlan {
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

    /** The planner settings and times of day of [chosen] that differ from those of [opened]. */
    data class Planning(
        override val opened: PlanSettingsDto,
        val chosen: PlanSettingsDto,
    ) : OfPlan {
        override fun onto(now: PlanSettingsDto): PlanSettingsDto {
            fun <T> kept(of: PlanSettingsDto.() -> T): T = newest(opened.of(), chosen.of(), now.of())
            return now.copy(
                missedTasks = kept { missedTasks },
                gracePeriodMinutes = kept { gracePeriodMinutes },
                lookAheadDays = kept { lookAheadDays },
                autoMove = kept { autoMove },
                cancelNearNextRepeatDays = kept { cancelNearNextRepeatDays },
                askAfterMoves = kept { askAfterMoves },
                lateMarkingDays = kept { lateMarkingDays },
                timesOfDay =
                    now.timesOfDay.copy(
                        morning = kept { timesOfDay.morning },
                        afternoon = kept { timesOfDay.afternoon },
                        evening = kept { timesOfDay.evening },
                    ),
            )
        }
    }

    /** The view settings of [chosen] that differ from those of [opened], each detail of each view on its own. */
    data class Views(
        val opened: ViewSettingsDto,
        val chosen: ViewSettingsDto,
    ) : HelperSettingsChange {
        /** The settings [now] with the change. A view that one of the two has hidden is not the one to open on. */
        fun onto(now: ViewSettingsDto): ViewSettingsDto {
            val merged = merged(opened.toJson(), chosen.toJson(), now.toJson())
            val settings = StowJson.decodeFromJsonElement(ViewSettingsDto.serializer(), merged)
            val opensOnShown = settings.startView in ViewPrefs.visibleViews(settings)
            return if (opensOnShown) settings else settings.copy(startView = AppViewDto.NEXT)
        }

        private fun ViewSettingsDto.toJson() = StowJson.encodeToJsonElement(ViewSettingsDto.serializer(), this)

        /** The newest of each field by itself, so that one added later is kept apart too. */
        private fun merged(
            opened: JsonElement?,
            chosen: JsonElement?,
            now: JsonElement,
        ): JsonElement =
            if (opened is JsonObject && chosen is JsonObject && now is JsonObject) {
                JsonObject(now.mapValues { (name, value) -> merged(opened[name], chosen[name], value) })
            } else {
                newest(opened, chosen, now) ?: now
            }
    }

    /** The reminder settings and follow-up level of [chosen] that differ from those of [opened]. */
    data class Reminders(
        val opened: ReminderSettingsDto,
        val chosen: ReminderSettingsDto,
    ) : HelperSettingsChange {
        /** The settings [now] with the change. */
        fun onto(now: ReminderSettingsDto): ReminderSettingsDto {
            fun <T> kept(of: ReminderSettingsDto.() -> T): T = newest(opened.of(), chosen.of(), now.of())
            return now.copy(
                bundleTime = kept { bundleTime },
                gentleRepeats = kept { gentleRepeats },
                showTitles = kept { showTitles },
                sound = kept { sound },
                anchoredThroughFocus = kept { anchoredThroughFocus },
                followUp = kept { followUp },
                openTaskReminders = kept { openTaskReminders },
            )
        }
    }

    /** The helper's own alert settings of [chosen] that differ from those of [opened] (AC-37). */
    data class Alerts(
        val opened: AlertSettingsDto,
        val chosen: AlertSettingsDto,
    ) : HelperSettingsChange {
        /** The settings [now] with the change. */
        fun onto(now: AlertSettingsDto): AlertSettingsDto {
            fun <T> kept(of: AlertSettingsDto.() -> T): T = newest(opened.of(), chosen.of(), now.of())
            return now.copy(
                email = kept { email },
                browser = kept { browser },
                daily = kept { daily },
                quietStart = kept { quietStart },
                quietEnd = kept { quietEnd },
            )
        }
    }
}

/** The helper's [chosen] value if they changed it, else the user's own. */
private fun <T> newest(
    opened: T,
    chosen: T,
    now: T,
): T = if (chosen == opened) now else chosen
