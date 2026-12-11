package app.stow.server.jobs

import app.stow.api.ActorDto
import app.stow.api.MoveReasonDto
import app.stow.server.testing.ChangeFeedTestSupport.changeLogSeqs
import app.stow.server.testing.ChangeFeedTestSupport.changesSince
import app.stow.server.testing.ChangeFeedTestSupport.snapshot
import app.stow.server.testing.PlanTestSupport.D
import app.stow.server.testing.PlanTestSupport.at
import app.stow.server.testing.PlanTestSupport.kotlinInstant
import app.stow.server.testing.PlanTestSupport.movesOf
import app.stow.server.testing.PlanTestSupport.planTask
import app.stow.server.testing.PlanTestSupport.plans
import app.stow.server.testing.PlanTestSupport.time
import app.stow.server.testing.ReplanJobsServerTest
import app.stow.server.testing.SessionTestSupport.count
import app.stow.server.testing.SessionTestSupport.query
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.comparables.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldStartWith
import org.junit.jupiter.api.Timeout
import kotlin.test.Test

/**
 * T-10 (AC-22; ADR-0005 "Jobs"): the running server's db-scheduler instance,
 * against the real test database. Jobs are stored in MariaDB, so a restart
 * neither loses nor repeats them.
 *
 * The server runs with a short polling interval and the test clock as the
 * scheduler's clock (contract on [ReplanJobsServerTest]). A test moves the
 * clock to make a job due, then waits (up to
 * [ReplanJobsServerTest.SCHEDULER_WAIT]) for its effect in the database. A
 * restart is the test application stopping and a new one starting on the
 * same database.
 *
 * "Not repeated" is checked by what a user could see: once a job has run,
 * a restart adds no move and no change-feed entry for it. To know that the
 * restarted scheduler has polled, a second user's job, due only after the
 * restart, is awaited first.
 */
class ReplanSchedulerTest : ReplanJobsServerTest() {
    @Test
    fun `AC-22 AC-3 the migrations create the scheduler's job table in MariaDB with the schema rules`() {
        val (engine, collation) =
            query(
                "SELECT ENGINE, TABLE_COLLATION FROM information_schema.TABLES " +
                    "WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = ?",
                SCHEDULER_TABLE,
            ) { it.getString(1) to it.getString(2) }.single()
        engine shouldBe "InnoDB"
        collation shouldStartWith "utf8mb4_"

        val columns =
            query(
                "SELECT COLUMN_NAME, DATA_TYPE, COLUMN_TYPE, CHARACTER_SET_NAME FROM information_schema.COLUMNS " +
                    "WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = ?",
                SCHEDULER_TABLE,
            ) { Column(it.getString(1), it.getString(2), it.getString(3), it.getString(4)) }
        columns.shouldNotBeEmpty()
        columns.forEach { column ->
            withClue("$SCHEDULER_TABLE.${column.name} is ${column.columnType}") {
                (column.dataType == "timestamp") shouldBe false
                if (column.dataType == "datetime") column.columnType shouldBe "datetime(6)"
                column.characterSet?.let { it shouldBe "utf8mb4" }
            }
        }
    }

    @Test
    @Timeout(TIMEOUT_SECONDS)
    fun `AC-22 jobs are stored in MariaDB once a user has a plan`() =
        withServer(FAST_POLLING) {
            signedIn(plan, planTask("t1", time = time(10)))

            count(SCHEDULER_TABLE) shouldBeGreaterThan 0
        }

    @Test
    @Timeout(TIMEOUT_SECONDS)
    fun `AC-22 the running server re-plans a user once when the grace period ends, with no client action`() =
        withServer(FAST_POLLING) {
            val alice = signedIn(plan, planTask("t1", time = time(10)))
            val bob = signedIn(plan, planTask("t1", time = time(10, 20)), email = "bob@example.test")
            val before = snapshot(alice.token)

            clock.setTo(at(D, time(11)))
            awaitUntil("Alice's task is re-planned") { movesOf(alice.id, "t1").isNotEmpty() }
            clock.setTo(at(D, time(11, 20)))
            awaitUntil("Bob's task is re-planned, so the scheduler has polled again") {
                movesOf(bob.id, "t1").isNotEmpty()
            }

            val move = movesOf(alice.id, "t1").single()
            move.madeAt shouldBe kotlinInstant(at(D, time(11)))
            move.reason shouldBe MoveReasonDto.Automatic
            move.actor shouldBe ActorDto.PLANNER
            changesSince(alice.token, before.cursor).feed.moves shouldContainExactly listOf(move)
        }

    @Test
    @Timeout(TIMEOUT_SECONDS)
    fun `AC-22 a job pending when the server stops still runs after a restart, once`() {
        var alice: User? = null
        withServer(FAST_POLLING) { alice = signedIn(plan, planTask("t1", time = time(10))) }
        val id = checkNotNull(alice).id
        withClue("nothing was due before the restart") { plans.moves(id).shouldBeEmpty() }

        withServer(FAST_POLLING) {
            startApplication()
            clock.setTo(at(D, time(11)))
            awaitUntil("the pending job runs after the restart") { movesOf(id, "t1").isNotEmpty() }
        }

        val moves = movesOf(id, "t1")
        moves shouldHaveSize 1
        moves.single().madeAt shouldBe kotlinInstant(at(D, time(11)))
    }

    @Test
    @Timeout(TIMEOUT_SECONDS)
    fun `AC-22 a job that ran before a restart is not run again after it`() {
        var alice: User? = null
        var bob: User? = null
        withServer(FAST_POLLING) {
            alice = signedIn(plan, planTask("t1", time = time(10)))
            bob = signedIn(plan, planTask("t1", time = time(10, 20)), email = "bob@example.test")
            clock.setTo(at(D, time(11)))
            awaitUntil("Alice's job runs") { movesOf(checkNotNull(alice).id, "t1").isNotEmpty() }
        }
        val aliceId = checkNotNull(alice).id
        val bobId = checkNotNull(bob).id
        val movesBefore = plans.moves(aliceId)
        val seqsBefore = changeLogSeqs(aliceId)
        withClue("Bob's job was not due before the restart") { plans.moves(bobId).shouldBeEmpty() }

        withServer(FAST_POLLING) {
            startApplication()
            clock.setTo(at(D, time(11, 20)))
            awaitUntil("Bob's job runs after the restart") { movesOf(bobId, "t1").isNotEmpty() }
        }

        plans.moves(aliceId) shouldBe movesBefore
        changeLogSeqs(aliceId) shouldBe seqsBefore
    }

    private data class Column(
        val name: String,
        val dataType: String,
        val columnType: String,
        val characterSet: String?,
    )

    private companion object {
        const val TIMEOUT_SECONDS = 90L
    }
}
