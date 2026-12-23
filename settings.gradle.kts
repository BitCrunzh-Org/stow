rootProject.name = "stow"

pluginManagement {
    includeBuild("build-logic")
    repositories {
        // build-logic puts AGP on the build classpath when the Android switch
        // is on, so plugin resolution needs Google's Maven too (ADR-0014).
        google {
            content {
                includeGroupByRegex("androidx\\..*")
                includeGroupByRegex("com\\.android(\\..*)?")
                includeGroupByRegex("com\\.google\\.android(\\..*)?")
                includeGroupByRegex("com\\.google\\.testing\\.platform")
            }
        }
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
include(":apps:helper-web")

// The Android build switch (ADR-0014 decision 2): `apps/android` is included
// only where it is on. Settings scripts cannot call build-logic, so this repeats
// the rule; its specification is AndroidSwitch.kt and AndroidSwitchTest in
// build-logic (the only other copy is in build-logic/build.gradle.kts):
// -Pstow.android=true|false wins, else a non-blank ANDROID_HOME or
// ANDROID_SDK_ROOT, else a non-blank sdk.dir in local.properties.
fun sdkDirInLocalProperties(): Boolean {
    val localProperties = layout.rootDirectory.file("local.properties")
    if (!localProperties.asFile.isFile) return false
    val text = providers.fileContents(localProperties).asText.get()
    val properties = java.util.Properties().apply { load(java.io.StringReader(text)) }
    return !properties.getProperty("sdk.dir").isNullOrBlank()
}

val androidEnabled: Boolean =
    providers
        .gradleProperty("stow.android")
        .orNull
        ?.trim()
        ?.lowercase()
        ?.toBooleanStrictOrNull()
        ?: (
            listOf("ANDROID_HOME", "ANDROID_SDK_ROOT").any { !providers.environmentVariable(it).orNull.isNullOrBlank() } ||
                sdkDirInLocalProperties()
        )

// Published for the convention plugins: Project.isAndroidEnabled() in
// build-logic reads this value instead of computing the switch again.
gradle.extensions.extraProperties["stow.androidEnabled"] = androidEnabled

if (androidEnabled) {
    include(":apps:android")
}
