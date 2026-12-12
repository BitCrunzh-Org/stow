package app.stow.client

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * T-1 build set-up (AC-1): the build knows the slice 003 modules and the
 * version catalog has the libraries plan 003 "Libraries" names. This is a
 * static check of `settings.gradle.kts`, `gradle/libs.versions.toml` and the
 * convention plugins; it matches Maven coordinates and plugin ids, not alias
 * names, so the implementer may name the aliases freely.
 */
class BuildSetupTest {
    private fun repoRoot(): File {
        val start = File(System.getProperty("user.dir")).absoluteFile
        return generateSequence(start) { it.parentFile }
            .firstOrNull { File(it, "settings.gradle.kts").isFile && File(it, "shared/planner").isDirectory }
            ?: error("No repository root with settings.gradle.kts above $start")
    }

    private fun read(path: String): String {
        val file = File(repoRoot(), path)
        assertTrue(file.isFile, "$file should exist")
        return file.readText()
    }

    private val catalog by lazy { read("gradle/libs.versions.toml") }

    private fun assertInCatalog(
        what: String,
        vararg anyOf: String,
    ) {
        assertTrue(
            anyOf.any { catalog.contains(it) },
            "the version catalog should have $what (one of ${anyOf.toList()})",
        )
    }

    @Test
    fun `AC-1 settings include the client and ui modules`() {
        val settings = read("settings.gradle.kts")

        assertTrue(settings.contains("\":shared:client\""), "settings.gradle.kts should include :shared:client")
        assertTrue(settings.contains("\":shared:ui\""), "settings.gradle.kts should include :shared:ui")
    }

    @Test
    fun `AC-1 settings know the Android app module`() {
        val settings = read("settings.gradle.kts")

        assertTrue(settings.contains("\":apps:android\""), "settings.gradle.kts should name :apps:android")
        read("apps/android/build.gradle.kts")
    }

    @Test
    fun `AC-1 the version catalog has the Android Gradle Plugin`() {
        assertInCatalog("the Android Gradle Plugin", "com.android.tools.build:gradle", "\"com.android.application\"")
    }

    @Test
    fun `AC-1 the version catalog has Compose Multiplatform and its compiler plugin`() {
        assertInCatalog(
            "Compose Multiplatform",
            "\"org.jetbrains.compose\"",
            "org.jetbrains.compose:compose-gradle-plugin",
        )
        assertInCatalog(
            "the Compose compiler plugin",
            "\"org.jetbrains.kotlin.plugin.compose\"",
            "org.jetbrains.kotlin:compose-compiler-gradle-plugin",
        )
    }

    @Test
    fun `AC-1 the version catalog has Navigation Compose and Lifecycle ViewModel`() {
        assertInCatalog("JetBrains Navigation Compose", "org.jetbrains.androidx.navigation:navigation-compose")
        assertInCatalog("JetBrains Lifecycle ViewModel", "org.jetbrains.androidx.lifecycle:lifecycle-viewmodel")
    }

    @Test
    fun `AC-1 the version catalog has Koin Ktor client SQLDelight coroutines and activity-compose`() {
        assertInCatalog("Koin", "io.insert-koin:koin-core")
        assertInCatalog("the Ktor client", "io.ktor:ktor-client-core")
        assertInCatalog("SQLDelight", "app.cash.sqldelight")
        assertInCatalog("kotlinx-coroutines", "org.jetbrains.kotlinx:kotlinx-coroutines-core")
        assertInCatalog("activity-compose", "androidx.activity:activity-compose")
    }

    @Test
    fun `AC-1 the convention plugins read the stow android switch`() {
        val plugins =
            File(repoRoot(), "build-logic/src/main")
                .walkTopDown()
                .filter { it.isFile && (it.extension == "kts" || it.extension == "kt") }
                .joinToString("\n") { it.readText() }

        assertTrue(plugins.contains("stow.android"), "the convention plugins should read -Pstow.android (ADR-0014)")
        assertTrue(plugins.contains("ANDROID_HOME"), "the convention plugins should look for ANDROID_HOME (ADR-0014)")
        assertTrue(
            plugins.contains("ANDROID_SDK_ROOT"),
            "the convention plugins should look for ANDROID_SDK_ROOT (ADR-0014)",
        )
        assertTrue(plugins.contains("sdk.dir"), "the convention plugins should look for sdk.dir (ADR-0014)")
    }
}
