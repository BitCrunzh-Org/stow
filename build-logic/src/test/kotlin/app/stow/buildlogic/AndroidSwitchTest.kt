package app.stow.buildlogic

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * T-1 Android switch (AC-1, ADR-0014 decision 2): Android targets and
 * `apps/android` are switched on where an Android SDK is present —
 * `ANDROID_HOME` or `ANDROID_SDK_ROOT` set, or `sdk.dir` in
 * `local.properties` — or when `-Pstow.android=true` is given;
 * `-Pstow.android=false` turns them off. Without an SDK (the agent sandbox)
 * Android is left out, so every other check still runs.
 *
 * Expects a pure function in build-logic, package `app.stow.buildlogic` (not
 * `app.stow.build`: `.gitignore` ignores every directory named `build`), with
 * no Gradle API, so it can be unit tested and used from the convention plugins
 * and settings:
 *
 * ```
 * object AndroidSwitch {
 *     fun isEnabled(stowAndroid: String?, environment: Map<String, String>, localProperties: String?): Boolean
 * }
 * ```
 *
 * `stowAndroid` is the value of the `stow.android` Gradle property (null when
 * not given), `environment` the process environment, and `localProperties`
 * the text of `local.properties` (null when the file does not exist).
 */
class AndroidSwitchTest {
    private val noEnvironment = emptyMap<String, String>()

    @Test
    fun `AC-1 Android is off where there is no SDK and no switch`() {
        assertFalse(AndroidSwitch.isEnabled(null, noEnvironment, null))
    }

    @Test
    fun `AC-1 Android is on when ANDROID_HOME is set`() {
        assertTrue(AndroidSwitch.isEnabled(null, mapOf("ANDROID_HOME" to "/opt/android-sdk"), null))
    }

    @Test
    fun `AC-1 Android is on when ANDROID_SDK_ROOT is set`() {
        assertTrue(AndroidSwitch.isEnabled(null, mapOf("ANDROID_SDK_ROOT" to "/opt/android-sdk"), null))
    }

    @Test
    fun `AC-1 Android is on when local properties has sdk dir`() {
        val localProperties = "# written by Android Studio\nsdk.dir=/home/me/Android/Sdk\n"

        assertTrue(AndroidSwitch.isEnabled(null, noEnvironment, localProperties))
    }

    @Test
    fun `AC-1 Android stays off when local properties has no sdk dir`() {
        val localProperties = "# sdk.dir=/home/me/Android/Sdk\nsomething.else=1\n"

        assertFalse(AndroidSwitch.isEnabled(null, noEnvironment, localProperties))
    }

    @Test
    fun `AC-1 Android stays off when the SDK variables are empty`() {
        val environment = mapOf("ANDROID_HOME" to "", "ANDROID_SDK_ROOT" to "  ")

        assertFalse(AndroidSwitch.isEnabled(null, environment, null))
    }

    @Test
    fun `AC-1 stow android true turns Android on without an SDK`() {
        assertTrue(AndroidSwitch.isEnabled("true", noEnvironment, null))
    }

    @Test
    fun `AC-1 stow android false turns Android off even with an SDK`() {
        val environment = mapOf("ANDROID_HOME" to "/opt/android-sdk", "ANDROID_SDK_ROOT" to "/opt/android-sdk")

        assertFalse(AndroidSwitch.isEnabled("false", environment, "sdk.dir=/opt/android-sdk\n"))
    }

    @Test
    fun `AC-1 other environment variables do not turn Android on`() {
        val environment = mapOf("JAVA_HOME" to "/opt/jdk", "PATH" to "/usr/bin")

        assertFalse(AndroidSwitch.isEnabled(null, environment, null))
    }
}
