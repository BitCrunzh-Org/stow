// Convention plugin for the JVM-only modules (plan 002, "Modules": `server`).
// `./gradlew check` runs ktlint (Spotless), detekt and the JUnit 5 tests.

plugins {
    id("org.jetbrains.kotlin.jvm")
    id("stow.lint")
}

kotlin {
    jvmToolchain(21)
}

tasks.withType<Test>().configureEach {
    useJUnitPlatform()
}
