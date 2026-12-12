plugins {
    id("stow.client-multiplatform")
    id("org.jetbrains.compose")
    id("org.jetbrains.kotlin.plugin.compose")
}

kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":shared:client"))
            implementation(libs.compose.foundation)
        }
        jvmTest.dependencies {
            implementation(libs.compose.ui.test)
        }
    }
}
