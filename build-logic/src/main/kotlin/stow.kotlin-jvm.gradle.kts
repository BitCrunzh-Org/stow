// Convention plugin for the JVM-only modules (plan 002, "Modules": `server`).
// `./gradlew check` runs ktlint (Spotless), detekt and the JUnit 5 tests.

plugins {
    id("org.jetbrains.kotlin.jvm")
    id("com.diffplug.spotless")
    id("io.gitlab.arturbosch.detekt")
}

val libs = extensions.getByType<VersionCatalogsExtension>().named("libs")

kotlin {
    jvmToolchain(21)
}

tasks.withType<Test>().configureEach {
    useJUnitPlatform()
}

spotless {
    kotlin {
        target("src/**/*.kt")
        ktlint(libs.findVersion("ktlint").get().requiredVersion)
    }
    kotlinGradle {
        target("*.gradle.kts")
        ktlint(libs.findVersion("ktlint").get().requiredVersion)
    }
}

detekt {
    buildUponDefaultConfig = true
    source.setFrom(fileTree("src") { include("**/kotlin/**") })
}

tasks.named("check") {
    dependsOn("detekt")
}
