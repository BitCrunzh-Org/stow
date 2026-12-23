// Convention plugin for `apps/android` (plan 003, "App shells").
// `settings.gradle.kts` includes `apps/android` only where the Android switch
// is on (ADR-0014 decision 2), so this plugin always builds the Android app.

import app.stow.buildlogic.ANDROID_COMPILE_SDK
import app.stow.buildlogic.ANDROID_COMPILE_SDK_MINOR
import app.stow.buildlogic.ANDROID_MIN_SDK
import org.jetbrains.kotlin.gradle.dsl.KotlinAndroidProjectExtension

plugins {
    id("stow.lint")
}

val libs = extensions.getByType<VersionCatalogsExtension>().named("libs")

// The Stow server the app talks to (AC-2), from the Gradle property
// `stow.baseUrl` (default in the root `gradle.properties`). Sign-in links
// (AC-7, AC-51) are opened for the same host.
val baseUrl: String = providers.gradleProperty("stow.baseUrl").get().trim()
val signInHost: String =
    requireNotNull(java.net.URI(baseUrl).host) { "stow.baseUrl must be an absolute URL with a host, was $baseUrl" }

// Applied by id and configured without AGP types, so build-logic compiles
// where AGP is not on its classpath (the agent sandbox). AGP 9 compiles Kotlin
// itself (built-in Kotlin), so `org.jetbrains.kotlin.android` is not applied.
pluginManager.apply("com.android.application")
pluginManager.apply("org.jetbrains.kotlin.plugin.compose")
extensions.getByName("android").withGroovyBuilder {
    setProperty("namespace", "app.stow.android")
    setProperty("compileSdk", ANDROID_COMPILE_SDK)
    setProperty("compileSdkMinor", ANDROID_COMPILE_SDK_MINOR)
    "defaultConfig" {
        setProperty("applicationId", "app.stow.android")
        setProperty("minSdk", ANDROID_MIN_SDK)
        setProperty("targetSdk", ANDROID_COMPILE_SDK)
        setProperty("versionCode", 1)
        setProperty("versionName", "0.1.0")
        "buildConfigField"("String", "BASE_URL", "\"$baseUrl\"")
        @Suppress("UNCHECKED_CAST")
        (getProperty("manifestPlaceholders") as MutableMap<String, Any>)["signInHost"] = signInHost
    }
    "buildFeatures" {
        setProperty("buildConfig", true)
    }
}
extensions.configure<KotlinAndroidProjectExtension> {
    jvmToolchain(21)
}
dependencies {
    "implementation"(project(":shared:ui"))
    "implementation"(libs.findLibrary("androidx-activity-compose").get())
    "implementation"(libs.findLibrary("androidx-work-runtime").get())
    "implementation"(libs.findLibrary("koin-core").get())
    "implementation"(libs.findLibrary("ktor-client-android").get())
    // AGP 9 built-in Kotlin does not pick a kotlin-test variant itself, so the
    // JUnit 5 one is named, as in `server` (kotlin.test.Test comes from it).
    "testImplementation"(kotlin("test-junit5"))
    "testImplementation"(platform(libs.findLibrary("junit-bom").get()))
    "testImplementation"(libs.findLibrary("junit-jupiter").get())
    "testRuntimeOnly"(libs.findLibrary("junit-platform-launcher").get())
}
// Android unit tests (`test<Variant>UnitTest`) run on the JUnit Platform.
tasks.withType<Test>().configureEach {
    useJUnitPlatform()
}
// CI proves the debug app builds (plan 003, "App shells"; AC-1, AC-2).
tasks.named("check") {
    dependsOn("assembleDebug")
}
