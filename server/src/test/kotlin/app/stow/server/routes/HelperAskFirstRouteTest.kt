package app.stow.server.routes

import app.stow.api.Action
import app.stow.api.RejectReason.NOT_ALLOWED
import app.stow.api.RejectReason.NOT_APPLICABLE
import app.stow.domain.helper.Permission
import app.stow.domain.helper.PermissionPreset
import app.stow.server.testing.ActionTestSupport.add
import app.stow.server.testing.ActionTestSupport.applied
import app.stow.server.testing.ActionTestSupport.delete
import app.stow.server.testing.ActionTestSupport.edit
import app.stow.server.testing.ActionTestSupport.rejected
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
import app.stow.server.testing.SubtaskTestSupport.shouldApply
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import kotlin.test.Test

/**
 * Spec 005 T-16, first part: switching "Ask me first" on and off, and what happens to a task the helper adds while it
 * is on (AC-13, with AC-10 and AC-29). The contract and the readings are on [HelperProposalsServerTest]; the user's
 * answer is in `HelperProposalsRouteTest`.
 */
class HelperAskFirstRouteTest : HelperProposalsServerTest() {
    @Test
    fun `AC-13 Ask me first is off until the user switches it on and the helper's page learns of it`() =
        withServer {
            val alma = almaWith(plan)
            val bo = helperFor(alma)
            read(HELPERS, alma).shouldBeJson(helperJson(SUPPORT))
            helperPlan(bo.token).askFirst shouldBe false

            repeat(2) { askFirst(alma).shouldBeJson(helperJson(SUPPORT, more = ASKS_FIRST)) }

            read(HELPERS, alma).shouldBeJson(helperJson(SUPPORT, more = ASKS_FIRST))
            helperPlan(bo.token).askFirst shouldBe true
            repeat(2) { askFirst(alma, active = false).shouldBeJson(helperJson(SUPPORT)) }
            helperPlan(bo.token).askFirst shouldBe false
            postAsHelper(bo.token, add("a", planTask("h"))).results() shouldContainExactly listOf(applied("a"))
        }

    @Test
    fun `AC-11 AC-13 only the user can switch Ask me first and only with a settled connection`() =
        withServer {
            val (alma, bo) = almaWhoIsAskedFirst()
            val carl = signUp("Carl")
            join(carl, signUp("Dina"), asked = SUPPORT)

            listOf(bo, carl, signUp("Eva")).forEach {
                askFirst(it, active = false).shouldRefuse(HttpStatusCode.Conflict, "not_connected")
            }
            listOf("", "{}", "[]", """{"active": null}""", """{"active": "perhaps"}""").forEach {
                withClue(it) { post(ASK_FIRST, alma, it).shouldRefuse(HttpStatusCode.BadRequest, "invalid_request") }
            }

            read(HELPERS, alma).shouldBeJson(helperJson(SUPPORT, more = ASKS_FIRST))
        }

    @Test
    fun `AC-13 a task the helper adds waits outside the plan and nothing else changes for anyone`() =
        withServer {
            val (alma, bo) = almaWhoIsAskedFirst(planTask("b"))
            // The day has ended, so a re-plan would move "b", and this dose would be late.
            clock.setTo(at(D, time(22, 30)))
            execute("DELETE FROM scheduled_tasks")
            val feed = getChanges(alma.token).bodyAsText()
            val before = helperPlan(bo.token)

            propose(bo, medicine("m", time = time(8)), planTask("h", date = day(1)))

            val after = helperPlan(bo.token)
            after shouldBe before.copy(proposals = after.proposals)
            after.proposals.map { it.task.id } shouldBe listOf("m", "h")
            after.proposals.map { it.madeAt }.distinct() shouldBe listOf(kotlinInstant(at(D, time(22, 30))))
            getChanges(alma.token).bodyAsText() shouldBe feed
            tasks.get(alma.id, "h") shouldBe null
            activityOf(alma).shouldBeEmpty()
            withClue("no job was planned") { count("scheduled_tasks") shouldBe 0 }
        }

    @Test
    fun `AC-10 AC-13 a proposal needs Add tasks chosen or given for setup and is seen with See the plan alone`() =
        withServer {
            val (alma, bo) = almaWhoIsAskedFirst()
            PermissionPreset.entries.forEach { preset ->
                allow(preset.permissions)
                val may = Permission.ADD_TASKS in preset.permissions
                withClue(preset) {
                    postAsHelper(bo.token, add("a-$preset", planTask("h-$preset"))).results() shouldContainExactly
                        listOf(if (may) proposed("a-$preset") else rejected("a-$preset", NOT_ALLOWED))
                }
            }
            allow(WITHOUT_HISTORY)
            postAsHelper(bo.token, add("without", planTask("without"))).results() shouldContainExactly
                listOf(rejected("without", NOT_ALLOWED))
            post(SETUP, alma, """{"active": true}""").ok()
            propose(bo, planTask("setup"))
            post(SETUP, alma, """{"active": false}""").ok()

            val allowed = PermissionPreset.entries.filter { Permission.ADD_TASKS in it.permissions }
            waitingSeenBy(bo) shouldBe allowed.map { "h-$it" } + "setup"
        }

    @Test
    fun `AC-13 AC-29 the same action sent again makes no second proposal also after the user has answered`() =
        withServer {
            val (alma, bo) = almaWhoIsAskedFirst()
            repeat(2) { propose(bo, planTask("yes"), planTask("no")) }
            waitingSeenBy(bo) shouldBe listOf("yes", "no")

            waitingFor(alma).forEach { (task, proposal) -> answer(alma, proposal.id, approve = task == "yes").ok() }
            repeat(2) { propose(bo, planTask("yes"), planTask("no")) }

            waitingFor(alma).keys.shouldBeEmpty()
            listOf("yes", "no").map { tasks.get(alma.id, it)?.id } shouldBe listOf("yes", null)
        }

    @Test
    fun `AC-13 AC-17 AC-30 an add that would be refused is no proposal and used ids all get one answer`() =
        withServer {
            val hidden = planTask("p").copy(private = true)
            val (alma, bo) = almaWhoIsAskedFirst(hidden, planTask("s"), planTask("g"))
            shouldApply(alma.token, delete("gone", "g"))
            propose(bo, planTask("w", title = "First"))

            postAsHelper(bo.token, add("private", planTask("n").copy(private = true))).results() shouldContainExactly
                listOf(rejected("private", NOT_ALLOWED))
            listOf(true, false).forEach { active ->
                askFirst(alma, active).ok()
                listOf("p", "s", "g", "w").forEach { id ->
                    val again = "again-$id-$active"
                    withClue(again) {
                        val second = add(again, planTask(id, title = "Second"))
                        postAsHelper(bo.token, second).results() shouldContainExactly
                            listOf(rejected(again, NOT_APPLICABLE))
                    }
                }
            }

            waitingFor(alma).values.map { it.task.title } shouldBe listOf("First")
            tasks.get(alma.id, "w") shouldBe null
        }

    @Test
    fun `AC-13 only what the helper adds waits and all else they and the user do is applied at once`() =
        withServer {
            val (alma, bo) = almaWhoIsAskedFirst(planTask("s"))
            allow(Permission.entries.toSet())
            val done: List<Action> =
                listOf(
                    edit("edit", planTask("s", title = "New")),
                    Action.MoveByHand("move", "s", D, day(1), null),
                    Action.MarkDone("done", "s", D),
                )

            postAsHelper(bo.token, *(done + add("add", planTask("h"))).toTypedArray()).results() shouldContainExactly
                done.map { applied(it.clientActionId) } + proposed("add")
            shouldApply(alma.token, add("own", planTask("u")))

            tasks.get(alma.id, "u").shouldNotBeNull()
            waitingSeenBy(bo) shouldBe listOf("h")
        }

    @Test
    fun `AC-13 switching it on counts in the middle of a batch`() =
        withServer {
            val alma = almaWith(plan)
            val bo = helperFor(alma)
            // The change comes as soon as the first action has its result.
            val change = "UPDATE helper_connections SET ask_first = TRUE"
            execute("CREATE TRIGGER in_the_middle AFTER INSERT ON applied_actions FOR EACH ROW $change")

            postAsHelper(bo.token, add("a", planTask("one")), add("b", planTask("two"))).results() shouldContainExactly
                listOf(applied("a"), proposed("b"))

            waitingFor(alma).keys shouldBe setOf("two")
        }
}
