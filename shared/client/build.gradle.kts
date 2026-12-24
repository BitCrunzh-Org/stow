plugins {
    id("stow.client-multiplatform")
    alias(libs.plugins.sqldelight)
}

kotlin {
    compilerOptions {
        // DriverFactory is an expect class (plan 003 "store/DriverFactory.kt").
        freeCompilerArgs.add("-Xexpect-actual-classes")
    }
    sourceSets {
        commonMain.dependencies {
            api(project(":shared:domain"))
            api(project(":shared:planner"))
            api(project(":shared:api"))
            // T-4 API client (`api` for the engine in the StowApi constructor). No logging plugin: the client logs no bodies or headers (AC-45).
            api(libs.ktor.client.core)
            implementation(libs.ktor.client.content.negotiation)
            implementation(libs.ktor.serialization.kotlinx.json)
            // T-3 local store (`api` for SqlDriver in the SqlDelightStore constructor).
            api(libs.sqldelight.runtime)
            // T-8: Mutex so Undo and the sync engine take turns on the queue.
            // T-9: `api`, as the engine's plan is a StateFlow and start() takes a CoroutineScope.
            api(libs.kotlinx.coroutines.core)
        }
        commonTest.dependencies {
            implementation(libs.ktor.client.mock)
            implementation(libs.kotlinx.coroutines.test)
        }
        jvmMain.dependencies {
            // The JVM target is for tests only (ADR-0014): SQLite over JDBC.
            implementation(libs.sqldelight.sqlite.driver)
        }
        iosMain.dependencies {
            implementation(libs.sqldelight.native.driver)
        }
        // androidMain exists only where the Android switch is on (ADR-0014).
        findByName("androidMain")?.dependencies {
            implementation(libs.sqldelight.android.driver)
        }
    }
}

sqldelight {
    databases {
        create("StowDatabase") {
            // A sub-package, so the generated row classes do not clash with the store's own types.
            packageName.set("app.stow.client.store.db")
        }
    }
}

// The scans of sources, build files and the web app's page read these by path (slice 005 T-26). Without them as
// inputs, a change in another module would leave the tests up to date.
tasks.named<Test>("jvmTest") {
    // Failure messages in the CI log, not only in the report.
    testLogging { exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
    inputs
        .files(
            rootProject.fileTree("apps") { exclude("*/build/**", "*/src/*Test/**", "*/src/test/**/*.kt") },
            rootProject.fileTree("shared") {
                include("*/build.gradle.kts", "*/src/**")
                exclude("*/src/*Test/**", "*/src/*/composeResources/**/*.xml")
            },
            rootProject.fileTree("build-logic") { include("build.gradle.kts", "src/main/**") },
            rootProject.files(
                "build.gradle.kts",
                "settings.gradle.kts",
                "gradle.properties",
                "gradle/libs.versions.toml",
                "NOTICE",
            ),
        ).withPropertyName("scannedFiles")
        .withPathSensitivity(PathSensitivity.RELATIVE)
}
