package app.stow.client.store

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Instant

/**
 * T-3 driver factory: the JVM `actual` (a test-only target, ADR-0014) opens
 * an in-memory SQLite database with the schema made, so tests need no files.
 */
class DriverFactoryJvmTest {
    private val pulledAt = Instant.parse("2026-12-14T07:00:00Z")

    @Test
    fun `AC-12 the JVM driver factory opens an in-memory store with the schema made`() =
        runTest {
            val driver = DriverFactory().createDriver()
            try {
                val store = SqlDelightStore(driver)

                store.applyFeed(StoreFixtures.mondaySnapshot, FeedKind.SNAPSHOT, pulledAt)

                assertCopyEquals(StoreFixtures.mondaySnapshot, store.serverCopy())
                assertEquals(10, store.syncState().cursor)
            } finally {
                driver.close()
            }
        }

    @Test
    fun `AC-12 two in-memory drivers do not share data`() =
        runTest {
            val first = DriverFactory().createDriver()
            val second = DriverFactory().createDriver()
            try {
                SqlDelightStore(first).applyFeed(StoreFixtures.mondaySnapshot, FeedKind.SNAPSHOT, pulledAt)

                assertNull(SqlDelightStore(second).syncState().cursor)
            } finally {
                first.close()
                second.close()
            }
        }
}
