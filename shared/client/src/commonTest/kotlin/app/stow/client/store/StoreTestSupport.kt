package app.stow.client.store

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlPreparedStatement
import kotlinx.coroutines.test.TestResult
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest

/**
 * One database for one store test (T-3). Each [openDriver] opens a new driver
 * on the same database with the schema made, which is what starting the app
 * again does; closing the old driver first is closing the app.
 */
interface StoreHarness {
    fun openDriver(): SqlDriver

    /** Closes every driver this harness opened and deletes its database. */
    fun dispose()
}

/**
 * The platform's harness, or null where this slice has no store test driver
 * (Wasm ships no store; the iOS and Android drivers are checked in CI by the
 * shell tasks). Store tests run on the JVM target (plan 003 "Test strategy")
 * and do nothing where this is null.
 */
expect fun newStoreHarness(): StoreHarness?

/** Runs [body] with a fresh harness and disposes it afterwards. */
fun storeTest(body: suspend TestScope.(StoreHarness) -> Unit): TestResult =
    runTest {
        val harness = newStoreHarness() ?: return@runTest
        try {
            body(harness)
        } finally {
            harness.dispose()
        }
    }

/** A store on a new driver for this harness's database. */
fun StoreHarness.openStore(): LocalStore = SqlDelightStore(openDriver())

/** Thrown by [FailingDriver]; nothing else throws it. */
class InjectedFailure : RuntimeException("injected database failure")

/**
 * A driver that works like [delegate] until [failFromWrite] is set, and then
 * throws [InjectedFailure] on that write (counted from when it was set) and
 * every write after it. Used to break `applyFeed` half-way.
 */
class FailingDriver(
    private val delegate: SqlDriver,
) : SqlDriver by delegate {
    private var writes = 0
    var failFromWrite: Int? = null
        set(value) {
            field = value
            writes = 0
        }

    override fun execute(
        identifier: Int?,
        sql: String,
        parameters: Int,
        binders: (SqlPreparedStatement.() -> Unit)?,
    ): QueryResult<Long> {
        val failAt = failFromWrite
        if (failAt != null) {
            writes++
            if (writes >= failAt) throw InjectedFailure()
        }
        return delegate.execute(identifier, sql, parameters, binders)
    }
}

/**
 * A driver that works like [delegate] and, once [armed], throws
 * [InjectedFailure] on the [failOn]-th write that records a rejection: an
 * insert into `notice` or a delete from `pending_action`, in whatever order
 * the store makes them. Used to stop the store between writing a notice and
 * taking the action off the queue, as a crash would.
 */
class CrashOnRejectDriver(
    private val delegate: SqlDriver,
    private val failOn: Int = 2,
) : SqlDriver by delegate {
    var armed = false
    private var seen = 0

    override fun execute(
        identifier: Int?,
        sql: String,
        parameters: Int,
        binders: (SqlPreparedStatement.() -> Unit)?,
    ): QueryResult<Long> {
        if (armed && sql.recordsRejection()) {
            seen++
            if (seen == failOn) {
                armed = false
                throw InjectedFailure()
            }
        }
        return delegate.execute(identifier, sql, parameters, binders)
    }

    private fun String.recordsRejection(): Boolean {
        val words = lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ")
        return words.startsWith("insert into notice") || words.startsWith("delete from pending_action")
    }
}
