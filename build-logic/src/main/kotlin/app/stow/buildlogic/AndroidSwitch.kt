package app.stow.buildlogic

import java.io.StringReader
import java.util.Properties

/**
 * The Android build switch (ADR-0014 decision 2). Android targets and
 * `apps/android` are built only where an Android SDK is present, so the agent
 * sandbox (no Google Maven) still configures and checks everything else.
 *
 * Pure: the caller passes the `stow.android` Gradle property, the SDK
 * environment variables and the text of `local.properties`.
 */
object AndroidSwitch {
    /** The Gradle property that forces the switch: `-Pstow.android=true|false`. */
    const val PROPERTY = "stow.android"

    /** Environment variables that point at an Android SDK. */
    val SDK_VARIABLES = listOf("ANDROID_HOME", "ANDROID_SDK_ROOT")

    private const val SDK_DIR = "sdk.dir"

    fun isEnabled(
        stowAndroid: String?,
        environment: Map<String, String>,
        localProperties: String?,
    ): Boolean {
        stowAndroid
            ?.trim()
            ?.lowercase()
            ?.toBooleanStrictOrNull()
            ?.let { return it }
        val sdkInEnvironment = SDK_VARIABLES.any { !environment[it].isNullOrBlank() }
        return sdkInEnvironment || hasSdkDir(localProperties)
    }

    private fun hasSdkDir(localProperties: String?): Boolean {
        if (localProperties == null) return false
        val properties = Properties().apply { load(StringReader(localProperties)) }
        return !properties.getProperty(SDK_DIR).isNullOrBlank()
    }
}
