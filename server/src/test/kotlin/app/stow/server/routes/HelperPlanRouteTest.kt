package app.stow.server.routes

import app.stow.api.Action
import app.stow.api.BusyBlockDto
import app.stow.api.MoveTargetDto
import app.stow.api.OccurrenceOverridesDto
import app.stow.api.StowJson
import app.stow.api.TaskDto
import app.stow.api.ViewSettingsDto
import app.stow.api.helper.DayLevelDto
import app.stow.api.helper.HelperDayDto
import app.stow.api.helper.HelperMoveReasonDto
import app.stow.api.helper.HelperMoveReasonKind
import app.stow.domain.CheckInAnswer
import app.stow.domain.CheckInKind
import app.stow.domain.IfNotDone
import app.stow.domain.OccurrenceStatus
import app.stow.domain.helper.Permission
import app.stow.server.testing.ActionTestSupport.add
import app.stow.server.testing.ActionTestSupport.edit
import app.stow.server.testing.HelperServerTest
import app.stow.server.testing.PlanTestSupport.D
import app.stow.server.testing.PlanTestSupport.at
import app.stow.server.testing.PlanTestSupport.day
import app.stow.server.testing.PlanTestSupport.planTask
import app.stow.server.testing.PlanTestSupport.settings
import app.stow.server.testing.PlanTestSupport.time
import app.stow.server.testing.SubtaskTestSupport.shouldApply
import app.stow.server.testing.SubtaskTestSupport.withSubtasks
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import kotlinx.datetime.DayOfWeek
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test

/**
 * Spec 005 T-4: `GET /api/helper/plan`, everything a helper gets of the plan
 * (AC-17 to AC-20). The contract is on `HelperServerTest`; who gets it at all
 * is in `HelperGateTest`, and `HelperPrivateMarkerTest` looks for private text.
 *
 * It is 09:00 on day D, Tuesday 15 December 2026, in Copenhagen.
 */
class HelperPlanRouteTest : HelperServerTest() {
    private fun privateTask(
        id: String,
        energy: Int = 1,
    ): TaskDto = planTask(id, energy = energy).copy(private = true)

    private fun busy(
        title: String,
        private: Boolean,
    ) = BusyBlockDto(DayOfWeek.entries, time(20), time(21), 0, 0, emptyList(), title, private)

    private fun HttpResponse.etag(): String = headers[HttpHeaders.ETag].shouldNotBeNull()

    // ---------------------------------------------------------------- AC-17

    @Test
    fun `AC-17 a helper gets the shared tasks and their occurrences and no private ones`() =
        withServer {
            val shared = planTask("s", title = "Vasketøj", note = "Farvet", time = time(16))
            val user = signedIn(plan, shared, privateTask("p"))
            shouldApply(user.token, Action.EditOccurrence("e", "s", D, title = "Kun håndklæder"))
            val view = ViewSettingsDto(calendarOn = false)
            shouldApply(user.token, Action.UpdateViewSettings("v", view))

            val answer = helperPlan(helperOf(user))

            answer.today shouldBe D
            answer.permissions.toSet() shouldBe SEE_ONLY
            answer.viewSettings shouldBe view
            val task = answer.tasks.single()
            listOf(task.id, task.title, task.note, task.time) shouldBe listOf("s", "Vasketøj", "Farvet", time(16))
            val occurrence = answer.occurrences.single()
            listOf(occurrence.taskId, occurrence.repeatDate, occurrence.date) shouldBe listOf("s", D, D)
            occurrence.status shouldBe OccurrenceStatus.PLANNED
            occurrence.moved shouldBe false
            occurrence.overrides shouldBe OccurrenceOverridesDto(title = "Kun håndklæder")
        }

    /** A field added to an answer later must be added here too, after asking whether it can hold private content. */
    @Test
    fun `AC-17 the answer holds exactly the agreed fields`() =
        withServer {
            val user =
                signedIn(
                    plan.copy(busy = listOf(busy("Arbejde", private = false))),
                    withSubtasks(planTask("s"), "Trin"),
                    planTask("w"),
                    planTask("x"),
                    planTask("n").copy(ifNotDone = IfNotDone.TELL_HELPER),
                )
            val helper = helperOf(user, SEE_ONLY + Permission.GET_ALERTS + Permission.ANSWER_SLIDING)
            shouldApply(user.token, Action.AnswerCheckIn("no", CheckInKind.APPOINTMENT, "n", D, CheckInAnswer.NO))
            putOnWaitingList("w")
            putOnExpiredList("x", day(-1))
            storeMadeRoomMove(user, "s", madeRoomFor = "w")
            askAboutSliding(user, "s")

            val json = StowJson.parseToJsonElement(getPlan(helper).bodyAsText()).jsonObject

            fun fieldsOf(list: String) = ((json.getValue(list) as JsonArray).first() as JsonObject).keys
            json.keys shouldBe
                (
                    "today permissions tasks occurrences days busy waiting moves expired viewSettings planSettings " +
                        "reminderSettings statistics alerts sliding alertSettings toTell askFirst " +
                        "proposals slidingQuestions"
                ).split(" ").toSet()
            fieldsOf("tasks") shouldBe
                TaskDto.serializer().descriptor.let { type ->
                    (0 until type.elementsCount).map(type::getElementName).toSet() -
                        setOf("private", "addedBy")
                } + "addedByHelper"
            fieldsOf("occurrences") shouldBe
                "taskId repeatDate date time status moved notMoved overrides subtasksDone".split(" ").toSet()
            fieldsOf("days") shouldBe
                "date energy energyLimit privateEnergy tasks taskLimit privateTasks level".split(" ").toSet()
            fieldsOf("busy") shouldBe
                "days start end energy restAfterMinutes pauses title mayChange".split(" ").toSet()
            fieldsOf("waiting") shouldBe
                "taskId repeatDate waitingSince overrides handled subtasksDone".split(" ").toSet()
            fieldsOf("sliding") shouldBe "taskId repeatDate moves".split(" ").toSet()
            fieldsOf("slidingQuestions") shouldBe "taskId repeatDate date".split(" ").toSet()
            fieldsOf("expired") shouldBe "taskId repeatDate date reason overrides subtasksDone".split(" ").toSet()
            fieldsOf("statistics") shouldBe "taskId date done moves".split(" ").toSet()
            fieldsOf("alerts") shouldBe
                "id kind taskId repeatDate date time doneBy title madeAt closedAt end".split(" ").toSet()
            json.getValue("alertSettings").jsonObject.keys shouldBe
                "email browser daily quietStart quietEnd".split(" ").toSet()
            fieldsOf("moves") shouldBe "id taskId fromDate fromTime to reason actor madeAt".split(" ").toSet()
        }

    @Test
    fun `AC-17 a move that made room for a private or deleted task says only another task`() =
        withServer {
            val user = signedIn(plan, planTask("s"), planTask("other"), privateTask("p"))
            storeMadeRoomMove(user, "s", madeRoomFor = "other")
            storeMadeRoomMove(user, "s", madeRoomFor = "p")
            storeMadeRoomMove(user, "s", madeRoomFor = "deleted")
            storeMadeRoomMove(user, "p", madeRoomFor = "s")

            val moves = helperPlan(helperOf(user)).moves.shouldNotBeNull()

            moves.map { it.taskId } shouldContainExactly listOf("s", "s", "s")
            moves.map { it.to }.toSet() shouldBe setOf(MoveTargetDto.Slot(day(1), null))
            moves.map { it.reason } shouldContainExactly
                listOf(
                    HelperMoveReasonDto(HelperMoveReasonKind.MADE_ROOM_FOR, taskId = "other"),
                    HelperMoveReasonDto(HelperMoveReasonKind.MADE_ROOM_FOR, taskId = null),
                    HelperMoveReasonDto(HelperMoveReasonKind.MADE_ROOM_FOR, taskId = null),
                )
        }

    @Test
    fun `AC-17 a private busy block has its time but no title`() =
        withServer {
            val blocks = listOf(busy("Terapi", private = true), busy("Arbejde", private = false))
            val user = signedIn(plan.copy(busy = blocks))

            val answer = helperPlan(helperOf(user)).busy

            answer.map { it.title } shouldContainExactly listOf(null, "Arbejde")
            answer.map { it.start }.toSet() shouldBe setOf(time(20))
        }

    @Test
    fun `AC-17 a changed private text shows in neither the answer nor its ETag`() =
        withServer {
            val user = signedIn(plan, planTask("s"), privateTask("p"))
            val helper = helperOf(user)
            val before = getPlan(helper)

            shouldApply(user.token, edit("e", privateTask("p").copy(title = "Ny titel", note = "Ny note")))

            val after = getPlan(helper)
            after.bodyAsText() shouldBe before.bodyAsText()
            after.etag() shouldBe before.etag()
        }

    @Test
    fun `AC-17 the plan is only that of the user the helper is connected to`() =
        withServer {
            val user = signedIn(plan, planTask("s"))
            signedIn(plan, planTask("stranger"), email = "bob@example.test")
            val helper = helperOf(user)
            shouldApply(helper, Action.UpdatePlanSettings("own", plan), add("own-task", planTask("own")))

            helperPlan(helper).tasks.map { it.id } shouldContainExactly listOf("s")
        }

    // ---------------------------------------------------------------- AC-18

    @Test
    fun `AC-18 each day shows its load against capacity with the private share`() =
        withServer {
            val eightPointsSixTasks = settings(energyPerDay = 8, tasksPerDay = 6, lookAheadDays = 14)
            val user =
                signedIn(
                    eightPointsSixTasks,
                    planTask("a", energy = 3),
                    planTask("b", energy = 2),
                    privateTask("p", energy = 2),
                )

            val days = helperPlan(helperOf(user)).days

            days.map { it.date } shouldContainExactly (0..14).map(::day)
            // Without the private task the day would be 5 of 8 points and have room left.
            days[0] shouldBe
                HelperDayDto(
                    date = D,
                    energy = 7,
                    energyLimit = 8,
                    privateEnergy = 2,
                    tasks = 3,
                    taskLimit = 6,
                    privateTasks = 1,
                    level = DayLevelDto.FULL,
                )
            days[1] shouldBe HelperDayDto(day(1), 0, 8, 0, 0, 6, 0, DayLevelDto.ROOM_LEFT)
        }

    @Test
    fun `AC-18 before the user has plan settings there are no days`() =
        withServer {
            val user = signedIn(plan)
            execute("DELETE FROM plan_settings")

            val answer = helperPlan(helperOf(user))

            answer.days.shouldBeEmpty()
            answer.busy.shouldBeEmpty()
        }

    // ---------------------------------------------------------------- AC-19

    @Test
    fun `AC-19 a task made private is gone from the next answer and back when it is shared again`() =
        withServer {
            val task = planTask("s", title = "Skiftende opgave", energy = 2)
            val user = signedIn(plan, task, planTask("other"))
            shouldApply(user.token, Action.MoveByHand("m", "s", D, day(1), null))
            storeMadeRoomMove(user, "other", madeRoomFor = "s")
            val helper = helperOf(user)
            val shared = getPlan(helper)
            shared.plan().tasks.map { it.id } shouldContainExactlyInAnyOrder listOf("s", "other")

            shouldApply(user.token, edit("hide", task.copy(private = true)))

            val hidden = getPlan(helper, ifNoneMatch = shared.etag())
            val answer = hidden.plan()
            answer.tasks.map { it.id } shouldContainExactly listOf("other")
            answer.occurrences.map { it.taskId } shouldContainExactly listOf("other")
            answer.moves.shouldNotBeNull().map { it.taskId to it.reason.taskId } shouldContainExactly
                listOf("other" to null)
            answer.days[1].privateEnergy shouldBe 2
            hidden.bodyAsText() shouldNotContain "Skiftende"

            shouldApply(user.token, edit("show", task))

            val again = helperPlan(helper)
            again.tasks.map { it.id } shouldContainExactlyInAnyOrder listOf("s", "other")
            again.occurrences.single { it.taskId == "s" }.moved shouldBe true
            again.moves.shouldNotBeNull().map { it.taskId } shouldContainExactlyInAnyOrder listOf("s", "other")
        }

    // ---------------------------------------------------------------- AC-20

    @Test
    fun `AC-20 with the history permission the answer has shared waiting tasks and moves`() =
        withServer {
            val user = signedIn(plan, planTask("w"), privateTask("p"), planTask("s"))
            putOnWaitingList("w")
            putOnWaitingList("p")
            storeMadeRoomMove(user, "s", madeRoomFor = "w")

            val answer = helperPlan(helperOf(user))

            answer.waiting.shouldNotBeNull().map { it.taskId } shouldContainExactly listOf("w")
            answer.moves.shouldNotBeNull().map { it.taskId } shouldContainExactly listOf("s")
            answer.occurrences.map { it.taskId } shouldContainExactly listOf("s")
        }

    @Test
    fun `AC-20 taking the history permission away takes waiting tasks and moves out of the next answer`() =
        withServer {
            val user = signedIn(plan, planTask("w"), planTask("s"))
            putOnWaitingList("w")
            storeMadeRoomMove(user, "s", madeRoomFor = "w")
            val helper = helperOf(user)
            val before = getPlan(helper)
            before.bodyAsText() shouldContain "MADE_ROOM_FOR"

            execute("UPDATE helper_connections SET permissions = 'SEE_PLAN'")

            val after = getPlan(helper, ifNoneMatch = before.etag())
            val answer = after.plan()
            answer.permissions.toSet() shouldBe WITHOUT_HISTORY
            answer.waiting shouldBe null
            answer.moves shouldBe null
            answer.occurrences.map { it.taskId } shouldContainExactly listOf("s")
            listOf("WAITING", "MADE_ROOM_FOR").forEach { after.bodyAsText() shouldNotContain it }
        }

    /** So "Alle" can show it. Nothing tells that the other one waits (AC-20). */
    @Test
    fun `AC-27 a task moved to a day after the look-ahead limit is told and one that waits is not`() =
        withServer {
            val moved = listOf(planTask("far"), planTask("w"), privateTask("p"))
            val user = signedIn(settings(lookAheadDays = 14), *moved.toTypedArray())
            moved.forEach { shouldApply(user.token, Action.MoveByHand("m-${it.id}", it.id, D, day(20), null)) }
            putOnWaitingList("w")

            val response = getPlan(helperOf(user, WITHOUT_HISTORY))

            val answer = response.plan()
            answer.occurrences.map { it.taskId to it.date } shouldContainExactly listOf("far" to day(20))
            answer.waiting shouldBe null
            response.bodyAsText() shouldNotContain "WAITING"
            answer.days.last().date shouldBe day(14)
        }

    /** Reading: *Helpers* names statistics, move history and the waiting list, so the expired list needs none of it. */
    @Test
    fun `AC-27 without the history permission the answer still has the shared expired tasks and why`() =
        withServer {
            val shared = listOf("late", "near", "arrived", "edge", "old").map { planTask(it) }
            val user = signedIn(plan, *shared.toTypedArray(), privateTask("p"))
            shouldApply(user.token, Action.EditOccurrence("e", "late", D, title = "Kun denne gang"))
            putOnExpiredList("late", day(-1))
            putOnExpiredList("near", day(-2), OccurrenceStatus.CANCELLED)
            putOnExpiredList("arrived", day(-3), OccurrenceStatus.CANCELLED)
            putOnExpiredList("edge", day(-30))
            putOnExpiredList("old", day(-31))
            putOnExpiredList("p", day(-1))
            execute(
                "INSERT INTO moves (account_id, task_id, from_date, to_kind, reason, reason_date, actor, made_at) " +
                    "VALUES (${user.id}, 'near', '${day(-2)}', 'CANCELLED', 'NEAR_NEXT_REPEAT', '${day(1)}', " +
                    "'PLANNER', '2026-12-13 07:00:00')",
            )

            val answer = helperPlan(helperOf(user, WITHOUT_HISTORY))

            answer.waiting shouldBe null
            answer.moves shouldBe null
            answer.expired.map { Triple(it.taskId, it.date, it.reason) } shouldContainExactlyInAnyOrder
                listOf(
                    Triple("late", day(-1), HelperMoveReasonDto(HelperMoveReasonKind.DONE_BY_PASSED)),
                    Triple("near", day(-2), HelperMoveReasonDto(HelperMoveReasonKind.NEAR_NEXT_REPEAT, day(1))),
                    Triple("arrived", day(-3), HelperMoveReasonDto(HelperMoveReasonKind.NEXT_REPEAT_ARRIVED)),
                    Triple("edge", day(-30), HelperMoveReasonDto(HelperMoveReasonKind.DONE_BY_PASSED)),
                )
            val late = answer.expired.single { it.taskId == "late" }
            late.overrides shouldBe OccurrenceOverridesDto(title = "Kun denne gang")
        }

    @Test
    fun `AC-20 what was done on earlier days is not among the occurrences`() =
        withServer {
            val user = signedIn(plan, planTask("s"), planTask("t", date = day(2)))
            shouldApply(user.token, Action.MarkDone("done", "s", D))
            clock.setTo(at(day(1), time(9)))

            helperPlan(helperOf(user)).occurrences.map { it.taskId } shouldContainExactly listOf("t")
        }

    // ---------------------------------------------------------------- the once-a-minute poll

    @Test
    fun `AC-17 an unchanged plan answers 304 without a body until it changes`() =
        withServer {
            val user = signedIn(plan, planTask("s"))
            val helper = helperOf(user)
            val first = getPlan(helper)
            first.headers[HttpHeaders.CacheControl].shouldNotBeNull() shouldContain "no-store"

            val same = getPlan(helper, ifNoneMatch = first.etag())
            same.status shouldBe HttpStatusCode.NotModified
            same.bodyAsText() shouldBe ""

            shouldApply(user.token, Action.MarkDone("done", "s", D))
            val changed = getPlan(helper, ifNoneMatch = first.etag())
            changed
                .plan()
                .occurrences
                .single()
                .status shouldBe OccurrenceStatus.DONE
            changed.etag() shouldNotBe first.etag()
        }
}
