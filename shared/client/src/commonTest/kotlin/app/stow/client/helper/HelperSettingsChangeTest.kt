package app.stow.client.helper

import app.stow.api.Action
import app.stow.api.ActionsRequest
import app.stow.api.BusyBlockDto
import app.stow.api.DayLimitDto
import app.stow.api.PlanSettingsDto
import app.stow.api.Routes
import app.stow.api.TimeRangeDto
import app.stow.api.helper.ConnectionState
import app.stow.api.planSettingsDto
import app.stow.client.helper.HelperPlanFixtures.TOMORROW
import app.stow.domain.DayLimit
import app.stow.domain.DayLimits
import app.stow.domain.UserSettings
import kotlinx.coroutines.test.runCurrent
import kotlinx.datetime.DayOfWeek.FRIDAY
import kotlinx.datetime.DayOfWeek.MONDAY
import kotlinx.datetime.DayOfWeek.TUESDAY
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

/**
 * Slice 005 T-14, second part (AC-14, AC-21, AC-29, AC-33): what a helper changes in the capacity, waking hours and
 * busy time, put onto the user's settings as they are when it is sent. Settings are sent whole and have no version,
 * so a whole old page would undo what the user has changed since.
 *
 * API chosen here, in `app.stow.client.helper`:
 * - `sealed interface HelperSettingsChange` with `fun onto(now: PlanSettingsDto): PlanSettingsDto?`, null when what it
 *   changes is no longer there. `opened` is the settings as they were when the helper began:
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

    private val ConnectingPage.sentSettings
        get() =
            server.sent.indices
                .filter { server.sent[it].url.encodedPath == Routes.HELPER_ACTIONS }
                .map { assertIs<Action.UpdatePlanSettings>(server.body<ActionsRequest>(it).actions.single()).settings }

    /** An open page whose plan has [opened]. */
    private fun page(test: suspend ConnectingPage.() -> Unit) =
        connectingPage {
            userHas(opened)
            open(ConnectionState.CONNECTED)
            test()
        }

    private fun ConnectingPage.userHas(settings: PlanSettingsDto?) {
        base.plan = HelperPlanFixtures.plan().copy(planSettings = settings)
    }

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
}
