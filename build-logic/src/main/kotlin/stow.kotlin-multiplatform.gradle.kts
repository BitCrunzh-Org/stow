// Convention plugin for the shared Kotlin Multiplatform modules (plan 001, "Build").
// Targets: JVM, iOS and Wasm. `./gradlew check` runs ktlint (Spotless), detekt and
// the common tests on JVM (JUnit 5) and Wasm (Node). iOS is compiled on macOS only.

plugins {
    id("org.jetbrains.kotlin.multiplatform")
    id("stow.lint")
}

kotlin {
    jvmToolchain(21)

    jvm()
    iosArm64()
    iosSimulatorArm64()
    @OptIn(org.jetbrains.kotlin.gradle.ExperimentalWasmDsl::class)
    wasmJs {
        nodejs()
    }

    sourceSets {
        commonTest.dependencies {
            implementation(kotlin("test"))
        }
    }
}

tasks.withType<Test>().configureEach {
    // Android unit tests (`test<Variant>UnitTest`) run kotlin-test on JUnit 4.
    if (!name.endsWith("UnitTest")) {
        useJUnitPlatform()
    }
}
