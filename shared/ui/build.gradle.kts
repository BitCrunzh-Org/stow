plugins {
    id("stow.client-multiplatform")
    id("org.jetbrains.compose")
    id("org.jetbrains.kotlin.plugin.compose")
}

kotlin {
    // Compose's Wasm runtime (Skiko) loads only in a browser, not in Node.js,
    // so this module's Wasm tests run in headless Chrome instead of Node.
    wasmJs {
        // Compose UI tests need a webpack bundle to load Skiko (CMP-4906).
        binaries.executable()
        browser {
            testTask {
                useKarma {
                    useChromeHeadless()
                }
            }
        }
    }

    sourceSets {
        commonMain.dependencies {
            api(project(":shared:client"))
            implementation(libs.compose.foundation)
            // T-16 UI foundation: Material 3 screens, Danish strings in Compose
            // resources (AC-42), Koin modules for the app shells.
            implementation(libs.compose.material3)
            implementation(libs.compose.components.resources)
            implementation(libs.koin.core)
            implementation(libs.koin.compose)
        }
        jvmTest.dependencies {
            implementation(libs.compose.ui.test)
            implementation(libs.ktor.client.mock)
        }
    }
}

detekt {
    // Adds the Compose naming rule to the shared lint set-up (stow.lint).
    config.from(file("detekt.yml"))
}

compose.resources {
    // Res lives with the UI code; only this module reads its strings.
    packageOfResClass = "app.stow.ui.resources"
    publicResClass = false
    generateResClass = always
}

// The same Wasm tests run in the browser task above (wasmJsBrowserTest).
tasks.named("wasmJsNodeTest") {
    enabled = false
}
