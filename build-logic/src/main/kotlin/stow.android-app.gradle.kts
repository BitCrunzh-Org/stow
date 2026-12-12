// Convention plugin for `apps/android` (plan 003, "App shells"). The Android
// application is built only where the Android switch is on (ADR-0014); without
// an Android SDK the module only gets its sources linted.

import app.stow.buildlogic.ANDROID_COMPILE_SDK
import app.stow.buildlogic.ANDROID_MIN_SDK
import app.stow.buildlogic.isAndroidEnabled
import org.jetbrains.kotlin.gradle.dsl.KotlinAndroidProjectExtension

plugins {
    id("stow.lint")
}

val libs = extensions.getByType<VersionCatalogsExtension>().named("libs")

if (isAndroidEnabled()) {
    // Applied by id and configured without AGP types, so build-logic compiles
    // where AGP is not on its classpath (the agent sandbox).
    pluginManager.apply("com.android.application")
    pluginManager.apply("org.jetbrains.kotlin.android")
    pluginManager.apply("org.jetbrains.kotlin.plugin.compose")
    extensions.getByName("android").withGroovyBuilder {
        setProperty("namespace", "app.stow.android")
        setProperty("compileSdk", ANDROID_COMPILE_SDK)
        "defaultConfig" {
            setProperty("applicationId", "app.stow.android")
            setProperty("minSdk", ANDROID_MIN_SDK)
            setProperty("targetSdk", ANDROID_COMPILE_SDK)
            setProperty("versionCode", 1)
            setProperty("versionName", "0.1.0")
        }
    }
    extensions.configure<KotlinAndroidProjectExtension> {
        jvmToolchain(21)
    }
    dependencies {
        "implementation"(project(":shared:ui"))
        "implementation"(libs.findLibrary("androidx-activity-compose").get())
    }
    // CI proves the debug app builds (plan 003, "App shells"; AC-1, AC-2).
    tasks.named("check") {
        dependsOn("assembleDebug")
    }
}
