package app.stow.helperweb

import app.stow.api.CancelNearNextRepeatDto
import app.stow.api.OccurrenceDto
import app.stow.api.RepeatRuleDto
import app.stow.api.TaskDto
import app.stow.api.ViewSettingsDto
import app.stow.api.planSettingsDto
import app.stow.client.store.ServerCopy
import app.stow.domain.DayLimit
import app.stow.domain.DayLimits
import app.stow.domain.IfNotDone
import app.stow.domain.Now
import app.stow.domain.OccurrenceStatus
import app.stow.domain.PreferredTime
import app.stow.domain.Priority
import app.stow.domain.TaskType
import app.stow.domain.TimeMode
import app.stow.domain.UserSettings
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime

/** Made-up tasks for the browser spike (spec 005 T-1); no real person's plan. */
@Suppress("MagicNumber") // dates, times and points of the sample tasks
internal object SampleData {
    private val today = LocalDate(2026, 12, 23)

    val now = Now(today, LocalTime(9, 30))

    private val tasks =
        listOf(
            task("medicine", "Tag medicin", LocalTime(8, 0), TaskType.DAILY_CARE, anchored = true),
            task("dentist", "Tandlæge på Østerbro", LocalTime(11, 0), TaskType.APPOINTMENT, energy = 4),
            task("lunch", "Smør en madpakke", LocalTime(12, 30), TaskType.DAILY_CARE, energy = 1),
            task("vacuum", "Støvsug stuen", null, TaskType.HOUSEHOLD, energy = 3),
            task("call", "Ring til kommunen", null, TaskType.OTHER),
        )

    val copy =
        ServerCopy(
            tasks,
            tasks.map(::occurrence),
            emptyList(),
            planSettingsDto(
                "Europe/Copenhagen",
                UserSettings.DEFAULT,
                DayLimits.everyDay(DayLimit(energy = 12, tasks = 6)),
                emptyList(),
            ),
            ViewSettingsDto(),
        )

    private fun occurrence(task: TaskDto) =
        OccurrenceDto(
            id = "occ-${task.id}",
            taskId = task.id,
            repeatDate = today,
            date = today,
            time = task.time,
            status = if (task.id == "medicine") OccurrenceStatus.DONE else OccurrenceStatus.PLANNED,
            moveCount = 0,
            handPlaced = false,
            waitingSince = null,
            notMoved = false,
            postponedTo = null,
        )

    @Suppress("LongParameterList") // the few fields the sample tasks differ in
    private fun task(
        id: String,
        title: String,
        time: LocalTime?,
        type: TaskType,
        energy: Int = 2,
        anchored: Boolean = false,
    ) = TaskDto(
        id = id,
        title = title,
        date = today,
        type = type,
        timeMode = if (time == null) TimeMode.OPEN_FOR_DAY else TimeMode.FIXED_TIME,
        time = time,
        preferredTime = PreferredTime.ANY,
        durationMinutes = 30,
        anchored = anchored,
        priority = Priority.NORMAL,
        energy = energy,
        restAfterMinutes = 0,
        repeat = RepeatRuleDto.None,
        cancelNearNextRepeat = CancelNearNextRepeatDto.FollowUser,
        doneBy = null,
        autoMoveOff = false,
        alertHelperAfterMinutes = null,
        ifNotDone = IfNotDone.NOTHING,
        private = false,
        note = null,
    )
}
