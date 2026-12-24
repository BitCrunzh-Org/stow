plugins {
    id("stow.kotlin-multiplatform")
}

kotlin {
    sourceSets {
        commonMain.dependencies {
            implementation(project(":shared:domain"))
        }
    }
}

// PurityTest reads the main sources of both modules by path.
tasks.named<Test>("jvmTest") {
    inputs
        .files(
            rootProject.fileTree("shared") {
                include("domain/src/**", "planner/src/**")
                exclude("*/src/*Test/**")
            },
        ).withPropertyName("scannedFiles")
        .withPathSensitivity(PathSensitivity.RELATIVE)
}
