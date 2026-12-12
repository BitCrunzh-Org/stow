plugins {
    id("stow.client-multiplatform")
}

kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":shared:domain"))
            api(project(":shared:planner"))
            api(project(":shared:api"))
        }
    }
}
