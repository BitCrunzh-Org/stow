plugins {
    // Loaded once here so all modules share the same Kotlin plugin classes.
    alias(libs.plugins.kotlin.multiplatform) apply false
    alias(libs.plugins.sqldelight) apply false
    id("stow.root-lint")
}

// The build-logic unit tests (the Android switch, ADR-0014) run in `./gradlew check`.
tasks.named("check") {
    dependsOn(gradle.includedBuild("build-logic").task(":test"))
}

// Both run Yarn. With the configuration cache they may run at the same time and
// disturb each other's packages; CI then now and then lacked yarn.lock or a
// package such as @js-joda/core (#89). So one runs after the other.
tasks.matching { it.name == "kotlinWasmNpmInstall" }.configureEach {
    mustRunAfter("kotlinWasmToolingSetup")
}
