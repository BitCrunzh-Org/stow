package app.stow.client.views

import app.stow.api.OccurrenceDto
import app.stow.api.OccurrenceOverridesDto
import app.stow.api.PlanSettingsDto
import app.stow.api.TaskDto
import app.stow.api.TodayDetailsDto
import app.stow.api.ViewSettingsDto
import app.stow.client.store.StoreFixtures
import app.stow.client.sync.ShownPlan
import app.stow.domain.Now
import app.stow.domain.OccurrenceStatus
import app.stow.domain.Priority
import app.stow.domain.TaskType
import app.stow.domain.TimeMode
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime

/**
 * Plans for the Today logic tests (T-12), built on [StoreFixtures]: the week
 * of Monday 14 December 2026; school Monday to Wednesday 08:00 to 14:00 with
 * 3 energy points and an hour's rest after, paused 21 December to 3 January;
 * waking 08:00 to 22:00; 8 energy points and 6 tasks a day; late marking 3
 * days back. Unless a test says otherwise, today is Tuesday 15 December.
 */
object TodayFixtures {
    val TODAY: LocalDate = StoreFixtures.TUESDAY

    /** Tuesday 15:00, after school and its rest. */
    val afternoon: Now = Now(TODAY, LocalTime(15, 0))

    /** A task open for the day, Normal priority, 2 energy points, 30 minutes. */
    fun openTask(
        id: String,
        title: String = id,
        priority: Priority = Priority.NORMAL,
        energy: Int = 2,
        anchored: Boolean = false,
    ): TaskDto =
        StoreFixtures.task("task-$id", title = title, date = TODAY).copy(
            priority = priority,
            energy = energy,
            anchored = anchored,
        )

    /** A task at a fixed [time] of day, 1 energy point. */
    @Suppress("LongParameterList") // one parameter per task field the tests vary
    fun fixedTask(
        id: String,
        time: LocalTime,
        title: String = id,
        anchored: Boolean = false,
        durationMinutes: Int = 30,
        autoMoveOff: Boolean = false,
    ): TaskDto =
        StoreFixtures.task("task-$id", title = title, date = TODAY).copy(
            type = TaskType.APPOINTMENT,
            timeMode = TimeMode.FIXED_TIME,
            time = time,
            energy = 1,
            durationMinutes = durationMinutes,
            anchored = anchored,
            autoMoveOff = autoMoveOff,
        )

    /**
     * The occurrence of [task] on [date] (today by default) with id
     * `occ-<task id without "task-">-<date>`, at the task's time.
     */
    fun occurrenceOf(
        task: TaskDto,
        date: LocalDate = TODAY,
        status: OccurrenceStatus = OccurrenceStatus.PLANNED,
        notMoved: Boolean = false,
        overrides: OccurrenceOverridesDto? = null,
    ): OccurrenceDto =
        StoreFixtures
            .occurrence(occurrenceId(task, date), task.id, date = date, status = status)
            .copy(time = task.time, notMoved = notMoved, overrides = overrides)

    fun occurrenceId(
        task: TaskDto,
        date: LocalDate = TODAY,
    ): String = "occ-${task.id.removePrefix("task-")}-$date"

    /** View settings with the Today view's Day load detail on (default off). */
    val dayLoadOn: ViewSettingsDto = ViewSettingsDto(today = TodayDetailsDto(dayLoad = true))

    /** The shown plan holding [tasks] and [occurrences], with no moves. */
    fun shown(
        tasks: List<TaskDto>,
        occurrences: List<OccurrenceDto>,
        settings: PlanSettingsDto? = StoreFixtures.settings(),
        viewSettings: ViewSettingsDto? = null,
    ): ShownPlan = ShownPlan(tasks, occurrences, emptyList(), settings, viewSettings)

    /** The shown plan with one occurrence today of each of [tasks]. */
    fun shownToday(
        vararg tasks: TaskDto,
        viewSettings: ViewSettingsDto? = null,
    ): ShownPlan = shown(tasks.toList(), tasks.map { occurrenceOf(it) }, viewSettings = viewSettings)

    /** Today's view of [plan] at [now], with [nowOccurrenceId] as the task Next shows. */
    fun todayOf(
        plan: ShownPlan,
        now: Now = afternoon,
        nowOccurrenceId: String? = null,
    ): Today = TodayModel.of(plan, now, nowOccurrenceId)

    /** The occurrence ids of [rows], in order. */
    fun ids(rows: List<TodayRow>): List<String> = rows.map { it.occurrenceId }
}
