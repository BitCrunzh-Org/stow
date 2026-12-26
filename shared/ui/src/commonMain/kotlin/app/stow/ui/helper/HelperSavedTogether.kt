package app.stow.ui.helper

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.stow.api.DayLimitDto
import app.stow.api.PlanSettingsDto
import app.stow.api.TimeRangeDto
import app.stow.client.helper.HelperPlanState
import app.stow.client.helper.HelperSettingsChange
import app.stow.domain.MissedTasks
import app.stow.domain.PreferredTime
import app.stow.ui.settings.DaysActions
import app.stow.ui.settings.PlanningActions
import app.stow.ui.settings.withAskAfterMoves
import app.stow.ui.settings.withCancelNearNextRepeat
import app.stow.ui.settings.withGracePeriod
import app.stow.ui.settings.withLateMarkingDays
import app.stow.ui.settings.withLookAheadDays
import app.stow.ui.settings.withTimeOfDay
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalTime
import org.jetbrains.compose.resources.StringResource
import kotlin.time.Instant

/**
 * Plan settings that are chosen first and then saved all at once, as each save plans the user's tasks anew.
 * [changeOf] is the change from the settings as they were to those chosen. A range that would end before it starts is
 * not taken, and [problemAt] is then where: a [K].
 */
@Stable
internal abstract class SavedTogether<K : Any>(
    private val page: PageNow,
    private val sender: SheetSender,
    private val onLate: (StringResource) -> Unit,
    private val changeOf: (opened: PlanSettingsDto, chosen: PlanSettingsDto) -> HelperSettingsChange.OfPlan,
) {
    private var change by mutableStateOf<HelperSettingsChange.OfPlan?>(null)

    /** When the plan on the page is from as [change] is saved; the next one has it, or what the user chose since. */
    private var savedAt by mutableStateOf<Instant?>(null)
    val isSaved: Boolean get() = savedAt != null

    var problemAt by mutableStateOf<K?>(null)
        private set
    val problem: StringResource? get() = sender.problem

    /** The user's [settings] in [shown] with what the helper has chosen. */
    fun onto(
        settings: PlanSettingsDto,
        shown: HelperPlanState.Shown,
    ): PlanSettingsDto = change?.takeIf { savedAt == null || savedAt == shown.fetchedAt }?.onto(settings) ?: settings

    /** Begins from the settings as they are now, so what the user has changed since is not taken for the helper's. */
    protected fun edit(choose: (PlanSettingsDto) -> PlanSettingsDto) {
        val shown = page.shown()
        val now = shown?.plan?.planSettings ?: return
        change = changeOf(now, choose(onto(now, shown)))
        savedAt = null
        problemAt = null
        sender.problem = null
    }

    /** As [edit], with the hours from [start] to [end] of [at]. */
    protected fun editHours(
        at: K,
        start: LocalTime,
        end: LocalTime,
        choose: (PlanSettingsDto, TimeRangeDto) -> PlanSettingsDto,
    ) {
        if (end <= start) problemAt = at else edit { choose(it, TimeRangeDto(start, end)) }
    }

    fun save() {
        val sent = change?.takeIf { savedAt == null && it.onto(it.opened) != it.opened } ?: return
        problemAt = null
        sender.send({ page.sendSettings(sent) }, { it.words(isAlone = true) }, onLate) {
            // Not when something else has been chosen since.
            if (change === sent) savedAt = page.shown()?.fetchedAt
        }
    }

    fun forget() {
        sender.startOver()
        change = null
        savedAt = null
        problemAt = null
    }
}

/** Day limits and waking hours. */
@Stable
internal class HelperDays(
    page: PageNow,
    sender: SheetSender,
    onLate: (StringResource) -> Unit,
) : SavedTogether<DayOfWeek>(page, sender, onLate, HelperSettingsChange::Days),
    DaysActions {
    override fun dayLimit(
        day: DayOfWeek,
        energy: Int,
        tasks: Int,
    ) = edit {
        it.copy(dayLimits = it.dayLimits + (day to DayLimitDto(energy.coerceAtLeast(0), tasks.coerceAtLeast(0))))
    }

    override fun wakingHours(
        day: DayOfWeek,
        start: LocalTime,
        end: LocalTime,
    ) = editHours(day, start, end) { settings, hours ->
        settings.copy(wakingHours = settings.wakingHours + (day to hours))
    }
}

/** The planner settings and the times of day. */
@Stable
internal class HelperPlanning(
    page: PageNow,
    sender: SheetSender,
    onLate: (StringResource) -> Unit,
) : SavedTogether<PreferredTime>(page, sender, onLate, HelperSettingsChange::Planning),
    PlanningActions {
    override fun missedTasks(choice: MissedTasks) = edit { it.copy(missedTasks = choice) }

    override fun gracePeriod(minutes: Int) = edit { it.withGracePeriod(minutes) }

    override fun lookAheadDays(days: Int) = edit { it.withLookAheadDays(days) }

    override fun autoMove(on: Boolean) = edit { it.copy(autoMove = on) }

    override fun cancelNearNextRepeat(days: Int?) = edit { it.withCancelNearNextRepeat(days) }

    override fun askAfterMoves(moves: Int) = edit { it.withAskAfterMoves(moves) }

    override fun lateMarkingDays(days: Int) = edit { it.withLateMarkingDays(days) }

    override fun timeOfDay(
        part: PreferredTime,
        start: LocalTime,
        end: LocalTime,
    ) = editHours(part, start, end) { settings, hours -> settings.withTimeOfDay(part, hours) }
}
