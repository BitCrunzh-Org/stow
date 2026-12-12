import java.util.Properties

plugins {
    `kotlin-dsl`
}

// The Android Gradle Plugin comes from Google's Maven repository, which the
// agent sandbox cannot reach. It goes on the classpath only where the Android
// switch is on (ADR-0014). This script cannot call build-logic, so it repeats
// the rule; its specification is AndroidSwitch.kt and AndroidSwitchTest (the
// only other copy is in settings.gradle.kts, which publishes the result for
// the convention plugins): -Pstow.android wins, else a non-blank ANDROID_HOME
// or ANDROID_SDK_ROOT, else a non-blank sdk.dir in local.properties.
fun sdkPresent(): Boolean {
    val localProperties = rootDir.resolve("../local.properties")
    val sdkDir =
        localProperties.isFile &&
            !Properties().apply { localProperties.reader().use { load(it) } }.getProperty("sdk.dir").isNullOrBlank()
    return sdkDir || listOf("ANDROID_HOME", "ANDROID_SDK_ROOT").any { !providers.environmentVariable(it).orNull.isNullOrBlank() }
}

val androidEnabled: Boolean =
    providers
        .gradleProperty("stow.android")
        .orNull
        ?.trim()
        ?.lowercase()
        ?.toBooleanStrictOrNull() ?: sdkPresent()

dependencies {
    implementation(libs.kotlin.gradle.plugin)
    implementation(libs.kotlin.serialization.gradle.plugin)
    implementation(libs.compose.compiler.gradle.plugin)
    implementation(libs.compose.gradle.plugin)
    implementation(libs.spotless.gradle.plugin)
    implementation(libs.detekt.gradle.plugin)
    if (androidEnabled) {
        implementation(libs.android.gradle.plugin)
    }

    testImplementation(kotlin("test"))
}

tasks.test {
    useJUnitPlatform()
}
