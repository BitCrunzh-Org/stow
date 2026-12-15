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
