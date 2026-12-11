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
        mavenCentral()
    }
}

include(":shared:domain")
include(":shared:planner")
include(":shared:api")
include(":server")
