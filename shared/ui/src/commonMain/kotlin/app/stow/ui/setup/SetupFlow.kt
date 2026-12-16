package app.stow.ui.setup

import app.stow.client.setup.SetupAnswers
import app.stow.domain.BusyBlock
import app.stow.domain.DayLimit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/** The *Tasks* example day limit setup starts with (AC-11). */
private const val PREFILLED_ENERGY = 8
private const val PREFILLED_TASKS = 6

/** The school-or-work hours setup starts with. */
private const val DEFAULT_START_HOUR = 8
private const val DEFAULT_END_HOUR = 15

/** The school-or-work block's prefilled energy and rest (the *Tasks* examples); both can be changed later. */
private const val SCHOOL_OR_WORK_ENERGY = 4
private const val SCHOOL_OR_WORK_REST_MINUTES = 60
private const val MAX_SCHOOL_OR_WORK_ENERGY = 6
private const val REST_STEP_MINUTES = 30
private const val REST_CHOICE_COUNT = 4

/** The prefilled answers of the school-or-work energy-and-rest step (AC-11, OQ-17). */
data class SchoolOrWorkDefaults(
    val energy: Int,
    val restAfter: Duration,
)

val SCHOOL_OR_WORK_DEFAULTS =
    SchoolOrWorkDefaults(energy = SCHOOL_OR_WORK_ENERGY, restAfter = SCHOOL_OR_WORK_REST_MINUTES.minutes)

/** The energy points school or work can cost (AC-11). */
val SCHOOL_OR_WORK_ENERGY_RANGE: IntRange = 1..MAX_SCHOOL_OR_WORK_ENERGY

/** The rest after school or work setup offers: none, 30, 60 or 90 minutes (AC-11). */
val SCHOOL_OR_WORK_REST_CHOICES: List<Duration> = List(REST_CHOICE_COUNT) { (it * REST_STEP_MINUTES).minutes }

/** Which setup screen is shown (AC-11). */
enum class SetupStep { DAY_LIMITS, SCHOOL_OR_WORK, SCHOOL_OR_WORK_ENERGY, DONE }

/** Why the school-or-work answer was not saved; each has its own plain Danish sentence. */
enum class SetupProblem { NO_DAYS, END_NOT_AFTER_START }

/** What the setup screens show (AC-11). */
data class SetupState(
    val step: SetupStep = SetupStep.DAY_LIMITS,
    val energy: Int = PREFILLED_ENERGY,
    val tasks: Int = PREFILLED_TASKS,
    val days: Set<DayOfWeek> = emptySet(),
    val start: LocalTime = LocalTime(DEFAULT_START_HOUR, 0),
    val end: LocalTime = LocalTime(DEFAULT_END_HOUR, 0),
    val problem: SetupProblem? = null,
    val busyEnergy: Int = SCHOOL_OR_WORK_DEFAULTS.energy,
    val restAfter: Duration = SCHOOL_OR_WORK_DEFAULTS.restAfter,
)

/**
 * The state holder behind the setup screens (plan 003 `setup`; AC-11),
 * wired as `SetupFlow(TimeZone.currentSystemDefault(), firstStart::finish)`.
 * Nothing is sent while the user answers; skipping or saving hands the
 * answers to [finish] once, which enqueues the one `UpdatePlanSettings`.
 */
class SetupFlow(
    private val phoneZone: TimeZone,
    private val finish: suspend (SetupAnswers, TimeZone) -> Unit,
) {
    private val mutableState = MutableStateFlow(SetupState())
    val state: StateFlow<SetupState> = mutableState.asStateFlow()

    private val lock = Mutex()
    private var finished = false

    /** The energy limit for every weekday; below 0 becomes 0. */
    fun setEnergy(energy: Int) = mutableState.update { it.copy(energy = energy.coerceAtLeast(0)) }

    /** The task limit for every weekday; below 0 becomes 0. */
    fun setTasks(tasks: Int) = mutableState.update { it.copy(tasks = tasks.coerceAtLeast(0)) }

    /** From the day limits to the school-or-work question. */
    fun next() =
        mutableState.update {
            if (it.step == SetupStep.DAY_LIMITS) it.copy(step = SetupStep.SCHOOL_OR_WORK) else it
        }

    /** Chooses [day] for school or work, or removes it when it was chosen. */
    fun toggleDay(day: DayOfWeek) =
        mutableState.update {
            val days = if (day in it.days) it.days - day else it.days + day
            it.copy(days = days, problem = null)
        }

    fun setHours(
        start: LocalTime,
        end: LocalTime,
    ) = mutableState.update { it.copy(start = start, end = end, problem = null) }

    /** Finishes without school or work busy time. */
    suspend fun skip() = finishWith(emptyList())

    /** How many energy points school or work costs; kept within [SCHOOL_OR_WORK_ENERGY_RANGE]. */
    fun setBusyEnergy(points: Int) =
        mutableState.update {
            it.copy(busyEnergy = points.coerceIn(SCHOOL_OR_WORK_ENERGY_RANGE))
        }

    /** The rest after school or work; anything not in [SCHOOL_OR_WORK_REST_CHOICES] is ignored. */
    fun setRestAfter(restAfter: Duration) =
        mutableState.update {
            if (restAfter in SCHOOL_OR_WORK_REST_CHOICES) it.copy(restAfter = restAfter) else it
        }

    /**
     * On the school-or-work step: checks days and hours and goes on to the energy-and-rest step.
     * On the energy-and-rest step: finishes with school or work as one busy block.
     */
    suspend fun save() {
        when (mutableState.value.step) {
            SetupStep.SCHOOL_OR_WORK -> mutableState.update { it.checkedSchoolOrWork() }
            SetupStep.SCHOOL_OR_WORK_ENERGY -> finishWith(listOf(mutableState.value.schoolOrWork()))
            SetupStep.DAY_LIMITS, SetupStep.DONE -> Unit
        }
    }

    private suspend fun finishWith(schoolOrWork: List<BusyBlock>) {
        lock.withLock {
            if (finished) return
            val current = mutableState.value
            finish(SetupAnswers(DayLimit(current.energy, current.tasks), schoolOrWork), phoneZone)
            finished = true
            mutableState.update { it.copy(step = SetupStep.DONE, problem = null) }
        }
    }
}

/** On to the energy-and-rest step when days and hours can be used, or the reason they cannot. */
private fun SetupState.checkedSchoolOrWork(): SetupState =
    when {
        days.isEmpty() -> copy(problem = SetupProblem.NO_DAYS)
        end <= start -> copy(problem = SetupProblem.END_NOT_AFTER_START)
        else -> copy(step = SetupStep.SCHOOL_OR_WORK_ENERGY, problem = null)
    }

/** School or work as one busy block with the chosen energy and rest after. */
private fun SetupState.schoolOrWork(): BusyBlock =
    BusyBlock(days = days, start = start, end = end, energy = busyEnergy, restAfter = restAfter)
