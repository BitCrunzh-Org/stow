package app.stow.domain

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * T-1 build skeleton: proves that `:shared:domain` common tests are compiled
 * and run on every test target by `./gradlew check` (JVM and Wasm on Linux).
 * Needs no main code; the module is empty in T-1.
 */
class DomainModuleTest {
    @Test
    fun `AC-1 domain common tests run in the build`() {
        assertEquals(2, 1 + 1)
    }
}
