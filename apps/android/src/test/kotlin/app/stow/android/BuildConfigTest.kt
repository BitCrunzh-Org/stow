package app.stow.android

import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * T-17 base URL (AC-2, AC-45): the app gets the Stow server's address from
 * `BuildConfig.BASE_URL` (Gradle property `stow.baseUrl`), and a release
 * build talks to it only over HTTPS. Android unit tests, so they run only
 * where the Android SDK is (CI, ADR-0014); `check` runs them for debug and
 * release. Needs `testImplementation(kotlin("test"))` in the Android build.
 */
class BuildConfigTest {
    @Test
    fun `AC-2 the Android app has a base URL for the Stow server`() {
        assertTrue(BuildConfig.BASE_URL.isNotBlank(), "BuildConfig.BASE_URL should be set")
    }

    @Test
    fun `AC-45 a release build sends to the Stow server only over HTTPS`() {
        if (BuildConfig.DEBUG) return
        assertTrue(BuildConfig.BASE_URL.startsWith("https://"), "the release base URL should be https")
    }
}
