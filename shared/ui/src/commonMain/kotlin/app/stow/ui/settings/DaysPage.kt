package app.stow.ui.settings

import androidx.compose.runtime.Composable
import app.stow.api.PlanSettingsDto
import app.stow.ui.resources.Res
import app.stow.ui.resources.settings_energy_less
import app.stow.ui.resources.settings_energy_more
import app.stow.ui.resources.settings_tasks_less
import app.stow.ui.resources.settings_tasks_more
import app.stow.ui.resources.settings_waking_end
import app.stow.ui.resources.settings_waking_start
import app.stow.ui.resources.setup_energy
import app.stow.ui.resources.setup_tasks
import app.stow.ui.text.dayName
import kotlinx.datetime.DayOfWeek
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/** Day limits and waking hours per weekday (AC-41); each button reports the whole new value. */
@Composable
internal fun DaysPage(
    settings: PlanSettingsDto,
    problem: PlanSettingsProblem?,
    actions: DaysActions,
) = PlanPage(problem) {
    DayOfWeek.entries.forEach { day ->
        Heading(day.dayName())
        DaySettings(settings, day, actions)
    }
}

/** The limits and waking hours of one [day], without its name. */
@Composable
internal fun DaySettings(
    settings: PlanSettingsDto,
    day: DayOfWeek,
    actions: DaysActions,
) {
    DayLimit(settings, day, actions)
    WakingHours(settings, day, actions)
}

@Composable
private fun DayLimit(
    settings: PlanSettingsDto,
    day: DayOfWeek,
    actions: DaysActions,
) {
    val limit = settings.dayLimits[day] ?: return
    val name = stringResource(day.dayName())
    val energy = limit.energy
    val tasks = limit.tasks
    Stepper(
        value = stringResource(Res.string.setup_energy, energy),
        tag = SettingsTags.energy(day),
        less = Step(stringResource(Res.string.settings_energy_less, name)) { actions.dayLimit(day, energy - 1, tasks) },
        more = Step(stringResource(Res.string.settings_energy_more, name)) { actions.dayLimit(day, energy + 1, tasks) },
    )
    Stepper(
        value = pluralStringResource(Res.plurals.setup_tasks, tasks, tasks),
        tag = SettingsTags.tasks(day),
        less = Step(stringResource(Res.string.settings_tasks_less, name)) { actions.dayLimit(day, energy, tasks - 1) },
        more = Step(stringResource(Res.string.settings_tasks_more, name)) { actions.dayLimit(day, energy, tasks + 1) },
    )
}

@Composable
private fun WakingHours(
    settings: PlanSettingsDto,
    day: DayOfWeek,
    actions: DaysActions,
) {
    val hours = settings.wakingHours[day] ?: return
    val look =
        RangeLook(
            Res.string.settings_waking_start,
            Res.string.settings_waking_end,
            SettingsTags.wakingStart(day),
            SettingsTags.wakingEnd(day),
        )
    RangeSteppers(hours.start, hours.end, stringResource(day.dayName()), look) { start, end ->
        actions.wakingHours(day, start, end)
    }
}
