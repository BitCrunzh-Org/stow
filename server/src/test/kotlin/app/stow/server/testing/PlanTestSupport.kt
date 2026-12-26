package app.stow.server.testing

import app.stow.api.Action
import app.stow.api.BusyBlockDto
import app.stow.api.CancelNearNextRepeatDto
import app.stow.api.DayLimitDto
import app.stow.api.MoveDto
import app.stow.api.OccurrenceDto
import app.stow.api.PauseDto
import app.stow.api.PlanSettingsDto
import app.stow.api.RepeatRuleDto
import app.stow.api.TaskDto
import app.stow.api.TimeRangeDto
import app.stow.api.TimesOfDayDto
import app.stow.api.toBusyBlocks
import app.stow.api.toDayLimits
import app.stow.api.toDomain
import app.stow.api.toUserSettings
import app.stow.domain.IfNotDone
import app.stow.domain.MissedTasks
import app.stow.domain.Now
import app.stow.domain.PreferredTime
import app.stow.domain.Priority
import app.stow.domain.TaskType
import app.stow.domain.TimeMode
import app.stow.domain.TimesOfDay
import app.stow.planner.PlanInput
import app.stow.server.store.PlanStore
import app.stow.server.testing.ActionTestSupport.postActions
import app.stow.server.testing.ActionTestSupport.results
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldContainExactly
import io.ktor.server.testing.ApplicationTestBuilder
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.plus
import kotlinx.datetime.toJavaLocalDate
import kotlinx.datetime.toJavaLocalTime
import kotlinx.datetime.toKotlinLocalDate
import kotlinx.datetime.toKotlinLocalTime
import org.jetbrains.exposed.v1.jdbc.Database
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.fail

/**
 * Test fixture for T-7 (AC-15 plan actions, AC-17 re-planning after each
 * batch, AC-18 the Anchored guard).
 *
 * Scenarios are told in the user's own time: "day D" is Tuesday 15 December
 * 2026 in Copenhagen (UTC+1 in December), with waking hours 08:00 to 22:00.
 *
 * The read side the implementer provides (contract):
 * `app.stow.server.store.PlanStore(database: org.jetbrains.exposed.v1.jdbc.Database)` with
 * - `fun occurrences(accountId: Long): List<OccurrenceDto>`: every stored
 *   occurrence of the account, in any order;
 * - `fun moves(accountId: Long): List<MoveDto>`: every stored move of the
 *   account, oldest first (in the order they were made);
 * - `fun signals(accountId: Long): List<SignalDto>`: every stored signal of
 *   the account, oldest first;
 * - `fun settings(accountId: Long): PlanSettingsDto?`: the account's plan
 *   settings as last stored by `UpdatePlanSettings`.
 * Each read runs in its own transaction and only sees that account's rows.
 */
object PlanTestSupport {
    const val ZONE = "Europe/Copenhagen"

    /** Day D: Tuesday 15 December 2026. */
    val D: LocalDate = LocalDate(2026, 12, 15)

    private val database: Database by lazy { Database.connect(TestDatabase.dataSource()) }

    /** The plan store the implementer provides (see the contract above). */
    val plans: PlanStore by lazy { PlanStore(database) }

    private val tickIds = AtomicInteger()

    /** The day [offset] days after day D. */
    fun day(offset: Int): LocalDate = D.plus(offset, DateTimeUnit.DAY)

    fun time(
        hour: Int,
        minute: Int = 0,
    ): LocalTime = LocalTime(hour, minute)

    /** The instant at which it is [time] on [date] in [zone]. */
    fun at(
        date: LocalDate,
        time: LocalTime,
        zone: String = ZONE,
    ): java.time.Instant =
        java.time.LocalDateTime
            .of(date.toJavaLocalDate(), time.toJavaLocalTime())
            .atZone(ZoneId.of(zone))
            .toInstant()

    /** [instant] as the `kotlin.time.Instant` the API uses. */
    fun kotlinInstant(instant: java.time.Instant): kotlin.time.Instant =
        kotlin.time.Instant.fromEpochSeconds(instant.epochSecond, instant.nano)

    /**
     * Waking hours 08:00 to 22:00, default times of day, late marking 7 days. Missed tasks are re-planned the same
     * day, 30 minutes after they should have been finished: an hour after the time of a [planTask], which takes 30.
     */
    fun settings(
        timeZone: String = ZONE,
        energyPerDay: Int = 20,
        tasksPerDay: Int = 10,
        lookAheadDays: Int = 14,
        busy: List<BusyBlockDto> = emptyList(),
    ): PlanSettingsDto {
        val defaults = TimesOfDay.DEFAULT
        return PlanSettingsDto(
            timeZone = timeZone,
            gracePeriodMinutes = 30,
            wakingHours = DayOfWeek.entries.associateWith { TimeRangeDto(time(8), time(22)) },
            lookAheadDays = lookAheadDays,
            autoMove = true,
            cancelNearNextRepeatDays = 2,
            askAfterMoves = 3,
            lateMarkingDays = 7,
            timesOfDay =
                TimesOfDayDto(
                    morning = TimeRangeDto(defaults.morning.start, defaults.morning.end),
                    afternoon = TimeRangeDto(defaults.afternoon.start, defaults.afternoon.end),
                    evening = TimeRangeDto(defaults.evening.start, defaults.evening.end),
                ),
            dayLimits = DayOfWeek.entries.associateWith { DayLimitDto(energy = energyPerDay, tasks = tasksPerDay) },
            busy = busy,
            missedTasks = MissedTasks.SAME_DAY,
        )
    }

    /**
     * Busy time every day from 06:00 to 07:00 that uses the whole energy of
     * [energyPerDay], so no task fits on any day, except on the [freeDays]
     * where it is paused.
     */
    fun busyAllDayEnergy(
        energyPerDay: Int,
        vararg freeDays: LocalDate,
    ): List<BusyBlockDto> =
        listOf(
            BusyBlockDto(
                days = DayOfWeek.entries,
                start = time(6),
                end = time(7),
                energy = energyPerDay,
                restAfterMinutes = 0,
                pauses = freeDays.map { PauseDto(it, it) },
            ),
        )

    /**
     * A task of type Other. With a [time] it is fixed-time and prefers the part of
     * the day that time falls in; without one it is open for the day and prefers any time.
     */
    @Suppress("LongParameterList")
    fun planTask(
        id: String,
        date: LocalDate = D,
        time: LocalTime? = null,
        anchored: Boolean = false,
        repeat: RepeatRuleDto = RepeatRuleDto.None,
        doneBy: LocalDate? = null,
        priority: Priority = Priority.NORMAL,
        energy: Int = 1,
        title: String = "Task $id",
        note: String? = null,
    ): TaskDto =
        TaskDto(
            id = id,
            title = title,
            date = date,
            type = TaskType.OTHER,
            timeMode = if (time == null) TimeMode.OPEN_FOR_DAY else TimeMode.FIXED_TIME,
            time = time,
            preferredTime = time?.let(TimesOfDay.DEFAULT::nearest) ?: PreferredTime.ANY,
            durationMinutes = 30,
            anchored = anchored,
            priority = priority,
            energy = energy,
            restAfterMinutes = 0,
            repeat = repeat,
            cancelNearNextRepeat = CancelNearNextRepeatDto.FollowUser,
            doneBy = doneBy,
            autoMoveOff = false,
            alertHelperAfterMinutes = null,
            ifNotDone = IfNotDone.NOTHING,
            private = false,
            note = note,
        )

    /** The stored occurrence of [taskId] the repeat rule gave [repeatDate]; fails if there is none. */
    fun occurrence(
        accountId: Long,
        taskId: String,
        repeatDate: LocalDate,
    ): OccurrenceDto =
        plans.occurrences(accountId).singleOrNull { it.taskId == taskId && it.repeatDate == repeatDate }
            ?: fail("No single stored occurrence of $taskId for $repeatDate")

    fun occurrencesOf(
        accountId: Long,
        taskId: String,
    ): List<OccurrenceDto> = plans.occurrences(accountId).filter { it.taskId == taskId }.sortedBy { it.repeatDate }

    fun movesOf(
        accountId: Long,
        taskId: String,
    ): List<MoveDto> = plans.moves(accountId).filter { it.taskId == taskId }

    /** [move] with id 0, to compare moves without knowing the ids the database gave them. */
    fun withoutId(move: MoveDto): MoveDto = move.copy(id = 0)

    /**
     * Sends an accepted action that changes nothing else (the same [settings]
     * again), so the server runs the planner at the clock's "now" (AC-17).
     */
    suspend fun ApplicationTestBuilder.tick(
        token: String,
        settings: PlanSettingsDto,
    ) {
        val id = "tick-${tickIds.incrementAndGet()}"
        withClue("tick") {
            postActions(token, Action.UpdatePlanSettings(id, settings)).results() shouldContainExactly
                listOf(ActionTestSupport.applied(id))
        }
    }

    /**
     * The planner's input for the account's stored plan at [now], as the
     * server builds it (AC-17): every stored occurrence (sorted by task and
     * repeat date) and their tasks, with the stored settings and "now" in the
     * user's time zone. Used to take expected outcomes from the shared planner.
     */
    fun plannerInput(
        accountId: Long,
        now: java.time.Instant,
    ): PlanInput {
        val stored = plans.settings(accountId) ?: fail("No plan settings stored")
        val occurrences = plans.occurrences(accountId).sortedWith(compareBy({ it.taskId }, { it.repeatDate }))
        val tasks =
            occurrences.map { it.taskId }.distinct().map { id ->
                (ActionTestSupport.tasks.get(accountId, id) ?: fail("No task $id")).toDomain()
            }
        val local = now.atZone(ZoneId.of(stored.timeZone)).toLocalDateTime()
        val userSettings = stored.toUserSettings()
        return PlanInput(
            now = Now(local.toLocalDate().toKotlinLocalDate(), local.toLocalTime().toKotlinLocalTime()),
            tasks = tasks,
            occurrences = occurrences.map { it.toDomain() },
            limits = stored.toDayLimits(),
            waking = userSettings.wakingHours,
            busy = stored.toBusyBlocks(),
            settings = userSettings,
        )
    }
}
