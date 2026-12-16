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
            // Composable functions are named like types (Compose API guidelines);
            // modules without Compose have none, so this changes nothing there.
            .editorConfigOverride(
                mapOf(
                    "ktlint_code_style" to "ktlint_official",
                    "ktlint_function_naming_ignore_when_annotated_with" to "Composable",
                ),
            )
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
