package app.stow.ui.setup

import app.stow.client.setup.SetupAnswers
import app.stow.domain.BusyBlock
import app.stow.domain.DayLimit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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

/** The school-or-work block's energy and rest (the *Tasks* examples); both can be changed later in settings. */
private const val SCHOOL_OR_WORK_ENERGY = 4
private const val SCHOOL_OR_WORK_REST_MINUTES = 60

/** The energy and rest after of the busy block setup makes; setup asks only days and hours. */
data class SchoolOrWorkDefaults(
    val energy: Int,
    val restAfter: Duration,
)

val SCHOOL_OR_WORK_DEFAULTS =
    SchoolOrWorkDefaults(energy = SCHOOL_OR_WORK_ENERGY, restAfter = SCHOOL_OR_WORK_REST_MINUTES.minutes)

/** Which setup screen is shown (AC-11). */
enum class SetupStep { DAY_LIMITS, SCHOOL_OR_WORK, DONE }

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
    fun setEnergy(energy: Int) = update { it.copy(energy = energy.coerceAtLeast(0)) }

    /** The task limit for every weekday; below 0 becomes 0. */
    fun setTasks(tasks: Int) = update { it.copy(tasks = tasks.coerceAtLeast(0)) }

    /** From the day limits to the school-or-work question. */
    fun next() =
        update {
            if (it.step == SetupStep.DAY_LIMITS) it.copy(step = SetupStep.SCHOOL_OR_WORK) else it
        }

    /** Chooses [day] for school or work, or removes it when it was chosen. */
    fun toggleDay(day: DayOfWeek) =
        update {
            val days = if (day in it.days) it.days - day else it.days + day
            it.copy(days = days, problem = null)
        }

    fun setHours(
        start: LocalTime,
        end: LocalTime,
    ) = update { it.copy(start = start, end = end, problem = null) }

    /** Finishes without school or work busy time. */
    suspend fun skip() = finishWith(emptyList())

    /** Finishes with school or work as one busy block, when it has days and ends after it starts. */
    suspend fun save() {
        val current = mutableState.value
        val problem =
            when {
                current.days.isEmpty() -> SetupProblem.NO_DAYS
                current.end <= current.start -> SetupProblem.END_NOT_AFTER_START
                else -> null
            }
        if (problem != null) {
            if (!finished) update { it.copy(problem = problem) }
            return
        }
        val block =
            BusyBlock(
                days = current.days,
                start = current.start,
                end = current.end,
                energy = SCHOOL_OR_WORK_DEFAULTS.energy,
                restAfter = SCHOOL_OR_WORK_DEFAULTS.restAfter,
            )
        finishWith(listOf(block))
    }

    private suspend fun finishWith(schoolOrWork: List<BusyBlock>) {
        lock.withLock {
            if (finished) return
            val current = mutableState.value
            finish(SetupAnswers(DayLimit(current.energy, current.tasks), schoolOrWork), phoneZone)
            finished = true
            update { it.copy(step = SetupStep.DONE, problem = null) }
        }
    }

    private fun update(change: (SetupState) -> SetupState) {
        mutableState.value = change(mutableState.value)
    }
}
