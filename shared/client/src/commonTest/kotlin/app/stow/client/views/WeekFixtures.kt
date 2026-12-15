package app.stow.client.views

import app.stow.api.ActorDto
import app.stow.api.MoveDto
import app.stow.api.MoveReasonDto
import app.stow.api.MoveTargetDto
import app.stow.api.OccurrenceDto
import app.stow.api.TaskDto
import app.stow.api.ViewSettingsDto
import app.stow.client.store.StoreFixtures
import app.stow.client.sync.ShownPlan
import app.stow.client.views.TodayFixtures.TODAY
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/**
 * Plans for the Week, lists and moves tests (T-13), on top of [TodayFixtures]:
 * today is Tuesday 15 December 2026 at 15:00, school Monday to Wednesday with
 * 3 energy points (paused from Monday 21 December), 8 energy points and 6
 * tasks a day. The week shown is Tuesday 15 to Monday 21 December.
 */
object WeekFixtures {
    val WEDNESDAY: LocalDate = day(1)
    val THURSDAY: LocalDate = day(2)
    val FRIDAY: LocalDate = day(3)
    val SATURDAY: LocalDate = day(4)
    val YESTERDAY: LocalDate = TODAY.minus(1, DateTimeUnit.DAY)

    /** Today plus [days]. */
    fun day(days: Int): LocalDate = TODAY.plus(days, DateTimeUnit.DAY)

    /** Today minus [days]. */
    fun daysAgo(days: Int): LocalDate = TODAY.minus(days, DateTimeUnit.DAY)

    /** The shown plan holding [tasks], [occurrences] and [moves]. */
    fun plan(
        tasks: List<TaskDto>,
        occurrences: List<OccurrenceDto> = emptyList(),
        moves: List<MoveDto> = emptyList(),
        viewSettings: ViewSettingsDto? = null,
        withSettings: Boolean = true,
    ): ShownPlan =
        ShownPlan(
            tasks = tasks,
            occurrences = occurrences,
            moves = moves,
            settings = if (withSettings) StoreFixtures.settings() else null,
            viewSettings = viewSettings,
        )

    /** A move of [task] from [from] to [to], made [minutesAfter] minutes after Monday 08:00 UTC. */
    @Suppress("LongParameterList") // one parameter per move field the tests vary
    fun move(
        id: Long,
        task: TaskDto,
        from: LocalDate,
        to: MoveTargetDto,
        reason: MoveReasonDto = MoveReasonDto.Automatic,
        actor: ActorDto = ActorDto.PLANNER,
        fromTime: LocalTime? = null,
        minutesAfter: Int = id.toInt(),
    ): MoveDto =
        MoveDto(
            id = id,
            taskId = task.id,
            fromDate = from,
            fromTime = fromTime,
            to = to,
            reason = reason,
            actor = actor,
            madeAt = Instant.parse("2026-12-14T08:00:00Z") + minutesAfter.minutes,
        )

    /** A move of [task] to a slot on [to] (open for the day). */
    fun slot(to: LocalDate): MoveTargetDto = MoveTargetDto.Slot(to, null)
}
