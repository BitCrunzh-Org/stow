package app.stow.client.helper

import app.stow.api.Action
import app.stow.api.ActionsRequest
import app.stow.api.AppViewDto
import app.stow.api.BusyBlockDto
import app.stow.api.DayLimitDto
import app.stow.api.PlanSettingsDto
import app.stow.api.ReminderSettingsDto
import app.stow.api.Routes
import app.stow.api.StowJson
import app.stow.api.TimeRangeDto
import app.stow.api.ViewSettingsDto
import app.stow.api.helper.ConnectionState
import app.stow.api.planSettingsDto
import app.stow.client.helper.HelperPlanFixtures.TOMORROW
import app.stow.domain.DayLimit
import app.stow.domain.DayLimits
import app.stow.domain.FollowUpLevel
import app.stow.domain.MissedTasks
import app.stow.domain.ReminderSound
import app.stow.domain.UserSettings
import kotlinx.coroutines.test.runCurrent
import kotlinx.datetime.DayOfWeek.FRIDAY
import kotlinx.datetime.DayOfWeek.MONDAY
import kotlinx.datetime.DayOfWeek.TUESDAY
import kotlinx.datetime.LocalTime
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Slice 005 T-14, second part (AC-14, AC-21, AC-29, AC-33): what a helper changes in the capacity, waking hours and
 * busy time, put onto the user's settings as they are when it is sent. Settings are sent whole and have no version,
 * so a whole old page would undo what the user has changed since.
 *
 * API chosen here, in `app.stow.client.helper`:
 * - `sealed interface HelperSettingsChange`, and in it `sealed interface OfPlan : HelperSettingsChange` with
 *   `fun onto(now: PlanSettingsDto): PlanSettingsDto?`, null when what it changes is no longer there. `opened` is
 *   the settings as they were when the helper began:
 *   `data class Days(opened: PlanSettingsDto, chosen: PlanSettingsDto)` and
 *   `data class Busy(opened: PlanSettingsDto, original: BusyBlockDto?, block: BusyBlockDto?)`, which adds without an
 *   [HelperSettingsChange.Busy.original] and removes without a block
 * - [HelperActionSender] gains `suspend fun sendSettings(change: HelperSettingsChange): HelperSendResult`: asks for the
 *   plan, puts the change onto its `planSettings` and sends one `UpdatePlanSettings` as `send` does. Nothing is sent
 *   when nothing would change (`Done`), without the plan (`NoAnswer`) or its settings (`NoAccess`), and when `onto`
 *   gives null: the new `HelperSendResult.Outdated`
 *
 * Readings:
 * - Points, number of tasks and waking hours are each kept on their own for each weekday; a start and its end belong
 *   together. When both changed the same one, the helper's is the newest and wins.
 * - A busy block the user has changed, removed or made private meanwhile is not changed by the helper: saved as a new
 *   one it could show again what the user has just hidden. Removing one that is gone is done already.
 * - After a lost answer the change may be there. A block that is there once more than when the helper began is theirs.
 *
 * Third part, the settings that need CHANGE_SETTINGS:
 * - `data class Planning(opened: PlanSettingsDto, chosen: PlanSettingsDto) : OfPlan`, for all but the time zone and
 *   what `Days` and `Busy` change, so the busy time goes back just as the newest plan told it;
 *   `data class Views(opened: ViewSettingsDto, chosen: ViewSettingsDto)` with its own
 *   `fun onto(now: ViewSettingsDto): ViewSettingsDto`; and `data class Reminders` likewise with `ReminderSettingsDto`
 * - `sendSettings` takes them too and sends one `UpdatePlanSettings`, `UpdateViewSettings` or `UpdateReminderSettings`.
 *   `HelperPlan` gains `reminderSettings: ReminderSettingsDto? = null`; null gives `NoAccess`
 * - Every setting is kept on its own: in the views each detail of each view, and each time of day with its start and
 *   end together. The app cannot open on a hidden view: when the two changes together would, it opens on Next.
 */
class HelperSettingsChangeTest {
    private val school = busy(8, "Skole")
    private val choir = busy(18, "Kor")
    private val walk = busy(16, "Gåtur")
    private val opened =
        planSettingsDto("Europe/Copenhagen", UserSettings.DEFAULT, DayLimits.everyDay(DayLimit(8, 6)), emptyList())
            .copy(busy = listOf(school, choir))

    private fun busy(
        hour: Int,
        title: String,
    ) = BusyBlockDto(listOf(MONDAY), LocalTime(hour, 0), LocalTime(hour + 1, 0), 1, 0, emptyList(), title)

    private fun hours(
        from: Int,
        to: Int,
    ) = TimeRangeDto(LocalTime(from, 0), LocalTime(to, 0))

    private fun PlanSettingsDto.limit(
        energy: Int,
        tasks: Int,
    ) = copy(dayLimits = dayLimits + (MONDAY to DayLimitDto(energy, tasks)))

    private fun PlanSettingsDto.with(vararg busy: BusyBlockDto) = copy(busy = busy.toList())

    private fun change(
        original: BusyBlockDto?,
        block: BusyBlockDto?,
    ) = HelperSettingsChange.Busy(opened, original, block)

    private val lessOnMonday = HelperSettingsChange.Days(opened, opened.limit(5, 6))

    private val views = ViewSettingsDto()
    private val reminders = ReminderSettingsDto()

    private val calendarOff = HelperSettingsChange.Views(views, views.copy(calendarOn = false))
    private val daily = HelperSettingsChange.Reminders(reminders, reminders.copy(followUp = FollowUpLevel.DAILY))
    private val longerGrace = HelperSettingsChange.Planning(opened, opened.copy(gracePeriodMinutes = 90))

    /** Each of [edits] by the helper, while the user has made all the others. */
    private fun <T> assertKeptApart(
        from: T,
        edits: List<(T) -> T>,
        onto: (chosen: T, now: T) -> T?,
    ) = edits.forEachIndexed { index, edit ->
        val now = edits.filterIndexed { other, _ -> other != index }.fold(from) { settings, other -> other(settings) }
        val chosen = edit(from)
        assertEquals(chosen, onto(chosen, from), "edit no. $index alone")
        assertEquals(edit(now), onto(chosen, now), "edit no. $index with the user's others")
        assertEquals(now, onto(from, now), "nothing chosen")
    }

    /** Where each switch is in this JSON, so that one added later is tested too. */
    private fun JsonObject.switches(): List<List<String>> =
        flatMap { (name, value) ->
            when {
                value is JsonObject -> value.switches().map { listOf(name) + it }
                (value as? JsonPrimitive)?.booleanOrNull != null -> listOf(listOf(name))
                else -> emptyList()
            }
        }

    private fun JsonElement.turned(path: List<String>): JsonElement =
        if (this is JsonObject) {
            JsonObject(this + (path.first() to getValue(path.first()).turned(path.drop(1))))
        } else {
            JsonPrimitive(!jsonPrimitive.boolean)
        }

    private fun ViewSettingsDto.encoded() = StowJson.encodeToJsonElement(ViewSettingsDto.serializer(), this).jsonObject

    private fun ViewSettingsDto.turned(path: List<String>) =
        StowJson.decodeFromJsonElement(ViewSettingsDto.serializer(), encoded().turned(path))

    private val ConnectingPage.sentActions
        get() =
            server.sent.indices
                .filter { server.sent[it].url.encodedPath == Routes.HELPER_ACTIONS }
                .map { server.body<ActionsRequest>(it).actions.single() }

    private val ConnectingPage.sentSettings
        get() = sentActions.map { assertIs<Action.UpdatePlanSettings>(it).settings }

    /** An open page whose plan has [opened]. */
    private fun page(test: suspend ConnectingPage.() -> Unit) =
        connectingPage {
            userHas(opened)
            open(ConnectionState.CONNECTED)
            test()
        }

    private fun ConnectingPage.userHas(
        settings: PlanSettingsDto?,
        views: ViewSettingsDto = this@HelperSettingsChangeTest.views,
        reminders: ReminderSettingsDto? = null,
    ) {
        val plan = HelperPlanFixtures.plan()
        base.plan = plan.copy(planSettings = settings, viewSettings = views, reminderSettings = reminders)
    }

    private suspend fun ConnectingPage.sendAll(): List<HelperSendResult> =
        listOf(longerGrace, calendarOff, daily).map { sender.sendSettings(it) }

    @Test
    fun `AC-33 only the days the helper changed are put onto the user's newer settings`() {
        val chosen =
            opened.limit(5, 6).copy(wakingHours = opened.wakingHours + (TUESDAY to hours(9, 22)))
        val now =
            opened.limit(8, 3).with(walk).copy(
                timeZone = "Europe/London",
                gracePeriodMinutes = 15,
                wakingHours = opened.wakingHours + (TUESDAY to hours(7, 20)) + (FRIDAY to hours(10, 23)),
            )

        val expected = now.limit(5, 3).copy(wakingHours = now.wakingHours + (TUESDAY to hours(9, 22)))
        assertEquals(expected, HelperSettingsChange.Days(opened, chosen).onto(now))
        assertEquals(now, HelperSettingsChange.Days(opened, opened).onto(now))
    }

    @Test
    fun `AC-33 one busy block is added or changed or removed and the others stay as the user has them now`() {
        val late = choir.copy(energy = 3)
        val now = opened.limit(4, 4).with(walk, school, choir)

        assertEquals(now.with(walk, school, late), change(choir, late).onto(now))
        assertEquals(now.with(walk, school), change(choir, null).onto(now))
        val tea = busy(14, "Te")
        assertEquals(now.with(walk, school, choir, tea), change(null, tea).onto(now))
    }

    @Test
    fun `AC-33 a busy block that is no longer as it was is neither changed nor added again`() {
        val now = opened.with(school, choir.copy(title = "Nyt kor"))

        assertNull(change(choir, choir.copy(energy = 3)).onto(now))
        assertEquals(now, change(choir, null).onto(now))
    }

    @Test
    fun `AC-29 a busy change that did arrive is not made twice`() {
        val late = choir.copy(energy = 3)
        // The second school is one more like the first, which the user can have.
        listOf(change(null, walk), change(null, school), change(choir, late), change(choir, null)).forEach {
            val arrived = checkNotNull(it.onto(opened))
            assertEquals(arrived, it.onto(arrived), "$it")
        }
    }

    @Test
    fun `AC-21 AC-33 a save asks for the plan first so an old page does not undo the user's change`() =
        page {
            val newer = opened.limit(8, 2).copy(autoMove = false)
            userHas(newer)

            assertEquals(HelperSendResult.Done, sender.sendSettings(lessOnMonday))

            assertEquals(listOf(newer.limit(5, 2)), sentSettings)
            userHas(newer.limit(5, 2))
            test.runCurrent()
            assertEquals(base.plan, assertIs<HelperPlanState.Shown>(plan.state.value).plan)
            assertEquals(HelperSendResult.Done, sender.sendSettings(lessOnMonday))
            assertEquals(1, sentSettings.size, "it is so already")
        }

    @Test
    fun `AC-14 AC-15 AC-33 nothing is sent without the rights or the plan or the busy block it changes`() =
        page {
            userHas(opened.with(school))
            assertEquals(HelperSendResult.Outdated, sender.sendSettings(change(choir, walk)))

            userHas(null)
            assertEquals(HelperSendResult.NoAccess, sender.sendSettings(lessOnMonday))
            test.runCurrent()
            assertNull(assertIs<HelperPlanState.Shown>(plan.state.value).plan.planSettings)

            base.offline = true
            assertEquals(HelperSendResult.NoAnswer, sender.sendSettings(lessOnMonday))
            base.offline = false

            server.pausedUntil = TOMORROW
            assertEquals(HelperSendResult.NoAccess, sender.sendSettings(lessOnMonday))
            assertEquals(emptyList(), sentSettings)
        }

    @Test
    fun `AC-29 a save tried again after a lost answer is applied once`() =
        page {
            server.loseAnswer = true
            assertEquals(HelperSendResult.NoAnswer, sender.sendSettings(change(null, walk)))
            assertEquals(HelperSendResult.Done, sender.sendSettings(change(null, walk)))

            assertEquals(1, server.appliedActions.size)
            assertEquals(opened.with(school, choir, walk), sentSettings.first())
        }

    @Test
    fun `AC-33 each planning setting is put onto the user's newer settings on its own`() {
        val hours = TimeRangeDto(LocalTime(6, 30), LocalTime(7, 0))
        val edits: List<(PlanSettingsDto) -> PlanSettingsDto> =
            listOf(
                { it.copy(gracePeriodMinutes = 90) },
                { it.copy(missedTasks = MissedTasks.SAME_DAY) },
                { it.copy(lookAheadDays = 10) },
                { it.copy(autoMove = !opened.autoMove) },
                // Off, which is not the same as not chosen.
                { it.copy(cancelNearNextRepeatDays = null) },
                { it.copy(askAfterMoves = 5) },
                { it.copy(lateMarkingDays = 2) },
                { it.copy(timesOfDay = it.timesOfDay.copy(morning = hours)) },
                { it.copy(timesOfDay = it.timesOfDay.copy(afternoon = hours)) },
                { it.copy(timesOfDay = it.timesOfDay.copy(evening = hours)) },
            )
        assertKeptApart(opened, edits) { chosen, now -> HelperSettingsChange.Planning(opened, chosen).onto(now) }
    }

    @Test
    fun `AC-17 AC-33 a planning setting is sent with the busy time just as the newest plan told it`() =
        page {
            // Two alike without a title: one of them may be private, which the page is not told.
            val untitled = walk.copy(title = null)
            val now = opened.with(untitled, school, untitled)
            userHas(now)

            assertEquals(HelperSendResult.Done, sender.sendSettings(longerGrace))

            assertEquals(now.copy(gracePeriodMinutes = 90), sentSettings.single())
        }

    @Test
    fun `AC-33 each reminder setting and the follow-up level is put onto the user's newer settings on its own`() {
        val edits: List<(ReminderSettingsDto) -> ReminderSettingsDto> =
            listOf(
                { it.copy(bundleTime = LocalTime(10, 30)) },
                { it.copy(gentleRepeats = 3) },
                { it.copy(showTitles = false) },
                { it.copy(sound = ReminderSound.SILENT) },
                { it.copy(anchoredThroughFocus = true) },
                { it.copy(followUp = FollowUpLevel.DAILY) },
                { it.copy(openTaskReminders = true) },
            )
        assertKeptApart(reminders, edits) { chosen, now -> HelperSettingsChange.Reminders(reminders, chosen).onto(now) }
    }

    @Test
    fun `AC-33 each switch of the views is put onto the user's newer settings on its own`() {
        val edits = views.encoded().switches().map { path -> { settings: ViewSettingsDto -> settings.turned(path) } }
        assertTrue(edits.size > 30, "${edits.size} switches")
        assertKeptApart(views, edits) { chosen, now -> HelperSettingsChange.Views(views, chosen).onto(now) }
    }

    @Test
    fun `AC-33 the app never opens on a view that one of the two has hidden`() {
        val opensOnWeek = views.copy(startView = AppViewDto.WEEK)
        val hidden = views.copy(weekHidden = true)

        assertEquals(opensOnWeek, HelperSettingsChange.Views(views, opensOnWeek).onto(views))
        assertEquals(hidden, HelperSettingsChange.Views(views, opensOnWeek).onto(hidden))
        assertEquals(hidden, HelperSettingsChange.Views(views, hidden).onto(opensOnWeek))
    }

    @Test
    fun `AC-21 AC-29 AC-33 each kind is sent once as the phone's own action onto the user's newest settings`() =
        page {
            val done = List<HelperSendResult>(3) { HelperSendResult.Done }
            val newPlanning = opened.copy(autoMove = false, gracePeriodMinutes = 15)
            val newViews = views.copy(subtaskProgress = false)
            val newReminders = reminders.copy(showTitles = false, followUp = FollowUpLevel.NONE)
            userHas(newPlanning, newViews, newReminders)
            assertEquals(done, sendAll())

            val ids = sentActions.map { it.clientActionId }
            val planningNow = newPlanning.copy(gracePeriodMinutes = 90)
            val viewsNow = newViews.copy(calendarOn = false)
            val remindersNow = newReminders.copy(followUp = FollowUpLevel.DAILY)
            val expected =
                listOf(
                    Action.UpdatePlanSettings(ids[0], planningNow),
                    Action.UpdateViewSettings(ids[1], viewsNow),
                    Action.UpdateReminderSettings(ids[2], remindersNow),
                )
            assertEquals<List<Action>>(expected, sentActions)

            userHas(planningNow, viewsNow, remindersNow)
            assertEquals(done, sendAll())
            assertEquals(3, sentActions.size, "it is so already")
        }

    @Test
    fun `AC-10 AC-29 AC-33 without the settings nothing is sent and after a lost answer nothing is done twice`() =
        page {
            userHas(null)
            listOf(longerGrace, daily).forEach { assertEquals(HelperSendResult.NoAccess, sender.sendSettings(it)) }
            userHas(opened, reminders = reminders)
            base.offline = true
            assertEquals(List<HelperSendResult>(3) { HelperSendResult.NoAnswer }, sendAll())
            assertEquals(emptyList(), sentActions)
            base.offline = false

            listOf(calendarOff, daily).forEach {
                server.loseAnswer = true
                assertEquals(HelperSendResult.NoAnswer, sender.sendSettings(it))
                assertEquals(HelperSendResult.Done, sender.sendSettings(it))
            }
            assertEquals(2, server.appliedActions.size)
        }
}
