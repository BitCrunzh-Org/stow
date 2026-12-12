// Convention plugin for `shared/client` and `shared/ui` (plan 003, ADR-0014):
// the shared targets (JVM for tests only, iOS, Wasm) plus the Android target,
// which is added only where the Android switch is on (see AndroidSwitch).

import app.stow.buildlogic.ANDROID_COMPILE_SDK
import app.stow.buildlogic.ANDROID_COMPILE_SDK_MINOR
import app.stow.buildlogic.ANDROID_MIN_SDK
import app.stow.buildlogic.isAndroidEnabled
import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension

plugins {
    id("stow.kotlin-multiplatform")
}

if (isAndroidEnabled()) {
    // AGP 9's Kotlin Multiplatform library plugin; it replaces
    // `com.android.library` + `androidTarget()`, and its target is configured
    // in `kotlin { android { } }`. Applied by id and configured without AGP
    // types, so build-logic compiles where AGP is not on its classpath (the
    // agent sandbox).
    pluginManager.apply("com.android.kotlin.multiplatform.library")
    val kotlinExtensions = (extensions.getByType<KotlinMultiplatformExtension>() as ExtensionAware).extensions
    val androidTarget = kotlinExtensions.findByName("android") ?: kotlinExtensions.getByName("androidLibrary")
    androidTarget.withGroovyBuilder {
        setProperty("namespace", "app.stow.${project.name}")
        setProperty("compileSdk", ANDROID_COMPILE_SDK)
        setProperty("minSdk", ANDROID_MIN_SDK)
    }
    // The KMP library target in AGP 9.5 has no `compileSdkMinor`; set it only
    // where the target offers it. The app (stow.android-app) always sets it.
    if (androidTarget.javaClass.methods.any { it.name == "setCompileSdkMinor" }) {
        androidTarget.withGroovyBuilder { setProperty("compileSdkMinor", ANDROID_COMPILE_SDK_MINOR) }
    }
}
