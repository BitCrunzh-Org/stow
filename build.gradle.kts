plugins {
    // Loaded once here so all modules share the same Kotlin plugin classes.
    alias(libs.plugins.kotlin.multiplatform) apply false
    id("stow.root-lint")
}
