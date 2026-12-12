package app.stow.ui

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * T-1 build set-up (AC-1): proves that `:shared:ui` exists and that its
 * common tests are compiled and run by `./gradlew check` on the JVM test
 * target (ADR-0014). Needs no main code; the module is empty in T-1.
 */
class UiModuleTest {
    @Test
    fun `AC-1 ui common tests run in the build`() {
        assertEquals(2, 1 + 1)
    }
}
