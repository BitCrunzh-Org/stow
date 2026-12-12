package app.stow.buildlogic

import org.gradle.api.Project

/** Android SDK levels for the app and the shared libraries (slice 003 AC-2). */
const val ANDROID_COMPILE_SDK = 37

/** Compose 1.13's AndroidX libraries need compile SDK 37.1 or later. */
const val ANDROID_COMPILE_SDK_MINOR = 1
const val ANDROID_MIN_SDK = 26

/** Extra property on [org.gradle.api.invocation.Gradle] that `settings.gradle.kts` sets to the switch result. */
const val ANDROID_ENABLED_EXTRA = "stow.androidEnabled"

/**
 * The [AndroidSwitch] result for this build. `settings.gradle.kts` computes it
 * once (it also decides whether `apps/android` is included) and publishes it
 * as a Gradle extra property; this only reads that value.
 */
fun Project.isAndroidEnabled(): Boolean {
    val extra = gradle.extensions.extraProperties
    check(extra.has(ANDROID_ENABLED_EXTRA)) {
        "settings.gradle.kts must publish the Android switch as gradle extra '$ANDROID_ENABLED_EXTRA'"
    }
    return extra.get(ANDROID_ENABLED_EXTRA) as Boolean
}
