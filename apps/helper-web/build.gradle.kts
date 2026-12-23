// The helper web app (plan 005, ADR-0004): Compose for Web on Kotlin/Wasm.
// `:apps:helper-web:wasmJsBrowserDistribution` builds the files a server hands out.

plugins {
    id("org.jetbrains.kotlin.multiplatform")
    id("org.jetbrains.compose")
    id("org.jetbrains.kotlin.plugin.compose")
    id("stow.lint")
}

kotlin {
    @OptIn(org.jetbrains.kotlin.gradle.ExperimentalWasmDsl::class)
    wasmJs {
        outputModuleName = "helper-web"
        browser {
            commonWebpackConfig {
                outputFileName = "helper-web.js"
            }
            testTask {
                useKarma { useChromeHeadless() }
            }
        }
        binaries.executable()
    }

    sourceSets {
        wasmJsMain.dependencies {
            implementation(project(":shared:ui"))
            implementation(libs.compose.foundation)
            implementation(libs.compose.components.resources)
            // T-5: the browser's fetch, which also sends the session cookie.
            implementation(libs.ktor.client.js)
        }
        wasmJsTest.dependencies {
            implementation(kotlin("test"))
        }
    }
}

detekt {
    // Adds the Compose naming rule to the shared lint set-up (stow.lint).
    config.from(file("detekt.yml"))
}

compose.resources {
    packageOfResClass = "app.stow.helperweb.resources"
    publicResClass = false
    generateResClass = always
}
