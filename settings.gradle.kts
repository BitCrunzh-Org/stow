rootProject.name = "stow"

pluginManagement {
    includeBuild("build-logic")
    repositories {
        gradlePluginPortal()
        mavenCentral()
    }
}

dependencyResolutionManagement {
    repositories {
        // Only Android artifacts (AGP, AndroidX, the Compose libraries Compose
        // Multiplatform builds on) come from Google's Maven repository (ADR-0014).
        google {
            content {
                includeGroupByRegex("androidx\\..*")
                includeGroupByRegex("com\\.android(\\..*)?")
                includeGroupByRegex("com\\.google\\.android(\\..*)?")
                includeGroupByRegex("com\\.google\\.testing\\.platform")
            }
        }
        mavenCentral()
    }
}

include(":shared:domain")
include(":shared:planner")
include(":shared:api")
include(":shared:client")
include(":shared:ui")
include(":server")
// Always included; it builds the Android app only where the Android switch is
// on (ADR-0014, `stow.android-app` in build-logic).
include(":apps:android")
