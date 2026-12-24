package app.stow.client.helper

import app.stow.api.OccurrenceOverridesDto
import app.stow.api.helper.HandledRequest
import app.stow.api.helper.HandledTaskDto
import app.stow.api.helper.HelperAlertDto
import app.stow.api.helper.HelperPlan
import app.stow.api.helper.HelperSlidingDto
import app.stow.api.helper.HelperSlidingQuestionDto
import app.stow.api.helper.HelperWaitingDto
import app.stow.client.helper.HelperPlanFixtures.TODAY
import app.stow.client.helper.HelperPlanFixtures.TOMORROW
import app.stow.client.helper.HelperPlanFixtures.occurrence
import app.stow.client.helper.HelperPlanFixtures.plan
import app.stow.client.helper.HelperPlanFixtures.task
import app.stow.domain.Now
import app.stow.domain.helper.AlertEnd
import app.stow.domain.helper.AlertKind
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Instant

/**
 * Slice 005 T-21, first part (AC-23, AC-36, AC-20): what Attention lists, worked out from [HelperPlan] alone.
 *
 * API chosen here, in `app.stow.client.helper`; the request and `HelperPlan.sliding` are described on the server's
 * `HelperHandledRouteTest` and `HelperSlidingRouteTest`:
 * - `HelperAttentionView.rows(plan: HelperPlan): List<HelperAttentionRow>`, empty when nothing needs the helper
 * - `sealed interface HelperAttentionRow` with `taskId: String`, `repeatDate: LocalDate`, `title: String` and
 *   `handled: HandledRequest`, which is what to send to take the whole row off the list. Its rows are
 *   - `Open(alert: HelperAlertDto, handled)`: an open alert
 *   - `Waiting(taskId, repeatDate, title, waitingSince: LocalDateTime?, handled)`
 *   - `Sliding(taskId, repeatDate, title, date: LocalDate, time: LocalTime?, moves: Int, handled)`
 *   - `Done(alert: HelperAlertDto, handled)`: a closed alert that reads "Udført kl. 10.35", by its `closedAt`
 * - T-24 (AC-39): every row has `question: HelperSlidingQuestionDto?`, the question on it that is the helper's to
 *   answer. It is the last field of `Open` and `Sliding`, null by default, and always null on the other two.
 *   `Sliding.moves` becomes `Int?`
 *
 * Readings:
 * - A question belongs to the open Keeps sliding alert or else the sliding task of the same time. When the helper sees
 *   neither, as without the move history, it makes a `Sliding` row by itself, without the number of moves. Handled on
 *   any of them names the sliding task too, so that the question goes with the row.
 * - The order is open alerts, newest first; waiting tasks, longest first, as in the Tasks area; sliding tasks, the
 *   next to come first; and last the closed alerts, the latest closed first. Ids settle what is equal.
 * - Of the closed alerts only those whose task was marked done are listed. The spec has words for these alone, and the
 *   others (moved, got a place, skipped and so on) need nothing.
 * - An open Waiting alert and the waiting task for the same time are one row, the alert's; so are an open Keeps sliding
 *   alert and the sliding task. Marking it Handled marks both. Other alerts say something else and are their own rows.
 * - An alert keeps the title it was made with. The others have the title for that time of the task.
 * - What the helper may not see is null in the plan and gives no rows.
 */
class HelperAttentionViewTest {
    private val yesterday = LocalDate(2026, 12, 13)

    private fun at(minute: Int) = Instant.fromEpochSeconds(1_797_240_000L + minute * 60)

    private fun alert(
        id: Long,
        kind: AlertKind = AlertKind.LATE,
        taskId: String = "a",
        madeAt: Instant = at(0),
        repeatDate: LocalDate = TODAY,
    ) = HelperAlertDto(id, kind, taskId, repeatDate, title = "Alert $taskId", madeAt = madeAt)

    private fun HelperAlertDto.closed(
        at: Instant,
        end: AlertEnd = AlertEnd.DONE,
    ) = copy(closedAt = at, end = end)

    private fun waiting(
        taskId: String,
        since: LocalDateTime? = null,
        handled: Boolean = false,
        overrides: OccurrenceOverridesDto? = null,
    ) = HelperWaitingDto(taskId, TODAY, since, overrides, handled)

    private fun named(taskId: String) = listOf(HandledTaskDto(taskId, TODAY))

    /** Tasks "a" to "e", all planned for today, with [alerts], [waiting] and [sliding]. */
    private fun planWith(
        alerts: List<HelperAlertDto>? = emptyList(),
        waiting: List<HelperWaitingDto>? = emptyList(),
        sliding: List<HelperSlidingDto>? = emptyList(),
    ): HelperPlan =
        plan(listOf("a", "b", "c", "d", "e").map { task(it) })
            .copy(alerts = alerts, waiting = waiting, sliding = sliding)

    private fun rows(plan: HelperPlan) = HelperAttentionView.rows(plan)

    /** Each row as its kind and its task. */
    private fun briefly(plan: HelperPlan) = rows(plan).map { "${it::class.simpleName} ${it.taskId}" }

    @Test
    fun `AC-23 each kind has its row with what it says and what marks it Handled`() {
        val open = alert(1)
        val done = alert(2, taskId = "b").closed(at(5))
        val since = LocalDateTime(2026, 12, 13, 22, 0)
        val plan =
            planWith(
                alerts = listOf(done, open),
                waiting = listOf(waiting("c", since)),
                sliding = listOf(HelperSlidingDto("d", TODAY, moves = 4)),
            )

        val expected =
            listOf(
                HelperAttentionRow.Open(open, HandledRequest(alerts = listOf(1))),
                HelperAttentionRow.Waiting("c", TODAY, "Title c", since, HandledRequest(waiting = named("c"))),
                HelperAttentionRow.Sliding(
                    taskId = "d",
                    repeatDate = TODAY,
                    title = "Title d",
                    date = TODAY,
                    time = null,
                    moves = 4,
                    handled = HandledRequest(sliding = named("d")),
                ),
                HelperAttentionRow.Done(done, HandledRequest(alerts = listOf(2))),
            )
        assertEquals(expected, rows(plan))
    }

    @Test
    fun `AC-23 with nothing that needs the helper the list is empty`() {
        assertEquals(emptyList(), rows(planWith()))
    }

    @Test
    fun `AC-20 what the helper may not see gives no rows`() {
        val alerts = listOf(alert(1))
        val waiting = listOf(waiting("b"))
        val sliding = listOf(HelperSlidingDto("c", TODAY, 3))

        assertEquals(listOf("Open a"), briefly(planWith(alerts, waiting = null, sliding = null)))
        assertEquals(listOf("Waiting b", "Sliding c"), briefly(planWith(alerts = null, waiting, sliding)))
        assertEquals(emptyList(), briefly(planWith(alerts = null, waiting = null, sliding = null)))
    }

    @Test
    fun `AC-23 the order does not depend on how the plan lists them`() {
        val alerts =
            listOf(
                alert(1, taskId = "a", madeAt = at(1)),
                alert(2, taskId = "b", madeAt = at(2)),
                alert(3, taskId = "c", madeAt = at(2)),
                alert(4, taskId = "d", madeAt = at(0)).closed(at(9)),
                alert(5, taskId = "e", madeAt = at(3)).closed(at(8)),
            )
        val waiting =
            listOf(
                waiting("a", LocalDateTime(2026, 12, 13, 12, 0)),
                waiting("b", LocalDateTime(2026, 12, 12, 12, 0)),
                waiting("d"),
                waiting("c", LocalDateTime(2026, 12, 13, 12, 0)),
            )
        val shown = listOf("Open c", "Open b", "Open a", "Waiting b", "Waiting a", "Waiting c", "Waiting d")
        val expected = shown + listOf("Done d", "Done e")

        assertEquals(expected, briefly(planWith(alerts, waiting)))
        assertEquals(expected, briefly(planWith(alerts.reversed(), waiting.reversed())))
    }

    @Test
    fun `AC-23 of the sliding tasks the next to come is first`() {
        val tasks = listOf(task("a", LocalTime(16, 0)), task("b"), task("c", LocalTime(9, 0)), task("d"), task("e"))
        val occurrences = tasks.map { occurrence(it).copy(date = if (it.id == "a") TOMORROW else TODAY) }
        val sliding = tasks.map { HelperSlidingDto(it.id, TODAY, 3) }
        val plan = plan(tasks, occurrences)
        val expected = listOf("c", "b", "d", "e", "a").map { "Sliding $it" }

        assertEquals(expected, briefly(plan.copy(sliding = sliding)))
        assertEquals(expected, briefly(plan.copy(sliding = sliding.reversed())))
        val last = assertIs<HelperAttentionRow.Sliding>(rows(plan.copy(sliding = sliding)).last())
        assertEquals(TOMORROW to LocalTime(16, 0), last.date to last.time)
    }

    @Test
    fun `AC-23 a waiting task with an open alert is one row and marking it marks both`() {
        val alert = alert(7, AlertKind.WAITING)

        val row = rows(planWith(listOf(alert), waiting = listOf(waiting("a")))).single()

        val both = HandledRequest(alerts = listOf(7), waiting = named("a"))
        assertEquals<HelperAttentionRow>(HelperAttentionRow.Open(alert, both), row)
    }

    @Test
    fun `AC-23 a sliding task with an open alert is one row and marking it marks both`() {
        val alert = alert(7, AlertKind.KEEPS_SLIDING)

        val row = rows(planWith(listOf(alert), sliding = listOf(HelperSlidingDto("a", TODAY, 3)))).single()

        val both = HandledRequest(alerts = listOf(7), sliding = named("a"))
        assertEquals<HelperAttentionRow>(HelperAttentionRow.Open(alert, both), row)
    }

    private fun asked(
        taskId: String,
        repeatDate: LocalDate = TODAY,
    ) = HelperSlidingQuestionDto(taskId, repeatDate, date = yesterday)

    @Test
    fun `AC-39 the question is on the row of its own time and on no other`() {
        val alerts = listOf(alert(7, AlertKind.KEEPS_SLIDING, "b"), alert(6, AlertKind.LATE, "b"))
        val sliding = listOf("a", "b", "c").map { HelperSlidingDto(it, TODAY, 3) }
        val plan = planWith(alerts, waiting = listOf(waiting("d")), sliding = sliding)
        val questions = listOf(asked("a"), asked("b"), asked("c", yesterday))

        val rows = rows(plan.copy(slidingQuestions = questions))

        assertEquals(rows(plan).map { it.handled }, rows.map { it.handled })
        val withQuestion = rows.filter { it.question != null }
        assertEquals(listOf(alerts.first().id), withQuestion.mapNotNull { (it as? HelperAttentionRow.Open)?.alert?.id })
        assertEquals(listOf(asked("b"), asked("a")), withQuestion.map { it.question })
    }

    @Test
    fun `AC-39 AC-20 a question has a row also when the helper sees neither moves nor alerts`() {
        val plan = planWith(alerts = null, waiting = null, sliding = null).copy(slidingQuestions = listOf(asked("a")))

        val row = assertIs<HelperAttentionRow.Sliding>(rows(plan).single())

        assertEquals("Title a", row.title)
        assertEquals(null, row.moves)
        assertEquals(asked("a"), row.question)
        assertEquals(HandledRequest(sliding = named("a")), row.handled)

        val alert = alert(7, AlertKind.KEEPS_SLIDING)
        val both = HandledRequest(alerts = listOf(7), sliding = named("a"))
        assertEquals(
            listOf<HelperAttentionRow>(HelperAttentionRow.Open(alert, both, asked("a"))),
            rows(plan.copy(alerts = listOf(alert))),
        )
    }

    @Test
    fun `AC-23 only the alert that says the same about the same time takes the place of the task`() {
        val sliding = listOf(HelperSlidingDto("b", TODAY, 3))
        val otherKinds = listOf(alert(1, AlertKind.LATE), alert(2, AlertKind.DONE_BY_AT_RISK, "b"))
        val otherTime = alert(3, AlertKind.WAITING, repeatDate = yesterday)

        assertEquals(
            listOf("Open b", "Open a", "Waiting a", "Sliding b"),
            briefly(planWith(otherKinds, listOf(waiting("a")), sliding)),
        )
        assertEquals(listOf("Open a", "Waiting a"), briefly(planWith(listOf(otherTime), listOf(waiting("a")))))
    }

    @Test
    fun `AC-36 a waiting task that waits again after its first alert closed has its own row`() {
        val placed = alert(1, AlertKind.WAITING).closed(at(4), AlertEnd.PLACED)

        assertEquals(listOf("Waiting a"), briefly(planWith(listOf(placed), waiting = listOf(waiting("a")))))
    }

    @Test
    fun `AC-36 of the closed alerts only those of a task marked done are listed`() {
        AlertEnd.entries.forEach { end ->
            val rows = briefly(planWith(listOf(alert(1).closed(at(3), end))))

            assertEquals(if (end == AlertEnd.DONE) listOf("Done a") else emptyList(), rows, "$end")
        }
    }

    @Test
    fun `AC-23 a Handled waiting task is not in Attention and still in the Tasks area`() {
        val plan = planWith(waiting = listOf(waiting("a", handled = true), waiting("b")))

        assertEquals(listOf("Waiting b"), briefly(plan))
        val now = Now(TODAY, LocalTime(9, 0))
        assertEquals(
            setOf("a", "b"),
            HelperTasksView
                .lists(plan, now)
                .waiting
                ?.map { it.task.id }
                ?.toSet(),
        )
        val withAlert = plan.copy(alerts = listOf(alert(1, AlertKind.WAITING)))
        assertEquals(listOf("Open a", "Waiting b"), briefly(withAlert), "the alert itself is not Handled")
    }

    @Test
    fun `AC-23 rows have the title for that time and an alert the one it was made with`() {
        val changed = OccurrenceOverridesDto(title = "Kun halvdelen")
        val base = planWith(listOf(alert(1, taskId = "c")), listOf(waiting("a", overrides = changed)))
        val occurrences = base.occurrences.map { if (it.taskId == "b") it.copy(overrides = changed) else it }
        val plan = base.copy(occurrences = occurrences, sliding = listOf(HelperSlidingDto("b", TODAY, 3)))

        assertEquals(listOf("Alert c", "Kun halvdelen", "Kun halvdelen"), rows(plan).map { it.title })
    }

    @Test
    fun `AC-17 a row about a task that is not in the plan is left out`() {
        val plan = planWith(waiting = listOf(waiting("gone")), sliding = listOf(HelperSlidingDto("gone", TODAY, 3)))

        assertTrue(rows(plan).isEmpty())
    }
}
