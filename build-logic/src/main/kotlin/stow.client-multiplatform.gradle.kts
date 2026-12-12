// Convention plugin for `shared/client` and `shared/ui` (plan 003, ADR-0014):
// the shared targets (JVM for tests only, iOS, Wasm) plus the Android target,
// which is added only where the Android switch is on (see AndroidSwitch).

import app.stow.buildlogic.ANDROID_COMPILE_SDK
import app.stow.buildlogic.ANDROID_MIN_SDK
import app.stow.buildlogic.isAndroidEnabled
import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension

plugins {
    id("stow.kotlin-multiplatform")
}

if (isAndroidEnabled()) {
    // Applied by id and configured without AGP types, so build-logic compiles
    // where AGP is not on its classpath (the agent sandbox).
    pluginManager.apply("com.android.library")
    extensions.getByName("android").withGroovyBuilder {
        setProperty("namespace", "app.stow.${project.name}")
        setProperty("compileSdk", ANDROID_COMPILE_SDK)
        "defaultConfig" {
            setProperty("minSdk", ANDROID_MIN_SDK)
        }
    }
    extensions.configure<KotlinMultiplatformExtension> {
        androidTarget()
    }
}
