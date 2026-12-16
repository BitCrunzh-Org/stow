package app.stow.ui.task

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import app.stow.api.Action
import app.stow.api.ActorDto
import app.stow.api.MoveTargetDto
import app.stow.client.views.HistoryRow
import app.stow.client.views.MoveReasonKey
import app.stow.client.views.MoveWhy
import app.stow.ui.next.NextFixtures.TODAY
import app.stow.ui.resources.Res
import app.stow.ui.resources.history_by_planner
import app.stow.ui.resources.history_by_you
import app.stow.ui.resources.history_cancelled
import app.stow.ui.resources.history_close
import app.stow.ui.resources.history_empty
import app.stow.ui.resources.history_expired
import app.stow.ui.resources.history_moved
import app.stow.ui.resources.history_to_waiting
import app.stow.ui.resources.move_automatic
import app.stow.ui.resources.move_by_hand
import app.stow.ui.resources.move_done_by_passed
import app.stow.ui.resources.move_made_room_for
import app.stow.ui.resources.move_near_next_repeat
import app.stow.ui.resources.move_next_repeat_arrived
import app.stow.ui.resources.move_postponed
import app.stow.ui.resources.move_push
import app.stow.ui.resources.move_undo
import app.stow.ui.resources.undo
import app.stow.ui.shownText
import app.stow.ui.week.WeekUiFixtures.FRIDAY
import app.stow.ui.week.WeekUiFixtures.THURSDAY
import app.stow.ui.week.WeekUiFixtures.WEDNESDAY
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.minus
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * T-24 the move history screen (spec 003 AC-38) as Compose UI tests on the JVM target (CI only). The screen is
 * stateless: it shows a `HistoryState` (see [HistoryFlowTest]) and reports taps.
 *
 * Laundry ("Vasketøj"), today Tuesday 15 December 2026: the planner moved it from Monday 14 December to
 * Wednesday 16 December (move 1), and the user moved it by hand to Friday 18 December (move 2).
 *
 * API (names chosen here), package `app.stow.ui.task`:
 * - `interface HistoryActions { fun undo(row: HistoryRow); fun close() }`.
 * - `@Composable fun HistoryScreen(state: HistoryState, actions: HistoryActions)`: the task's title as a
 *   heading, one row per move in the order given, Undo on each row, Close.
 * - `object HistoryTags`: `TITLE`, `LIST`, `EMPTY`, `CLOSE`, `fun row(moveId: Long)` (the move's days, why and
 *   who, one merged node), `fun undo(moveId: Long)`.
 *
 * Danish strings (chosen here unless they exist), days as day/month such as "14/12", without times:
 * `history_moved` ("Fra %1$s til %2$s"), `history_to_waiting` ("Fra %1$s til ventelisten"),
 * `history_cancelled` ("Fra %1$s: aflyst"), `history_expired` ("Fra %1$s: udløbet"); why with
 * `MoveReasonKey.plainWords()` (exists; the task room was made for as `%1$s`, the next date as `%2$s`, both
 * always passed); who: `history_by_planner` ("Flyttet af Stow"), `history_by_you` ("Flyttet af dig");
 * `history_empty` ("Opgaven er ikke flyttet endnu."), `history_close` ("Luk"), `undo` (exists).
 */
@OptIn(ExperimentalTestApi::class)
class HistoryScreenTest {
    private val taps = mutableListOf<String>()

    private val recorder =
        object : HistoryActions {
            override fun undo(row: HistoryRow) {
                taps += "undo ${row.moveId}"
            }

            override fun close() {
                taps += "close"
            }
        }

    private fun text(
        resource: StringResource,
        vararg args: Any,
    ): String = runBlocking { getString(resource, *args) }

    private val monday: LocalDate = TODAY.minus(1, DateTimeUnit.DAY)

    private fun row(
        id: Long,
        from: LocalDate,
        to: MoveTargetDto,
        why: MoveWhy = MoveWhy(MoveReasonKey.AUTOMATIC),
        actor: ActorDto = ActorDto.PLANNER,
    ) = HistoryRow(id, from, LocalTime(9, 0), to, why, actor, Action.UndoMoves("", listOf(id)))

    private val byHand =
        row(2, WEDNESDAY, MoveTargetDto.Slot(FRIDAY, null), MoveWhy(MoveReasonKey.BY_HAND), ActorDto.USER)
    private val automatic = row(1, monday, MoveTargetDto.Slot(WEDNESDAY, LocalTime(10, 0)))

    private val bothMoves = listOf(byHand, automatic)

    private fun state(rows: List<HistoryRow> = bothMoves): HistoryState = HistoryState("task-laundry", "Vasketøj", rows)

    private fun ComposeUiTest.show(state: HistoryState = state()) {
        setContent { HistoryScreen(state, recorder) }
    }

    private fun ComposeUiTest.rowText(id: Long): String = onNodeWithTag(HistoryTags.row(id)).shownText()

    @Test
    fun `AC-38 the history names the task`() =
        runComposeUiTest {
            show()

            assertTrue("Vasketøj" in onNodeWithTag(HistoryTags.TITLE).shownText())
        }

    @Test
    fun `AC-38 each move shows the old day and the new day`() =
        runComposeUiTest {
            show()

            assertTrue(text(Res.string.history_moved, "16/12", "18/12") in rowText(2), rowText(2))
            assertTrue(text(Res.string.history_moved, "14/12", "16/12") in rowText(1), rowText(1))
        }

    @Test
    fun `AC-38 a move to the waiting list says so`() =
        runComposeUiTest {
            show(state(listOf(row(5, THURSDAY, MoveTargetDto.Waiting))))

            assertTrue(text(Res.string.history_to_waiting, "17/12") in rowText(5), rowText(5))
        }

    @Test
    fun `AC-38 a cancelled time says so`() =
        runComposeUiTest {
            show(state(listOf(row(5, THURSDAY, MoveTargetDto.Cancelled))))

            assertTrue(text(Res.string.history_cancelled, "17/12") in rowText(5), rowText(5))
        }

    @Test
    fun `AC-38 an expired time says so`() =
        runComposeUiTest {
            show(state(listOf(row(5, THURSDAY, MoveTargetDto.Expired))))

            assertTrue(text(Res.string.history_expired, "17/12") in rowText(5), rowText(5))
        }

    @Test
    fun `AC-38 says who made each move`() =
        runComposeUiTest {
            show()

            assertTrue(text(Res.string.history_by_you) in rowText(2), rowText(2))
            assertTrue(text(Res.string.history_by_planner) in rowText(1), rowText(1))
        }

    @Test
    fun `AC-38 says why in plain words for every move reason`() =
        runComposeUiTest {
            val next = LocalDate(2026, 12, 21)
            val expected =
                listOf(
                    MoveWhy(MoveReasonKey.AUTOMATIC) to text(Res.string.move_automatic, "", ""),
                    MoveWhy(MoveReasonKey.PUSH) to text(Res.string.move_push, "", ""),
                    MoveWhy(MoveReasonKey.BY_HAND) to text(Res.string.move_by_hand, "", ""),
                    MoveWhy(MoveReasonKey.UNDO) to text(Res.string.move_undo, "", ""),
                    MoveWhy(MoveReasonKey.NEXT_REPEAT_ARRIVED) to text(Res.string.move_next_repeat_arrived, "", ""),
                    MoveWhy(MoveReasonKey.DONE_BY_PASSED) to text(Res.string.move_done_by_passed, "", ""),
                    MoveWhy(MoveReasonKey.NEAR_NEXT_REPEAT, nextDate = next) to
                        text(Res.string.move_near_next_repeat, "", "21/12"),
                    MoveWhy(MoveReasonKey.POSTPONED) to text(Res.string.move_postponed, "", ""),
                    MoveWhy(MoveReasonKey.MADE_ROOM_FOR, madeRoomFor = "Tandlæge") to
                        text(Res.string.move_made_room_for, "Tandlæge", ""),
                )
            assertEquals(MoveReasonKey.entries.toSet(), expected.map { it.first.key }.toSet())
            val rows = expected.mapIndexed { index, (why, _) -> row(index + 10L, THURSDAY, MoveTargetDto.Waiting, why) }
            show(state(rows))

            expected.forEachIndexed { index, (why, words) ->
                val shown = rowText(index + 10L)
                assertTrue(words in shown, "${why.key}: expected \"$words\" in \"$shown\"")
            }
        }

    @Test
    fun `AC-38 the moves show in the order given newest first`() =
        runComposeUiTest {
            show()

            val newest = onNodeWithTag(HistoryTags.row(2)).fetchSemanticsNode().boundsInRoot
            val older = onNodeWithTag(HistoryTags.row(1)).fetchSemanticsNode().boundsInRoot
            assertTrue(newest.top < older.top, "move 2 ($newest) is above move 1 ($older)")
        }

    @Test
    fun `AC-38 every move offers Undo`() =
        runComposeUiTest {
            show()

            assertEquals(text(Res.string.undo), onNodeWithTag(HistoryTags.undo(2)).shownText())
            assertEquals(text(Res.string.undo), onNodeWithTag(HistoryTags.undo(1)).shownText())
        }

    @Test
    fun `AC-38 Undo on a move reports that move`() =
        runComposeUiTest {
            show()

            onNodeWithTag(HistoryTags.undo(1)).performClick()

            assertEquals(listOf("undo 1"), taps)
        }

    @Test
    fun `AC-38 says so when the task has not moved`() =
        runComposeUiTest {
            show(state(emptyList()))

            assertEquals(text(Res.string.history_empty), onNodeWithTag(HistoryTags.EMPTY).shownText())
        }

    @Test
    fun `AC-38 the empty words do not show while there are moves`() =
        runComposeUiTest {
            show()

            onNodeWithTag(HistoryTags.EMPTY).assertDoesNotExist()
        }

    @Test
    fun `AC-38 the history can be closed`() =
        runComposeUiTest {
            show()

            assertEquals(text(Res.string.history_close), onNodeWithTag(HistoryTags.CLOSE).shownText())
            onNodeWithTag(HistoryTags.CLOSE).performClick()

            assertEquals(listOf("close"), taps)
        }
}
