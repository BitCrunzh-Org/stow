// ktlint (Spotless) and detekt for every module; `./gradlew check` runs both.

plugins {
    base
    id("com.diffplug.spotless")
    id("io.gitlab.arturbosch.detekt")
}

val libs = extensions.getByType<VersionCatalogsExtension>().named("libs")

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
