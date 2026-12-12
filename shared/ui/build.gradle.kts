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
        }
        jvmTest.dependencies {
            implementation(libs.compose.ui.test)
        }
    }
}

// The same Wasm tests run in the browser task above (wasmJsBrowserTest).
tasks.named("wasmJsNodeTest") {
    enabled = false
}
