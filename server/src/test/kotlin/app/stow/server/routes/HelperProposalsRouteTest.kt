package app.stow.server.routes

import app.stow.api.Action
import app.stow.api.RepeatRuleDto
import app.stow.api.TaskDto
import app.stow.api.helper.HelperPlan
import app.stow.domain.helper.Permission
import app.stow.server.testing.ActionTestSupport.add
import app.stow.server.testing.ActionTestSupport.applied
import app.stow.server.testing.ActionTestSupport.fullTask
import app.stow.server.testing.ActionTestSupport.results
import app.stow.server.testing.ActionTestSupport.tasks
import app.stow.server.testing.ChangeFeedTestSupport.getChanges
import app.stow.server.testing.HelperProposalsServerTest
import app.stow.server.testing.PlanTestSupport.D
import app.stow.server.testing.PlanTestSupport.at
import app.stow.server.testing.PlanTestSupport.day
import app.stow.server.testing.PlanTestSupport.kotlinInstant
import app.stow.server.testing.PlanTestSupport.planTask
import app.stow.server.testing.PlanTestSupport.time
import app.stow.server.testing.SessionTestSupport.count
import app.stow.server.testing.SessionTestSupport.query
import app.stow.server.testing.SubtaskTestSupport.shouldApply
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.ktor.client.request.get
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.ApplicationTestBuilder
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlin.test.Test

/**
 * Spec 005 T-16, first part: the user's answer to a task the helper wants to add (AC-13, with AC-15, AC-16 and AC-40).
 * The contract and the readings are on [HelperProposalsServerTest].
 */
class HelperProposalsRouteTest : HelperProposalsServerTest() {
    private companion object {
        const val MARKER = "ProposalMarker Gq71"
        const val OK = 200
        const val NOT_FOUND = 404
    }

    /** All that can be seen of an added task afterwards, and when the server looks at the plan again. */
    private data class Seen(
        val helperPlan: HelperPlan,
        val feed: String,
        val activity: List<Any>,
        val jobs: List<List<String>>,
    )

    /** One of each kind that a day gone by treats in its own way. */
    private val twoDaysLate: List<TaskDto> =
        listOf(
            planTask("open"),
            planTask("fixed", time = time(16)),
            planTask("anchored", time = time(17), anchored = true),
            medicine("medicine", date = day(2), time = time(8)),
            planTask("daily", repeat = RepeatRuleDto.Daily),
            planTask("too-late", doneBy = D),
            planTask("later", date = day(4)),
        )

    /** Bo thinks of [twoDaysLate] on D. They come into the plan on D+2: approved then, or added by him then. */
    private suspend fun ApplicationTestBuilder.addedTwoDaysLater(byApproval: Boolean): Seen {
        val alma = almaWith(plan, planTask("s"))
        val bo = helperFor(alma, Permission.entries.toSet())
        if (byApproval) {
            askFirst(alma).ok()
            propose(bo, *twoDaysLate.toTypedArray())
        }
        clock.setTo(at(day(2), time(11)))
        val waiting = waitingFor(alma)
        twoDaysLate.forEach {
            if (byApproval) {
                answer(alma, waiting.getValue(it.id).id, approve = true).ok()
            } else {
                postAsHelper(bo.token, add("add-${it.id}", it)).results() shouldContainExactly
                    listOf(applied("add-${it.id}"))
            }
        }
        val jobs = "SELECT task_name, task_instance, execution_time FROM scheduled_tasks ORDER BY 1, 2"
        return Seen(
            helperPlan = helperPlan(bo.token).copy(askFirst = false),
            feed = getChanges(alma.token).bodyAsText(),
            activity = activityOf(alma),
            jobs = query(jobs) { row -> (1..3).map { row.getString(it) } },
        )
    }

    /** Where in the database [text] is stored, as `table.column`. */
    private fun storedIn(text: String): List<String> =
        query(
            "SELECT TABLE_NAME, COLUMN_NAME FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() " +
                "AND DATA_TYPE IN ('char', 'varchar', 'text', 'mediumtext', 'longtext', 'blob')",
        ) { it.getString(1) to it.getString(2) }
            .filter { (table, column) -> count("`$table`", "`$column` LIKE ?", "%$text%") > 0 }
            .map { (table, column) -> "$table.$column" }

    private suspend fun HttpResponse.shouldBeUnknown() = shouldRefuse(HttpStatusCode.NotFound, "not_found")

    @Test
    fun `AC-13 the user sees every proposal whole and oldest first and approving gives the task as it was sent`() =
        withServer {
            val (alma, bo) = almaWhoIsAskedFirst()
            val whole = fullTask("full").copy(private = false)
            propose(bo, whole)
            clock.setTo(at(D, time(10)))
            propose(bo, planTask("next"))

            val (first, second) = read(PROPOSALS, alma).proposals()
            first.task shouldBe whole
            listOf(first, second).map { it.nickname } shouldBe listOf("Bo", "Bo")
            listOf(first, second).map { it.madeAt } shouldBe listOf(9, 10).map { kotlinInstant(at(D, time(it))) }
            val seenByBo = helperPlan(bo.token).proposals
            seenByBo.map { it.id } shouldBe listOf(first.id, second.id)

            answer(alma, first.id, approve = true).proposals() shouldBe listOf(second)

            tasks.get(alma.id, "full") shouldBe whole
            read(PROPOSALS, alma).proposals() shouldBe listOf(second)
            val now = helperPlan(bo.token)
            now.proposals shouldBe seenByBo.drop(1)
            withClue("the helper saw it as they see it in the plan, with their mark") {
                now.tasks shouldBe listOf(seenByBo.first().task)
                now.tasks.map { it.addedByHelper } shouldBe listOf(true)
            }
        }

    @Test
    fun `AC-13 AC-40 approving two days later is the same as the helper adding the task then`() {
        val (added, approved) =
            listOf(false, true).map { byApproval ->
                freshDatabase()
                clock.setTo(at(D, time(9)))
                lateinit var seen: Seen
                withServer { seen = addedTwoDaysLater(byApproval) }
                seen
            }

        withClue("precondition: all were added") {
            added.helperPlan.tasks
                .filter { it.addedByHelper }
                .map { it.id }
                .toSet() shouldBe twoDaysLate.map { it.id }.toSet()
        }
        approved.helperPlan shouldBe added.helperPlan
        approved.activity shouldBe added.activity
        approved.feed shouldBe added.feed
        approved.jobs shouldBe added.jobs
    }

    @Test
    fun `AC-13 a declined task disappears for both and none of its text is kept`() =
        withServer {
            val (alma, bo) = almaWhoIsAskedFirst()
            val before = helperPlan(bo.token)
            propose(bo, planTask("h", title = MARKER, note = MARKER))
            withClue("precondition: the text is found where it waits") {
                storedIn(MARKER).map { it.substringBefore(".") }.distinct() shouldBe listOf(PROPOSALS_TABLE)
            }

            answer(alma, waitingFor(alma).getValue("h").id, approve = false).proposals().shouldBeEmpty()

            helperPlan(bo.token) shouldBe before
            activityOf(alma).shouldBeEmpty()
            storedIn(MARKER).shouldBeEmpty()
            count(PROPOSALS_TABLE) shouldBe 0
        }

    @Test
    fun `AC-13 a second answer changes nothing and is told that there is no such proposal`() =
        withServer {
            val (alma, bo) = almaWhoIsAskedFirst()
            propose(bo, planTask("yes"), planTask("no"))
            val waiting = waitingFor(alma)
            waiting.forEach { (task, proposal) -> answer(alma, proposal.id, approve = task == "yes").ok() }
            val feed = getChanges(alma.token).bodyAsText()

            waiting.values.forEach { proposal ->
                listOf(true, false).forEach { answer(alma, proposal.id, it).shouldBeUnknown() }
            }

            getChanges(alma.token).bodyAsText() shouldBe feed
            activityOf(alma).map { it.title } shouldBe listOf("Task yes")
        }

    @Test
    fun `AC-13 approving twice at the same moment adds the task once`() =
        withServer {
            val (alma, bo) = almaWhoIsAskedFirst()
            propose(bo, planTask("h"))
            val id = waitingFor(alma).getValue("h").id

            val statuses =
                coroutineScope { List(2) { async { answer(alma, id, approve = true) } }.awaitAll() }
                    .map { it.status.value }

            statuses.sorted() shouldBe listOf(OK, NOT_FOUND)
            activityOf(alma).size shouldBe 1
        }

    @Test
    fun `AC-10 AC-13 only the user of the connection sees and answers a proposal`() =
        withServer {
            val (alma, bo) = almaWhoIsAskedFirst()
            propose(bo, planTask("h"))
            val id = waitingFor(alma).getValue("h").id
            // Carl has a helper and a proposal of his own.
            val carl = userWithProposal("Carl", helper = "Dina")

            client.get(PROPOSALS).status shouldBe HttpStatusCode.Unauthorized
            waitingFor(bo).keys.shouldBeEmpty()
            waitingFor(carl).keys shouldBe setOf("of-Carl")
            listOf(true, false).forEach { approve ->
                listOf(bo to id, carl to id, alma to UNKNOWN_MOVE_ID, alma to "x").forEach { (by, which) ->
                    withClue("$which") { answer(by, which, approve).shouldBeUnknown() }
                }
            }
            listOf("", "{}", "[]", """{"approve": null}""", """{"approve": "perhaps"}""").forEach {
                withClue(it) {
                    post("$PROPOSALS/$id", alma, it).shouldRefuse(HttpStatusCode.BadRequest, "invalid_request")
                }
            }

            waitingFor(alma).keys shouldBe setOf("h")
            tasks.get(alma.id, "h") shouldBe null
        }

    /** A user called [nickname] whose [helper] has a proposal waiting. */
    private suspend fun ApplicationTestBuilder.userWithProposal(
        nickname: String,
        helper: String,
    ): User {
        val user = signUp(nickname)
        propose(helperFor(user, nickname = helper).also { askFirst(user).ok() }, planTask("of-$nickname"))
        return user
    }

    @Test
    fun `AC-13 AC-15 proposals wait through a pause and other choices and the user can still answer them`() =
        withServer {
            val (alma, bo) = almaWhoIsAskedFirst()
            propose(bo, planTask("off"), planTask("without"), planTask("paused"), planTask("no"), planTask("after"))
            val waiting = waitingFor(alma)
            val approve: suspend (String) -> Unit = { answer(alma, waiting.getValue(it).id, approve = true).ok() }

            askFirst(alma, active = false).ok()
            waitingFor(alma) shouldBe waiting
            approve("off")
            change(alma, SUPPORT - Permission.ADD_TASKS).ok()
            waitingSeenBy(bo) shouldBe listOf("without", "paused", "no", "after")
            approve("without")
            post(PAUSE, alma, until(day(2))).ok()
            approve("paused")
            answer(alma, waiting.getValue("no").id, approve = false).ok()
            askFirst(alma).ok()
            waitingFor(alma).keys shouldBe setOf("after")
            post(PAUSE, alma, RESUME).ok()

            val now = helperPlan(bo.token)
            now.proposals.map { it.task.id } shouldBe listOf("after")
            now.tasks.map { it.id }.toSet() shouldBe setOf("off", "without", "paused")
            now.tasks.all { it.addedByHelper } shouldBe true
        }

    @Test
    fun `AC-13 AC-16 whoever ends the connection the proposals are dropped and a new one starts without`() =
        withServer {
            val alma = almaWith(plan)
            val bo = signUp("Bo")
            listOf(CONNECTION to alma, STATE to bo).forEach { (path, by) ->
                join(alma, bo, SUPPORT)
                askFirst(alma).ok()
                val task = "h-${path.length}"
                propose(bo, planTask(task))
                val id = waitingFor(alma).getValue(task).id

                remove(path, by).status shouldBe HttpStatusCode.NoContent

                withClue("$path ended it") {
                    waitingFor(alma).keys.shouldBeEmpty()
                    answer(alma, id, approve = true).shouldBeUnknown()
                    count(PROPOSALS_TABLE) shouldBe 0
                    join(alma, bo, SUPPORT)
                    answer(alma, id, approve = true).shouldBeUnknown()
                    helperPlan(bo.token).let { it.askFirst to it.proposals } shouldBe (false to emptyList())
                    tasks.get(alma.id, task) shouldBe null
                }
                remove(CONNECTION, alma)
            }
        }

    @Test
    fun `AC-13 proposals go with the helper's account`() =
        withServer {
            val (alma, bo) = almaWhoIsAskedFirst()
            propose(bo, planTask("h"))

            execute("DELETE FROM accounts WHERE id = ${bo.id}")

            waitingFor(alma).keys.shouldBeEmpty()
            count(PROPOSALS_TABLE) shouldBe 0
        }

    @Test
    fun `AC-13 approving does all of it or nothing so a proposal is never lost`() =
        withServer {
            val (alma, bo) = almaWhoIsAskedFirst()
            propose(bo, planTask("h"))
            val id = waitingFor(alma).getValue("h").id
            val fail = "FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'no'"

            listOf("INSERT ON helper_activity", "DELETE ON $PROPOSALS_TABLE").forEach { step ->
                execute("CREATE TRIGGER broken BEFORE $step $fail")
                withClue("$step fails") {
                    answer(alma, id, approve = true).status shouldBe HttpStatusCode.InternalServerError
                    execute("DROP TRIGGER broken")
                    tasks.get(alma.id, "h") shouldBe null
                    activityOf(alma).shouldBeEmpty()
                    waitingFor(alma).keys shouldBe setOf("h")
                }
            }

            answer(alma, id, approve = true).ok()
            shouldApply(alma.token, Action.MarkDone("done", "h", D))
        }
}
