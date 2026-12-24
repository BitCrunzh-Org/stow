package app.stow.ui.helper

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import app.stow.api.Action
import app.stow.api.ActorDto
import app.stow.api.CancelNearNextRepeatDto
import app.stow.api.MoveTargetDto
import app.stow.api.ReminderSettingsDto
import app.stow.api.RepeatRuleDto
import app.stow.api.SubtaskDto
import app.stow.api.ViewSettingsDto
import app.stow.api.helper.ConnectionState
import app.stow.api.helper.DayLevelDto
import app.stow.api.helper.HandledRequest
import app.stow.api.helper.HelperBusyDto
import app.stow.api.helper.HelperConnectionResponse
import app.stow.api.helper.HelperDayDto
import app.stow.api.helper.HelperMoveDto
import app.stow.api.helper.HelperMoveReasonDto
import app.stow.api.helper.HelperMoveReasonKind
import app.stow.api.helper.HelperOccurrenceDto
import app.stow.api.helper.HelperPlan
import app.stow.api.helper.HelperTaskDto
import app.stow.client.helper.HelperArea
import app.stow.client.helper.HelperPlanState
import app.stow.client.helper.HelperPreviewResult
import app.stow.client.helper.HelperSendResult
import app.stow.client.helper.HelperSettingsChange
import app.stow.domain.IfNotDone
import app.stow.domain.Now
import app.stow.domain.OccurrenceStatus
import app.stow.domain.PreferredTime
import app.stow.domain.Priority
import app.stow.domain.RemindBefore
import app.stow.domain.TaskType
import app.stow.domain.TimeMode
import app.stow.domain.helper.PermissionPreset
import app.stow.ui.resources.Res
import app.stow.ui.resources.helper_area_connection
import app.stow.ui.theme.StowTheme
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import kotlin.time.Instant

/** Sara's made-up plan as her helper Mette gets it: today is Monday 14 December 2026, look-ahead 14 days. */
internal object HelperScreenFixtures {
    val TODAY = LocalDate(2026, 12, 14)
    val TUESDAY = LocalDate(2026, 12, 15)
    val WEDNESDAY = LocalDate(2026, 12, 16)
    val THURSDAY = LocalDate(2026, 12, 17)
    val LAST_DAY = LocalDate(2026, 12, 28)
    val COPENHAGEN = TimeZone.of("Europe/Copenhagen")

    /** 14:05 in Copenhagen. */
    val FETCHED = Instant.parse("2026-12-14T13:05:00Z")

    fun at(
        hour: Int,
        minute: Int = 0,
    ) = Now(TODAY, LocalTime(hour, minute))

    val medicine = task("medicine", "Medicin", LocalTime(8, 0), TaskType.DAILY_CARE, energy = 1).copy(anchored = true)
    val shopping = task("shopping", "Handle ind", LocalTime(11, 0), energy = 3).copy(note = "Husk poser")
    val evening = task("evening", "Aftensmad", LocalTime(18, 0))
    val tidy = task("tidy", "Ryd op")
    val laundry = task("laundry", "Vask tøj")
    val walk = task("walk", "Gå en tur")
    val call = task("call", "Ring til banken")
    val dentist = task("dentist", "Tandlæge", LocalTime(10, 0), TaskType.APPOINTMENT)

    private fun task(
        id: String,
        title: String,
        time: LocalTime? = null,
        type: TaskType = TaskType.HOUSEHOLD,
        energy: Int = 2,
    ) = HelperTaskDto(
        id = id,
        title = title,
        date = TODAY,
        type = type,
        timeMode = if (time == null) TimeMode.OPEN_FOR_DAY else TimeMode.FIXED_TIME,
        time = time,
        preferredTime = PreferredTime.ANY,
        durationMinutes = 45,
        anchored = false,
        priority = Priority.NORMAL,
        energy = energy,
        restAfterMinutes = 0,
        repeat = RepeatRuleDto.None,
        cancelNearNextRepeat = CancelNearNextRepeatDto.FollowUser,
        doneBy = null,
        autoMoveOff = false,
        alertHelperAfterMinutes = null,
        ifNotDone = IfNotDone.NOTHING,
        note = null,
        remindBefore = RemindBefore.AT_TIME,
        ownReminder = null,
        pictogram = null,
    )

    private fun occurrence(
        task: HelperTaskDto,
        status: OccurrenceStatus = OccurrenceStatus.PLANNED,
        date: LocalDate = TODAY,
        moved: Boolean = false,
    ) = HelperOccurrenceDto(task.id, TODAY, date, task.time, status, moved, notMoved = false, overrides = null)

    /** Today 7 of 8 points with 2 private, Tuesday full, Thursday over; the others 3 of 8 and nothing private. */
    private fun day(date: LocalDate) =
        when (date) {
            TODAY -> HelperDayDto(date, 7, 8, 2, 5, 6, 1, DayLevelDto.ROOM_LEFT)
            TUESDAY -> HelperDayDto(date, 8, 8, 0, 4, 6, 0, DayLevelDto.FULL)
            THURSDAY -> HelperDayDto(date, 9, 8, 1, 4, 6, 2, DayLevelDto.OVER)
            else -> HelperDayDto(date, 3, 8, 0, 2, 6, 0, DayLevelDto.ROOM_LEFT)
        }

    private fun move(
        id: Long,
        task: HelperTaskDto,
        reason: HelperMoveReasonKind,
        actor: ActorDto = ActorDto.PLANNER,
    ) = HelperMoveDto(
        id = id,
        taskId = task.id,
        fromDate = LocalDate(2026, 12, 10 + id.toInt()),
        fromTime = null,
        to = MoveTargetDto.Slot(if (id == 1L) LocalDate(2026, 12, 12) else TODAY, null),
        reason = HelperMoveReasonDto(reason),
        actor = actor,
        madeAt = Instant.parse("2026-12-${10 + id}T20:00:00Z"),
    )

    private fun busy(
        day: DayOfWeek,
        from: Int,
        to: Int,
        title: String?,
    ) = HelperBusyDto(listOf(day), LocalTime(from, 0), LocalTime(to, 0), 1, 0, emptyList(), title)

    /** The helper may do everything, so a button for an action that is not built yet would show. */
    val plan =
        HelperPlan(
            today = TODAY,
            permissions = PermissionPreset.FULL_SUPPORT.permissions.sorted(),
            tasks = listOf(medicine, shopping, evening, tidy, laundry, walk, call, dentist),
            occurrences =
                listOf(
                    occurrence(medicine),
                    occurrence(shopping),
                    occurrence(evening),
                    occurrence(tidy, moved = true),
                    occurrence(laundry, OccurrenceStatus.DONE),
                    occurrence(walk, OccurrenceStatus.SKIPPED),
                    occurrence(call, OccurrenceStatus.MISSED),
                    occurrence(dentist, date = TUESDAY),
                ),
            days = (0..14).map { day(TODAY.plus(it, DateTimeUnit.DAY)) },
            busy = listOf(busy(DayOfWeek.MONDAY, 13, 15, null), busy(DayOfWeek.WEDNESDAY, 9, 12, "Skole")),
            waiting = emptyList(),
            // Tidy: from the 11th to the 12th for a task the helper cannot see, then from the 12th to today by hand.
            moves =
                listOf(
                    move(1, tidy, HelperMoveReasonKind.MADE_ROOM_FOR),
                    move(2, tidy, HelperMoveReasonKind.BY_HAND, ActorDto.USER),
                ),
            expired = emptyList(),
            viewSettings = ViewSettingsDto(),
            reminderSettings = ReminderSettingsDto(),
        )

    val titles = plan.tasks.map { it.title }

    val connection =
        HelperConnectionResponse(ConnectionState.CONNECTED, "Sara", plan.permissions, asked = null, changed = null)

    fun shown(
        plan: HelperPlan = this.plan,
        unreachable: Boolean = false,
    ) = HelperPlanState.Shown(connection, plan, FETCHED, unreachable)

    /** The plan with 7 of 12 points every day, so that all days have the same words below their bars. */
    val twelvePoints =
        plan.copy(days = plan.days.map { HelperDayDto(it.date, 7, 12, 2, 5, 6, 1, DayLevelDto.ROOM_LEFT) })

    /** The subtasks of [tidy] after [withSteps]; no task in [plan] has any. */
    val steps =
        listOf("Samle tøj", "Tømme skraldespand", "Støvsuge").mapIndexed { index, title ->
            SubtaskDto("s${index + 1}", title)
        }

    /** This plan with the [steps], of which those with the ids [done] are ticked today. */
    fun HelperPlan.withSteps(done: List<String>) =
        copy(
            tasks = tasks.map { if (it.id == tidy.id) it.copy(subtasks = steps) else it },
            occurrences = occurrences.map { if (it.taskId == tidy.id) it.copy(subtasksDone = done) else it },
        )

    /** The plan for a helper without SEE_HISTORY (AC-20). */
    val withoutHistory = plan.copy(moves = null, waiting = null)
}

/** The frame on a page of [size], over a state and a time the test can change. */
@OptIn(ExperimentalTestApi::class)
internal class HelperPage(
    private val ui: ComposeUiTest,
    private val size: DpSize = WIDE,
    state: HelperPlanState = HelperScreenFixtures.shown(),
) {
    var state by mutableStateOf(state)
    var now by mutableStateOf(HelperScreenFixtures.at(hour = 9))
    var signOuts = 0

    /** The actions sent, all with a blank id but a push, and what comes of them. */
    val sent = mutableListOf<List<Action>>()
    var answer: suspend (List<Action>) -> HelperSendResult = { HelperSendResult.Done }
    var preview: suspend () -> HelperPreviewResult = { HelperPreviewResult.NoAnswer }

    /** The changes of settings sent, and what comes of them. */
    val settingsSent = mutableListOf<HelperSettingsChange>()
    var settingsAnswer: suspend () -> HelperSendResult = { HelperSendResult.Done }

    val notifications = FakeNotifications()

    /** What was marked Handled, and what comes of it. The plan changes only when the test changes [state]. */
    val handledSent = mutableListOf<HandledRequest>()
    var handledAnswer: suspend () -> HelperSendResult = { HelperSendResult.Done }

    fun open(area: HelperArea? = null): HelperPage {
        ui.setContent {
            StowTheme {
                Box(Modifier.requiredSize(size).testTag(PAGE)) {
                    HelperFrame(
                        state = this@HelperPage.state,
                        now = now,
                        zone = HelperScreenFixtures.COPENHAGEN,
                        helperNickname = "Mette",
                        signOutFailed = false,
                        onSignOut = { signOuts++ },
                        sendActions = {
                            sent += it
                            answer(it)
                        },
                        loadPushPreview = { preview() },
                        sendSettings = {
                            settingsSent += it
                            settingsAnswer()
                        },
                        sendHandled = {
                            handledSent += it
                            handledAnswer()
                        },
                        notifications = notifications,
                        connectionArea = { alertSettings ->
                            PageHeading(words(Res.string.helper_area_connection))
                            alertSettings()
                        },
                    )
                }
            }
        }
        area?.let { ui.choose(HelperTags.area(it)) }
        return this
    }

    companion object {
        /** The tag of the page itself, whose top is the top of the screen. */
        const val PAGE = "test-page"
        val PHONE = DpSize(360.dp, 720.dp)
        val PHONE_390 = DpSize(390.dp, 844.dp)
        val WIDE = DpSize(1000.dp, 760.dp)
    }
}

/** Presses the control, after scrolling to it where the page around it can scroll. */
@OptIn(ExperimentalTestApi::class)
internal fun ComposeUiTest.choose(tag: String) {
    val canScroll = onAllNodes(hasTestTag(tag) and hasAnyAncestor(hasScrollAction())).fetchSemanticsNodes().isNotEmpty()
    onNodeWithTag(tag).run { if (canScroll) performScrollTo() else this }.performClick()
    waitForIdle()
}

@OptIn(ExperimentalTestApi::class)
internal fun ComposeUiTest.isShown(tag: String) = onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()

/** What a screen reader says of the node tagged [tag] with all in it. */
@OptIn(ExperimentalTestApi::class)
internal fun ComposeUiTest.says(tag: String): String = onNodeWithTag(tag).fetchSemanticsNode().says()

/** All words on the page. */
@OptIn(ExperimentalTestApi::class)
internal fun ComposeUiTest.pageSays(): String {
    val roots = onAllNodes(isRoot()).fetchSemanticsNodes()
    return roots.joinToString(" ") { it.says() }
}

internal fun SemanticsNode.says(): String {
    val own =
        config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() +
            config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } +
            listOfNotNull(config.getOrNull(SemanticsProperties.StateDescription))
    return (own + children.map { it.says() }).joinToString(" ")
}

internal fun words(
    resource: StringResource,
    vararg args: Any,
): String = runBlocking { getString(resource, *args) }
