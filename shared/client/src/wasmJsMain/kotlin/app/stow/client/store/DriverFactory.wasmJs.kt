// detekt does not know the `wasmJs` file suffix that the other actuals use.
@file:Suppress("MatchingDeclarationName")

package app.stow.client.store

import app.cash.sqldelight.db.SqlDriver

/**
 * This slice ships no Wasm store (plan 003 "Modules"): the helper web app
 * keeps its data in memory. The class exists only because the `expect` is in
 * common code.
 */
actual class DriverFactory {
    actual fun createDriver(): SqlDriver = throw UnsupportedOperationException("No local store on Wasm")
}
