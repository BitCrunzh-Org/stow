package app.stow.client

import app.stow.api.StowJson
import app.stow.domain.Priority
import app.stow.planner.Planner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * T-1 build set-up (AC-1, AC-4): proves that `:shared:client` exists, that
 * its common tests are compiled and run by `./gradlew check` on the JVM test
 * target (ADR-0014), and that the module sees `shared/domain`,
 * `shared/planner` and `shared/api` (plan 003, "Modules").
 * Needs no main code; the module is empty in T-1.
 */
class ClientModuleTest {
    @Test
    fun `AC-1 client common tests run in the build`() {
        assertEquals(2, 1 + 1)
    }

    @Test
    fun `AC-4 client sees the domain planner and api modules`() {
        assertEquals("HIGH", Priority.HIGH.name)
        assertNotNull(Planner)
        assertTrue(StowJson.configuration.ignoreUnknownKeys)
    }
}
