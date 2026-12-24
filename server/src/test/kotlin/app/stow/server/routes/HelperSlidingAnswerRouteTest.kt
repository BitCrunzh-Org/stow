package app.stow.server.routes

import app.stow.api.Action
import app.stow.api.OccurrenceOverridesDto
import app.stow.api.PlanSettingsDto
import app.stow.api.RejectReason
import app.stow.api.RejectReason.NOT_ALLOWED
import app.stow.api.RejectReason.NOT_APPLICABLE
import app.stow.api.RejectReason.TASK_NOT_FOUND
import app.stow.api.ReminderSettingsDto
import app.stow.api.RepeatRuleDto
import app.stow.api.SmallerTaskDto
import app.stow.api.TaskDto
import app.stow.api.helper.HelperActivityKind
import app.stow.api.helper.HelperSlidingQuestionDto
import app.stow.domain.CheckInAnswer
import app.stow.domain.CheckInAnswer.KEEP
import app.stow.domain.CheckInAnswer.LET_GO
import app.stow.domain.CheckInAnswer.SMALLER
import app.stow.domain.CheckInKind
import app.stow.domain.FollowUpLevel
import app.stow.domain.OccurrenceStatus
import app.stow.domain.helper.AlertKind
import app.stow.domain.helper.Permission
import app.stow.server.testing.ActionTestSupport.actionJson
import app.stow.server.testing.ActionTestSupport.applied
import app.stow.server.testing.ActionTestSupport.batchJson
import app.stow.server.testing.ActionTestSupport.delete
import app.stow.server.testing.ActionTestSupport.edit
import app.stow.server.testing.ActionTestSupport.rejected
import app.stow.server.testing.ActionTestSupport.results
import app.stow.server.testing.ActionTestSupport.tasks
import app.stow.server.testing.ActionTestSupport.with
import app.stow.server.testing.HelperAlertsServerTest
import app.stow.server.testing.HelperWebTestSupport.send
import app.stow.server.testing.PlanReadTestSupport.stored
import app.stow.server.testing.PlanTestSupport.D
import app.stow.server.testing.PlanTestSupport.at
import app.stow.server.testing.PlanTestSupport.day
import app.stow.server.testing.PlanTestSupport.occurrence
import app.stow.server.testing.PlanTestSupport.planTask
import app.stow.server.testing.PlanTestSupport.settings
import app.stow.server.testing.PlanTestSupport.tick
import app.stow.server.testing.PlanTestSupport.time
import app.stow.server.testing.SessionTestSupport.count
import app.stow.server.testing.SessionTestSupport.query
import app.stow.server.testing.SubtaskTestSupport.shouldApply
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.ApplicationTestBuilder
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.Json
import kotlin.test.Test

/**
 * Spec 005 T-24 on the server: "This one keeps sliding" goes to the helper (AC-39, with AC-10, AC-19, AC-23, AC-29 and
 * AC-40). The list of sliding tasks itself is in `HelperSlidingRouteTest`, the alert in `HelperAlertsRouteTest`.
 *
 * Contract assumed here (for the implementer):
 *
 *     // in ...api.helper: HelperPlan gets, last, `val slidingQuestions: List<HelperSlidingQuestionDto> = emptyList()`
 *     @Serializable
 *     data class HelperSlidingQuestionDto(
 *         val taskId: String,
 *         val repeatDate: LocalDate,   // the time of the task it is about, one of `occurrences`
 *         val date: LocalDate,         // the day the question is kept under: `date` of AnswerCheckIn, as on the phone
 *     )
 *     // app.stow.api; Action.AnswerCheckIn gets, last, `val smaller: SmallerTaskDto? = null`, left out of the JSON
 *     // when it is null
 *     @Serializable
 *     data class SmallerTaskDto(val title: String, val energy: Int)
 *
 * It is a list of its own and not a field of `HelperSlidingDto`, as `sliding` is null without SEE_HISTORY and the
 * permission to answer is enough here. So `POST /api/helper/handled` takes `sliding` with either of the two.
 *
 * `AnswerCheckIn` from a helper does, in its one transaction, both the answer and what the phone does after it in
 * actions of its own. So the helper needs none of the permissions of those actions, and there is no moment in between.
 * The planner runs after LET_GO and SMALLER. From the user it stays only an answer, and `smaller` is ignored.
 *
 * The question about a task is open when its latest `KEEPS_SLIDING` signal has no check-in with the task and the
 * signal's date, the user's level is None, and the time the signal is about still keeps sliding as `HelperPlan.sliding`
 * counts it. A signal has to say which time that is; so `signals` needs a `repeat_date` (the next free migration). For
 * one stored without it, it is the time standing on the signal's date, else the next one that slides.
 *
 * Results for a helper, in this order: `NOT_ALLOWED` without ANSWER_SLIDING; `TASK_NOT_FOUND` for an unknown and a
 * private task alike; `NOT_APPLICABLE` when that question is not open for the helper, when SMALLER has no `smaller`, or
 * when it would raise the energy. `400 invalid_actions` for `smaller` with another answer, a blank title, or energy
 * outside 1 to 3.
 *
 * Readings (where the spec leaves it open, the smallest one):
 * 1. The helper is asked as soon as the level is None and nobody has answered, also about a task that began to slide
 *    at another level. When the level is changed back, the user's phone asks and the helper no longer is.
 * 2. SMALLER and LET_GO are for that one time of a repeating task, and for the task itself when it is a one-off.
 *    Other values changed for that one time stay.
 * 3. An answer or dismissal, by the user or the helper, takes the whole task off `sliding`, until the planner signals
 *    it anew. Today it signals once for a task, so an answered series does not come back.
 * 4. Handled takes the question off the helper's list and leaves it unanswered.
 * 5. The user's activity has one entry for the answer and none for what it did.
 */
class HelperSlidingAnswerRouteTest : HelperAlertsServerTest() {
    private companion object {
        /** The third move puts what was on D here, so it is the date of the question. */
        val ASKED = day(3)
        val ANSWER_ONLY = setOf(Permission.SEE_PLAN, Permission.ANSWER_SLIDING)
        val WEEKLY = RepeatRuleDto.EveryNDays(7)
    }

    private val laundry = planTask("b", energy = 3, title = "Vasketøj", note = "Husk uld")
    private val question = HelperSlidingQuestionDto("b", D, ASKED)
    private val half = SmallerTaskDto("Halvdelen af vasketøjet", 1)

    private fun answer(
        id: String,
        answer: CheckInAnswer?,
        taskId: String = "b",
        date: LocalDate = ASKED,
        smaller: SmallerTaskDto? = null,
    ) = Action.AnswerCheckIn(id, CheckInKind.KEEPS_SLIDING, taskId, date, answer, smaller)

    private suspend fun ApplicationTestBuilder.setLevel(
        user: User,
        level: FollowUpLevel,
    ) = shouldApply(user.token, Action.UpdateReminderSettings("$level-${count("applied_actions")}", reminders(level)))

    private fun reminders(level: FollowUpLevel) = ReminderSettingsDto(followUp = level)

    /** Nobody marks anything, so what can move does so when the day [offset] days after D ends. */
    private suspend fun ApplicationTestBuilder.endDay(
        user: User,
        offset: Int,
        settings: PlanSettingsDto = plan,
    ) {
        clock.setTo(at(day(offset), time(22, 30)))
        tick(user.token, settings)
    }

    /** Alma at level None with [task], which has just moved for the third time, and Bo as her helper. */
    private suspend fun ApplicationTestBuilder.asked(
        permissions: Set<Permission> = ANSWER_ONLY + Permission.SEE_HISTORY,
        task: TaskDto = laundry,
    ): Pair<User, User> {
        val alma = almaWith(plan, task)
        setLevel(alma, FollowUpLevel.NONE)
        val bo = helperFor(alma, permissions)
        (0..2).forEach { endDay(alma, it) }
        withClue("precondition") { occurrence(alma.id, task.id, D).run { date to moveCount } shouldBe (ASKED to 3) }
        return alma to bo
    }

    private suspend fun ApplicationTestBuilder.questionsOf(helper: User) = helperPlan(helper.token).slidingQuestions

    /** The tasks on the list of those that keep sliding, null when the helper may not see it. */
    private suspend fun ApplicationTestBuilder.slidingOf(helper: User): List<String>? {
        val sliding = helperPlan(helper.token).sliding
        return sliding?.map { it.taskId }
    }

    private suspend fun ApplicationTestBuilder.shouldAnswer(
        helper: User,
        answer: Action,
    ) = postAsHelper(helper.token, answer).results() shouldContainExactly listOf(applied(answer.clientActionId))

    /** Refused with [reason], and nothing of the user's is changed. */
    private suspend fun ApplicationTestBuilder.shouldRefuse(
        helper: User,
        reason: RejectReason,
        action: Action,
    ) {
        val before = count("change_log")
        withClue(action) {
            postAsHelper(helper.token, action).results() shouldContainExactly
                listOf(rejected(action.clientActionId, reason))
            count("change_log") shouldBe before
        }
    }

    private suspend fun ApplicationTestBuilder.did(user: User) = activityOf(user).map { it.kind to it.title }

    /** The stored answers, null for a dismissal. */
    private fun answers(): List<String?> = query("SELECT answer FROM check_ins ORDER BY id") { it.getString(1) }

    // ---------------------------------------------------------------- who is asked

    @Test
    fun `AC-39 at None the question comes with the third move and stays about that time when it moves on`() =
        withServer {
            val alma = almaWith(plan, laundry)
            setLevel(alma, FollowUpLevel.NONE)
            val bo = helperFor(alma)
            (0..1).forEach { endDay(alma, it) }
            questionsOf(bo).shouldBeEmpty()

            endDay(alma, 2)
            questionsOf(bo) shouldBe listOf(question)

            endDay(alma, 3)
            withClue("precondition") { occurrence(alma.id, "b", D).date shouldBe day(4) }
            questionsOf(bo) shouldBe listOf(question)
        }

    @Test
    fun `AC-39 the question follows the user's level while nobody has answered it`() =
        withServer {
            val (alma, bo) = asked()
            listOf(FollowUpLevel.LIGHT, FollowUpLevel.DAILY).forEach { level ->
                setLevel(alma, level)
                withClue(level) {
                    questionsOf(bo).shouldBeEmpty()
                    slidingOf(bo) shouldBe listOf("b")
                    shouldRefuse(bo, NOT_APPLICABLE, answer("at-$level", KEEP))
                }
            }
            withClue("the user is still to be asked") { answers().shouldBeEmpty() }

            setLevel(alma, FollowUpLevel.NONE)
            questionsOf(bo) shouldBe listOf(question)
        }

    @Test
    fun `AC-10 AC-39 a helper who may not answer is not asked and cannot answer`() =
        withServer {
            val (_, bo) = asked(Permission.entries.toSet() - Permission.ANSWER_SLIDING)

            questionsOf(bo).shouldBeEmpty()
            slidingOf(bo) shouldBe listOf("b")
            shouldRefuse(bo, NOT_ALLOWED, answer("keep", KEEP))
            shouldRefuse(bo, NOT_ALLOWED, answer("smaller", SMALLER, smaller = half))
            shouldRefuse(bo, NOT_ALLOWED, answer("go", LET_GO))
        }

    @Test
    fun `AC-20 AC-39 the permission to answer is enough also without the move history`() =
        withServer {
            val (alma, bo) = asked(ANSWER_ONLY)
            slidingOf(bo) shouldBe null
            questionsOf(bo) shouldBe listOf(question)

            val body = """{"sliding": [{"taskId": "b", "repeatDate": "$D"}]}"""
            post("/api/helper/handled", bo, body).status shouldBe HttpStatusCode.NoContent

            withClue("AC-23: Handled takes it off the helper's list and answers nothing") {
                questionsOf(bo).shouldBeEmpty()
                answers().shouldBeEmpty()
                did(alma).shouldBeEmpty()
            }
        }

    @Test
    fun `AC-39 of a repeating task only the time that kept sliding is asked about`() =
        withServer {
            val (alma, bo) = asked(task = planTask("r", repeat = WEEKLY))
            execute("UPDATE occurrences SET move_count = 3 WHERE task_id = 'r' AND repeat_date = '${day(7)}'")
            val aboutD = listOf(HelperSlidingQuestionDto("r", D, ASKED))
            questionsOf(bo) shouldBe aboutD
            endDay(alma, 3)
            questionsOf(bo) shouldBe aboutD

            shouldApply(alma.token, Action.MarkDone("done", "r", D))

            questionsOf(bo).shouldBeEmpty()
            withClue("the other time still slides") { slidingOf(bo) shouldBe listOf("r") }
            shouldRefuse(bo, NOT_APPLICABLE, answer("late", LET_GO, "r"))
        }

    @Test
    fun `AC-35 AC-39 when two times of a series reach the limit at once all is about the one that was signalled`() =
        withServer {
            val oneTaskADay = settings(tasksPerDay = 1)
            val alma = almaWith(oneTaskADay, planTask("r", repeat = WEEKLY, energy = 2))
            setLevel(alma, FollowUpLevel.NONE)
            val bo = helperFor(alma)
            // Next week's time is done early, on D too, and is placed first as it takes less energy.
            shouldApply(alma.token, Action.EditOccurrence("light", "r", day(7), energy = 1))
            execute("UPDATE occurrences SET move_count = 2 WHERE task_id = 'r' AND repeat_date <= '${day(7)}'")
            execute("UPDATE occurrences SET planned_date = '$D' WHERE task_id = 'r' AND repeat_date = '${day(7)}'")

            endDay(alma, 0, oneTaskADay)

            withClue("precondition") {
                listOf(D, day(7)).map { time -> occurrence(alma.id, "r", time).run { date to moveCount } } shouldBe
                    listOf(day(2) to 3, day(1) to 3)
            }
            val signals = "SELECT signal_date, repeat_date FROM signals WHERE kind = 'KEEPS_SLIDING'"
            query(signals) { it.getString(1) to it.getString(2) } shouldBe listOf("${day(1)}" to "${day(7)}")
            questionsOf(bo) shouldBe listOf(HelperSlidingQuestionDto("r", day(7), day(1)))
            alertsOf(bo).map { it.kind to it.repeatDate } shouldBe listOf(AlertKind.KEEPS_SLIDING to day(7))
        }

    @Test
    fun `AC-39 a signal that does not say its time is about the next one that slides when none is on its day`() =
        withServer {
            val alma = almaWith(plan, planTask("r", repeat = WEEKLY))
            setLevel(alma, FollowUpLevel.NONE)
            val bo = helperFor(alma, ANSWER_ONLY)
            signalSliding(alma, "r", day(2))

            fun about(time: LocalDate) = listOf(HelperSlidingQuestionDto("r", time, day(2)))
            questionsOf(bo) shouldBe about(D)
            shouldApply(alma.token, Action.MarkDone("done", "r", D))
            questionsOf(bo) shouldBe about(day(7))
            execute("UPDATE occurrences SET move_count = 0 WHERE task_id = 'r' AND repeat_date = '${day(7)}'")
            questionsOf(bo) shouldBe about(day(14))

            shouldAnswer(bo, answer("go", LET_GO, "r", day(2)))
            listOf(day(7), day(14)).map { occurrence(alma.id, "r", it).status } shouldBe
                listOf(OccurrenceStatus.PLANNED, OccurrenceStatus.SKIPPED)
        }

    // ---------------------------------------------------------------- the three answers

    @Test
    fun `AC-39 AC-40 Keep changes nothing in the plan and takes the task off the list`() =
        withServer {
            val (alma, bo) = asked()
            val before = stored(alma.id)

            shouldAnswer(bo, answer("keep", KEEP))

            stored(alma.id).copy(changeLogSeqs = before.changeLogSeqs) shouldBe before
            answers() shouldBe listOf("KEEP")
            did(alma) shouldBe listOf(HelperActivityKind.SLIDING_KEEP to "Vasketøj")
            questionsOf(bo).shouldBeEmpty()
            slidingOf(bo) shouldBe emptyList()
        }

    @Test
    fun `AC-39 AC-40 Make smaller changes the title and energy of a one-off task and nothing else`() =
        withServer {
            val (alma, bo) = asked()
            val before = occurrence(alma.id, "b", D)

            shouldAnswer(bo, answer("smaller", SMALLER, smaller = half))

            tasks.get(alma.id, "b") shouldBe laundry.copy(title = half.title, energy = 1)
            occurrence(alma.id, "b", D) shouldBe before
            did(alma) shouldBe listOf(HelperActivityKind.SLIDING_SMALLER to "Vasketøj")
            questionsOf(bo).shouldBeEmpty()
            slidingOf(bo) shouldBe emptyList()
        }

    @Test
    fun `AC-39 Make smaller on a repeating task is only for that time and keeps what else it has of its own`() =
        withServer {
            val series = planTask("r", repeat = WEEKLY, energy = 3)
            val (alma, bo) = asked(task = series)
            shouldApply(alma.token, Action.EditOccurrence("once", "r", D, title = "Alt", note = "Kun i dag"))
            val before = occurrence(alma.id, "r", D)
            val next = occurrence(alma.id, "r", day(7))

            shouldAnswer(bo, answer("smaller", SMALLER, "r", smaller = SmallerTaskDto("Lidt", 2)))

            val changed = before.overrides?.copy(title = "Lidt", energy = 2)
            occurrence(alma.id, "r", D) shouldBe before.copy(overrides = changed)
            occurrence(alma.id, "r", day(7)) shouldBe next
            tasks.get(alma.id, "r") shouldBe series
        }

    @Test
    fun `AC-39 Make smaller shows for a one-off task whose one time has a title or energy of its own`() {
        val own = listOf(OccurrenceOverridesDto(title = "Alt", note = "Kun i dag"), OccurrenceOverridesDto(energy = 2))
        own.forEach { before ->
            freshDatabase()
            clock.setTo(at(D, time(9)))
            withServer {
                val (alma, bo) = asked()
                val once = Action.EditOccurrence("once", "b", D, before.title, before.energy, note = before.note)
                shouldApply(alma.token, once)

                shouldAnswer(bo, answer("smaller", SMALLER, smaller = half))

                val seen = helperPlan(bo.token).occurrences.single { it.taskId == "b" }
                withClue(before) { seen.overrides shouldBe before.copy(title = half.title, energy = half.energy) }
            }
        }
    }

    @Test
    fun `AC-39 the most energy Make smaller takes is that of the time itself and not of its task`() =
        withServer {
            val (alma, bo) = asked()
            shouldApply(alma.token, Action.EditOccurrence("once", "b", D, energy = 2))
            withClue("the task has 3") {
                shouldRefuse(bo, NOT_APPLICABLE, answer("more", SMALLER, smaller = half.copy(energy = 3)))
            }

            shouldApply(alma.token, edit("light", laundry.copy(energy = 1)))
            withClue("the task has 1") { shouldAnswer(bo, answer("same", SMALLER, smaller = half.copy(energy = 2))) }
        }

    @Test
    fun `AC-39 Make smaller works with an own reminder from before the task got a fixed time`() =
        withServer {
            val (alma, bo) = asked(task = planTask("r", repeat = WEEKLY, energy = 3))
            shouldApply(alma.token, Action.EditOccurrence("remind", "r", D, ownReminder = time(18)))
            shouldApply(alma.token, edit("fixed", planTask("r", time = time(10), repeat = WEEKLY, energy = 3)))
            withClue("precondition") { occurrence(alma.id, "r", D).overrides?.ownReminder shouldBe time(18) }

            shouldAnswer(bo, answer("smaller", SMALLER, "r", smaller = half))

            occurrence(alma.id, "r", D).overrides?.run { title to energy } shouldBe (half.title to half.energy)
        }

    @Test
    fun `AC-39 AC-40 Let go deletes a one-off task and skips only this time of a repeating one`() {
        withServer {
            val (alma, bo) = asked()
            shouldAnswer(bo, answer("go", LET_GO))
            tasks.get(alma.id, "b") shouldBe null
            answers() shouldBe listOf("LET_GO")
            did(alma) shouldBe listOf(HelperActivityKind.SLIDING_LET_GO to "Vasketøj")
        }
        freshDatabase()
        clock.setTo(at(D, time(9)))
        withServer {
            val series = planTask("r", repeat = WEEKLY)
            val (alma, bo) = asked(task = series)
            shouldAnswer(bo, answer("go", LET_GO, "r"))
            tasks.get(alma.id, "r") shouldBe series
            listOf(D, day(7)).map { occurrence(alma.id, "r", it).status } shouldBe
                listOf(OccurrenceStatus.SKIPPED, OccurrenceStatus.PLANNED)
            did(alma) shouldBe listOf(HelperActivityKind.SLIDING_LET_GO to "Task r")
        }
    }

    @Test
    fun `AC-29 AC-39 the plan is made again after Make smaller and Let go`() =
        listOf(answer("smaller", SMALLER, smaller = half), answer("go", LET_GO)).forEach { answer ->
            freshDatabase()
            clock.setTo(at(D, time(9)))
            withServer {
                val (alma, bo) = asked()
                shouldApply(alma.token, Action.AddTask("add", planTask("w", date = ASKED)))
                putOnWaitingList("w")

                shouldAnswer(bo, answer)

                withClue(answer) { occurrence(alma.id, "w", ASKED).status shouldBe OccurrenceStatus.PLANNED }
            }
        }

    // ---------------------------------------------------------------- no more than that

    @Test
    fun `AC-39 Make smaller cannot change another field or raise the energy`() =
        withServer {
            val (alma, bo) = asked()
            shouldRefuse(bo, NOT_APPLICABLE, answer("nothing", SMALLER))
            shouldApply(alma.token, edit("light", laundry.copy(energy = 2)))
            shouldRefuse(bo, NOT_APPLICABLE, answer("more", SMALLER, smaller = SmallerTaskDto("Mere", 3)))
            questionsOf(bo) shouldBe listOf(question)

            val more =
                """{"title": "Lidt", "energy": 1, "date": "2027-01-01", "note": "x", "private": true}"""
            val json = actionJson(answer("sly", SMALLER, smaller = half)).with("smaller", Json.parseToJsonElement(more))
            val sent = send(HttpMethod.Post, HELPER_ACTIONS, batchJson(listOf(json)), bearer = bo.token)

            sent.results() shouldContainExactly listOf(applied("sly"))
            tasks.get(alma.id, "b") shouldBe laundry.copy(title = "Lidt", energy = 1)
        }

    @Test
    fun `AC-29 AC-39 a smaller task that is none or belongs to another answer gets 400`() =
        withServer {
            val (_, bo) = asked()
            val bad =
                listOf(
                    answer("1", KEEP, smaller = half),
                    answer("2", LET_GO, smaller = half),
                    answer("3", null, smaller = half),
                    answer("4", SMALLER, smaller = half.copy(title = " ")),
                    answer("5", SMALLER, smaller = half.copy(energy = 0)),
                    answer("6", SMALLER, smaller = half.copy(energy = 4)),
                )
            bad.forEach { withClue(it) { postAsHelper(bo.token, it).status shouldBe HttpStatusCode.BadRequest } }
            questionsOf(bo) shouldBe listOf(question)
        }

    @Test
    fun `AC-10 AC-39 the question gives no other right to its task and none to others`() =
        withServer {
            val (alma, bo) = asked()
            val hidden = planTask("p", date = ASKED).copy(private = true)
            shouldApply(alma.token, Action.AddTask("c", planTask("c", date = ASKED)), Action.AddTask("p", hidden))
            execute("UPDATE occurrences SET move_count = 3")
            signalSliding(alma, "p", ASKED)

            shouldRefuse(bo, NOT_ALLOWED, edit("edit", laundry.copy(title = "Ny")))
            shouldRefuse(bo, NOT_ALLOWED, delete("delete", "b"))
            shouldRefuse(bo, NOT_ALLOWED, Action.MarkSkipped("skip", "b", D))
            shouldRefuse(bo, NOT_APPLICABLE, answer("not-asked", LET_GO, "c"))
            shouldRefuse(bo, NOT_APPLICABLE, answer("other-day", LET_GO, date = day(2)))
            shouldRefuse(bo, TASK_NOT_FOUND, answer("private", LET_GO, "p"))
            shouldRefuse(bo, TASK_NOT_FOUND, answer("unknown", LET_GO, "no-such-id"))
            questionsOf(bo) shouldBe listOf(question)
        }

    @Test
    fun `AC-17 AC-19 a question about a task that is made private is gone and is back when it is shared`() =
        withServer {
            val (alma, bo) = asked()
            shouldApply(alma.token, edit("hide", laundry.copy(private = true)))
            questionsOf(bo).shouldBeEmpty()
            shouldRefuse(bo, TASK_NOT_FOUND, answer("hidden", KEEP))

            shouldApply(alma.token, edit("show", laundry))
            questionsOf(bo) shouldBe listOf(question)
        }

    // ---------------------------------------------------------------- asked once

    @Test
    fun `AC-29 AC-39 a second answer changes nothing and is told so while a repeat gets the first result`() =
        withServer {
            val (alma, bo) = asked()
            shouldAnswer(bo, answer("keep", KEEP))

            shouldRefuse(bo, NOT_APPLICABLE, answer("again", LET_GO))
            val before = count("change_log")
            shouldAnswer(bo, answer("keep", KEEP))
            count("change_log") shouldBe before

            withClue("nor does the user's phone, if it asked before it heard") {
                shouldApply(alma.token, answer("phone", LET_GO))
                answers() shouldBe listOf("KEEP")
                did(alma).size shouldBe 1
            }
        }

    @Test
    fun `AC-39 what the user has answered or dismissed is not asked again at None`() =
        listOf(KEEP, SMALLER, null).forEach { users ->
            freshDatabase()
            clock.setTo(at(D, time(9)))
            withServer {
                val (alma, bo) = asked()
                setLevel(alma, FollowUpLevel.LIGHT)
                shouldApply(alma.token, answer("user", users, smaller = half.takeIf { users == SMALLER }))
                withClue("the user's own answer is only kept") { tasks.get(alma.id, "b") shouldBe laundry }
                setLevel(alma, FollowUpLevel.NONE)

                withClue(users) {
                    questionsOf(bo).shouldBeEmpty()
                    slidingOf(bo) shouldBe emptyList()
                    shouldRefuse(bo, NOT_APPLICABLE, answer("helper", LET_GO))
                    answers() shouldBe listOf(users?.name)
                }
            }
        }

    @Test
    fun `AC-23 AC-39 an answered task stays off the list when it moves on until the planner signals it again`() =
        withServer {
            val (alma, bo) = asked()
            shouldAnswer(bo, answer("keep", KEEP))
            endDay(alma, 3)
            withClue("precondition") { occurrence(alma.id, "b", D).date shouldBe day(4) }
            slidingOf(bo) shouldBe emptyList()

            signalSliding(alma, "b", day(4))

            slidingOf(bo) shouldBe listOf("b")
            questionsOf(bo) shouldBe listOf(question.copy(date = day(4)))
        }

    @Test
    fun `AC-39 the question is gone with what it was about`() =
        withServer {
            val (alma, bo) = asked()
            shouldApply(alma.token, Action.MarkSkipped("skip", "b", D))
            questionsOf(bo).shouldBeEmpty()
            shouldRefuse(bo, NOT_APPLICABLE, answer("skipped", LET_GO))

            shouldApply(alma.token, delete("delete", "b"))
            shouldRefuse(bo, TASK_NOT_FOUND, answer("deleted", LET_GO))
        }
}
