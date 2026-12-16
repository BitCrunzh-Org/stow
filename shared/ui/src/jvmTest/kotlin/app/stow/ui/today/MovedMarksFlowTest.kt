package app.stow.ui.today

import app.stow.api.ActorDto
import app.stow.api.MoveDto
import app.stow.api.MoveReasonDto
import app.stow.api.MoveTargetDto
import app.stow.api.NextDetailsDto
import app.stow.api.TodayDetailsDto
import app.stow.api.ViewSettingsDto
import app.stow.api.WeekDetailsDto
import app.stow.client.store.DriverFactory
import app.stow.client.store.ServerCopy
import app.stow.client.store.SqlDelightStore
import app.stow.client.views.MoveReasonKey
import app.stow.domain.Now
import app.stow.ui.next.FakeQueue
import app.stow.ui.next.NextFixtures.TODAY
import app.stow.ui.next.NextFixtures.at
import app.stow.ui.next.NextFixtures.copyOf
import app.stow.ui.next.NextFixtures.openTask
import app.stow.ui.next.NextFlow
import app.stow.ui.next.StoredSnoozes
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

/**
 * T-27 part 2: the Next and Today views carry the moved mark only while their own Moved mark detail is on
 * (spec 003 AC-35, with AC-34; Views "Detail settings": Moved mark is off by default in every view). The pure
 * logic is `Moves.marks(plan, view)` (T-13, tested in `shared/client`); these tests pin that the Next and Today
 * state holders use it with their own view, as [app.stow.ui.week.WeekFlow] does for Week (T-24). On the JVM
 * over [FakeQueue]; today is Tuesday 15 December 2026, 15:00 in Copenhagen.
 *
 * The plan: laundry ("Vasketøj", open for the day) was on Monday and the planner moved it to today (move 7).
 *
 * API added (names chosen here): `NextState.marks` and `TodayState.marks`, both
 * `Map<String, MovedMark> = emptyMap()`, keyed by occurrence id, from `Moves.marks(plan, AppViewDto.NEXT)` and
 * `Moves.marks(plan, AppViewDto.TODAY)`. What a tap on the mark does in Next and Today (AC-34) is not part of
 * these tests.
 */
class MovedMarksFlowTest {
    private val zone = TimeZone.of("Europe/Copenhagen")
    private var now: Now = at(15, 0)
    private val store = SqlDelightStore(DriverFactory().createDriver())

    private val laundry = openTask("laundry", "Vasketøj")

    private val laundryMoved =
        MoveDto(
            id = 7,
            taskId = laundry.id,
            fromDate = TODAY.minus(1, DateTimeUnit.DAY),
            fromTime = null,
            to = MoveTargetDto.Slot(TODAY, null),
            reason = MoveReasonDto.Automatic,
            actor = ActorDto.PLANNER,
            madeAt = Instant.parse("2026-12-15T05:00:00Z"),
        )

    private fun copy(settings: ViewSettingsDto): ServerCopy {
        val base = copyOf(laundry)
        return base.copy(moves = listOf(laundryMoved), viewSettings = settings)
    }

    private fun nextFlow(settings: ViewSettingsDto): NextFlow {
        val queue = FakeQueue(copy(settings)) { now }
        return NextFlow(queue.plan, { now }, queue::enqueue, queue::cancel, StoredSnoozes(store, zone))
    }

    private fun todayFlow(settings: ViewSettingsDto): TodayFlow {
        val queue = FakeQueue(copy(settings)) { now }
        return TodayFlow(queue.plan, { now }, queue::enqueue, queue::cancel, StoredSnoozes(store, zone))
    }

    // Next

    @Test
    fun `AC-35 Next carries no moved mark while its Moved mark detail is off as by default`() =
        runBlocking<Unit> {
            val flow = nextFlow(ViewSettingsDto())
            flow.refresh()

            assertEquals(
                "Vasketøj",
                flow.state.value.next
                    ?.task
                    ?.title,
            )
            assertEquals(emptyMap(), flow.state.value.marks)
        }

    @Test
    fun `AC-35 Next carries the moved mark of a task the planner moved while its detail is on`() =
        runBlocking<Unit> {
            val flow = nextFlow(ViewSettingsDto(next = NextDetailsDto(movedMark = true)))
            flow.refresh()

            val marks = flow.state.value.marks
            assertEquals(setOf("occ-laundry"), marks.keys)
            assertEquals(MoveReasonKey.AUTOMATIC, marks.getValue("occ-laundry").why.key)
        }

    @Test
    fun `AC-35 Next follows its own Moved mark switch and not that of Today or Week`() =
        runBlocking<Unit> {
            val others =
                ViewSettingsDto(today = TodayDetailsDto(movedMark = true), week = WeekDetailsDto(movedMark = true))
            val flow = nextFlow(others)
            flow.refresh()

            assertEquals(emptyMap(), flow.state.value.marks)
        }

    // Today

    @Test
    fun `AC-35 Today carries no moved mark while its Moved mark detail is off as by default`() =
        runBlocking<Unit> {
            val flow = todayFlow(ViewSettingsDto())
            flow.refresh()

            assertEquals(emptyMap(), flow.state.value.marks)
        }

    @Test
    fun `AC-35 Today carries the moved mark of a task the planner moved while its detail is on`() =
        runBlocking<Unit> {
            val flow = todayFlow(ViewSettingsDto(today = TodayDetailsDto(movedMark = true)))
            flow.refresh()

            val marks = flow.state.value.marks
            assertEquals(setOf("occ-laundry"), marks.keys)
            assertEquals(7L, marks.getValue("occ-laundry").moveId)
        }

    @Test
    fun `AC-35 Today follows its own Moved mark switch and not that of Next or Week`() =
        runBlocking<Unit> {
            val others =
                ViewSettingsDto(next = NextDetailsDto(movedMark = true), week = WeekDetailsDto(movedMark = true))
            val flow = todayFlow(others)
            flow.refresh()

            assertEquals(emptyMap(), flow.state.value.marks)
        }
}
