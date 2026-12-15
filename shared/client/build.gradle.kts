plugins {
    id("stow.client-multiplatform")
}

kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":shared:domain"))
            api(project(":shared:planner"))
            api(project(":shared:api"))
            // T-4 API client (`api` for the engine in the StowApi constructor). No logging plugin: the client logs no bodies or headers (AC-45).
            api(libs.ktor.client.core)
            implementation(libs.ktor.client.content.negotiation)
            implementation(libs.ktor.serialization.kotlinx.json)
        }
        commonTest.dependencies {
            implementation(libs.ktor.client.mock)
            implementation(libs.kotlinx.coroutines.test)
        }
    }
}
