package app.stow.client

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * T-1 dependency direction (AC-4): `shared/client` and `shared/ui` depend only
 * on `shared/domain`, `shared/planner`, `shared/api` (and `shared/ui` on
 * `shared/client`) and on libraries in the architecture table; nothing in
 * `shared/` depends on `server` or `apps/` (CLAUDE.md "Architecture rules",
 * architecture "Repository layout" and "Toolchain and libraries", plan 003
 * "Modules" and "Libraries").
 *
 * This is a static check, like slice 001's `PurityTest`. It finds the
 * repository root from the Gradle test working directory, reads the modules'
 * `build.gradle.kts` files and `gradle/libs.versions.toml`, maps every
 * declared library (catalog alias, bundle, raw coordinate or Compose plugin
 * accessor) to its Maven coordinate and checks it against an allow list taken
 * from the architecture table. It also scans the main source sets for imports
 * of server or app packages. The scanner is tested on samples too, so a broken
 * scanner cannot pass silently.
 */
class DependencyDirectionTest {
    private val sharedModules = listOf("domain", "planner", "api", "client", "ui")

    /** Project dependencies each new module may have (plan 003, "Modules"). */
    private val allowedProjects =
        mapOf(
            "client" to setOf(":shared:domain", ":shared:planner", ":shared:api"),
            "ui" to setOf(":shared:domain", ":shared:planner", ":shared:api", ":shared:client"),
        )

    /** A library the architecture table allows, matched on group and artifact prefix. */
    private class Allowed(
        val group: Regex,
        val artifact: Regex = Regex(".*"),
    )

    /**
     * Architecture "Toolchain and libraries", the client-side rows, and plan 003
     * "Libraries". Server-only libraries (Ktor server, Exposed, JDBC drivers,
     * HikariCP, Flyway, SLF4J, Logback, mail) are deliberately absent.
     */
    private val allowedLibraries =
        listOf(
            // Kotlin standard library and kotlin.test.
            Allowed(Regex("""org\.jetbrains\.kotlin""")),
            Allowed(
                Regex("""org\.jetbrains\.kotlinx"""),
                Regex("""kotlinx-(datetime|serialization|coroutines|html)(-.*)?"""),
            ),
            // Compose Multiplatform, its resources and UI tests.
            Allowed(Regex("""org\.jetbrains\.compose(\..+)?""")),
            // JetBrains Navigation Compose and Lifecycle ViewModel.
            Allowed(Regex("""org\.jetbrains\.androidx\.(navigation|lifecycle)""")),
            Allowed(Regex("""io\.insert-koin""")),
            // Ktor client only, never Ktor server.
            Allowed(Regex("""io\.ktor"""), Regex("""ktor-(?!server).*""")),
            Allowed(Regex("""app\.cash\.sqldelight""")),
            // The small Apache-2.0 helper that hosts Compose in the Android activity.
            Allowed(Regex("""androidx\.activity"""), Regex("""activity-compose""")),
            // Tests: JUnit 5 and Kotest assertions.
            Allowed(Regex("""org\.junit(\..+)?""")),
            Allowed(Regex("""io\.kotest"""), Regex("""kotest-assertions-.*""")),
        )

    private fun repoRoot(): File {
        val start = File(System.getProperty("user.dir")).absoluteFile
        return generateSequence(start) { it.parentFile }
            .firstOrNull { File(it, "settings.gradle.kts").isFile && File(it, "shared/planner").isDirectory }
            ?: error("No repository root with settings.gradle.kts above $start")
    }

    private fun buildFile(module: String): String {
        val file = File(repoRoot(), "shared/$module/build.gradle.kts")
        assertTrue(file.isFile, "$file should exist")
        return file.readText()
    }

    // ---- Scanner -------------------------------------------------------------

    /** The script without comments, so commented-out lines are not counted. */
    private fun codeOnly(script: String): String =
        script
            .replace(Regex("""/\*[\s\S]*?\*/"""), " ")
            .replace(Regex("""//[^\n]*"""), " ")

    /** Project paths referenced as `project(":a:b")` or type-safe `projects.a.b`. */
    private fun projectDependencies(script: String): Set<String> {
        val code = codeOnly(script)
        val quoted = Regex("""project\(\s*(?:path\s*=\s*)?"(:[^"]+)"""").findAll(code).map { it.groupValues[1] }
        val typeSafe =
            Regex("""\bprojects((?:\.\w+)+)""").findAll(code).map { match ->
                match.groupValues[1]
                    .split('.')
                    .filter { it.isNotEmpty() }
                    .joinToString(":", prefix = ":") { kebab(it) }
            }
        return (quoted + typeSafe).toSet()
    }

    private fun kebab(name: String): String = name.replace(Regex("([a-z0-9])([A-Z])"), "$1-$2").lowercase()

    /** The catalog's libraries and bundles, keyed by alias normalised to dots. */
    private class Catalog(
        val libraries: Map<String, String>,
        val bundles: Map<String, List<String>>,
    )

    private fun normalise(alias: String): String = alias.replace('-', '.').replace('_', '.').lowercase()

    private fun parseCatalog(toml: String): Catalog {
        val libraries = mutableMapOf<String, String>()
        val bundles = mutableMapOf<String, List<String>>()
        var section = ""
        toml.lines().map { it.substringBefore('#').trim() }.filter { it.isNotEmpty() }.forEach { line ->
            if (line.startsWith("[")) {
                section = line.trim('[', ']').trim()
                return@forEach
            }
            val alias = normalise(line.substringBefore('=').trim())
            val value = line.substringAfter('=').trim()
            when (section) {
                "libraries" -> {
                    val module = Regex("""module\s*=\s*"([^"]+)"""").find(value)?.groupValues?.get(1)
                    val group = Regex("""group\s*=\s*"([^"]+)"""").find(value)?.groupValues?.get(1)
                    val name = Regex("""\bname\s*=\s*"([^"]+)"""").find(value)?.groupValues?.get(1)
                    val plain = Regex("""^"([^":]+:[^":]+)(:[^"]*)?"$""").find(value)?.groupValues?.get(1)
                    val coordinate = module ?: plain ?: if (group != null && name != null) "$group:$name" else null
                    if (coordinate != null) libraries[alias] = coordinate
                }

                "bundles" -> {
                    bundles[alias] = Regex(""""([^"]+)"""").findAll(value).map { normalise(it.groupValues[1]) }.toList()
                }
            }
        }
        return Catalog(libraries, bundles)
    }

    /** The coordinates a `libs.…` accessor stands for; plugins and versions are not libraries. */
    private fun catalogEntries(
        parts: List<String>,
        catalog: Catalog,
    ): List<String> =
        when (parts.first()) {
            "plugins", "versions" -> {
                emptyList()
            }

            "bundles" -> {
                val alias = normalise(parts.drop(1).joinToString("."))
                catalog.bundles[alias]?.map { catalog.libraries[it] ?: "unknown catalog alias: $it" }
                    ?: listOf("unknown catalog bundle: $alias")
            }

            else -> {
                val alias = normalise(parts.joinToString("."))
                listOf(catalog.libraries[alias] ?: "unknown catalog alias: $alias")
            }
        }

    /**
     * Every library the script declares, as `group:artifact`, or as
     * `unknown catalog alias: x` when the alias is not in the catalog.
     */
    private fun libraryDependencies(
        script: String,
        catalog: Catalog,
    ): Set<String> {
        val code = codeOnly(script)
        val found = mutableSetOf<String>()
        Regex("""\blibs((?:\.\w+)+)""").findAll(code).forEach { match ->
            found += catalogEntries(match.groupValues[1].split('.').filter { it.isNotEmpty() }, catalog)
        }
        Regex(""""([A-Za-z][\w.\-]*):([\w.\-]+)(:[^"]*)?"""").findAll(code).forEach { match ->
            found += "${match.groupValues[1]}:${match.groupValues[2]}"
        }
        // Compose plugin accessors such as `compose.runtime` or `compose.desktop.currentOs`.
        Regex("""(?<![\w.])compose\.(\w+(?:\.\w+)*)""").findAll(code).forEach { match ->
            found += "org.jetbrains.compose:${match.groupValues[1]}"
        }
        return found
    }

    private fun isAllowed(coordinate: String): Boolean {
        val group = coordinate.substringBefore(':', missingDelimiterValue = "")
        val artifact = coordinate.substringAfter(':', missingDelimiterValue = "")
        if (group.isEmpty() || artifact.isEmpty() || coordinate.contains(' ')) return false
        return allowedLibraries.any { it.group.matches(group) && it.artifact.matches(artifact) }
    }

    /** Imports of server or app code in a source file. */
    private val forbiddenImport = Regex("""\bimport\s+app\.stow\.(server|android|ios|helper)\b""")

    private fun mainSources(module: String): List<File> {
        val src = File(repoRoot(), "shared/$module/src")
        return src
            .listFiles()
            .orEmpty()
            .filter { it.isDirectory && !it.name.endsWith("Test") }
            .flatMap { dir -> dir.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList() }
    }

    // ---- The repository ------------------------------------------------------

    @Test
    fun `AC-4 client depends only on the domain planner and api modules`() {
        val projects = projectDependencies(buildFile("client"))

        val extra = projects - allowedProjects.getValue("client")
        assertTrue(extra.isEmpty(), "shared/client may not depend on $extra")
    }

    @Test
    fun `AC-4 ui depends on client and otherwise only on the domain planner and api modules`() {
        val projects = projectDependencies(buildFile("ui"))

        assertTrue(":shared:client" in projects, "shared/ui should depend on shared/client, found $projects")
        val extra = projects - allowedProjects.getValue("ui")
        assertTrue(extra.isEmpty(), "shared/ui may not depend on $extra")
    }

    @Test
    fun `AC-4 nothing in shared depends on server or apps`() {
        val found =
            sharedModules.flatMap { module ->
                projectDependencies(buildFile(module))
                    .filter { it == ":server" || it.startsWith(":server:") || it.startsWith(":apps") }
                    .map { "shared/$module -> $it" }
            }

        assertTrue(found.isEmpty(), "shared modules depend on server or apps:\n" + found.joinToString("\n"))
    }

    @Test
    fun `AC-4 no shared main source imports server or app code`() {
        val found =
            sharedModules.flatMap { module ->
                mainSources(module).flatMap { file ->
                    forbiddenImport
                        .findAll(file.readText())
                        .map { "${file.relativeTo(repoRoot())}: ${it.value}" }
                        .toList()
                }
            }

        assertTrue(found.isEmpty(), "shared main sources import server or app code:\n" + found.joinToString("\n"))
    }

    @Test
    fun `AC-4 client and ui use only libraries from the architecture table`() {
        val catalog = parseCatalog(File(repoRoot(), "gradle/libs.versions.toml").readText())

        val found =
            listOf("client", "ui").flatMap { module ->
                libraryDependencies(buildFile(module), catalog)
                    .filterNot { isAllowed(it) }
                    .map { "shared/$module -> $it" }
            }

        assertTrue(found.isEmpty(), "libraries outside the architecture table:\n" + found.joinToString("\n"))
    }

    /**
     * T-29 (AC-4): the convention plugins `shared/client` and `shared/ui` apply (`stow.client-multiplatform`
     * and the `stow.kotlin-multiplatform` it applies) add libraries too, so they are held to the same allow
     * list. `stow.lint` adds build tools (ktlint, detekt), not libraries. `kotlin("test")` is
     * the Kotlin test library.
     */
    @Test
    fun `AC-4 the convention plugins of client and ui add only libraries from the architecture table`() {
        val catalog = parseCatalog(File(repoRoot(), "gradle/libs.versions.toml").readText())
        val plugins = File(repoRoot(), "build-logic/src/main/kotlin")
        val applied = listOf("stow.client-multiplatform", "stow.kotlin-multiplatform")
        val scripts = applied.map { File(plugins, "$it.gradle.kts") }
        scripts.forEach { assertTrue(it.isFile, "$it should exist") }
        listOf("client", "ui").forEach { module ->
            assertTrue("stow.client-multiplatform" in buildFile(module), "shared/$module should apply the plugin")
        }

        val found =
            scripts.flatMap { script ->
                val text = script.readText()
                val kotlinTest =
                    Regex("""\bkotlin\(\s*"([\w-]+)"\s*\)""")
                        .findAll(codeOnly(text))
                        .filter { it.groupValues[1].startsWith("test") }
                        .map { "org.jetbrains.kotlin:kotlin-${it.groupValues[1]}" }
                (libraryDependencies(text, catalog) + kotlinTest)
                    .filterNot { isAllowed(it) }
                    .map { "${script.name} -> $it" }
            }

        assertTrue(found.isEmpty(), "convention plugins add libraries outside the table:\n" + found.joinToString("\n"))
    }

    @Test
    fun `AC-4 the convention plugins of client and ui add no project dependency on server or apps`() {
        val plugins = File(repoRoot(), "build-logic/src/main/kotlin")
        val found =
            listOf("stow.client-multiplatform", "stow.kotlin-multiplatform").flatMap { name ->
                projectDependencies(File(plugins, "$name.gradle.kts").readText())
                    .filter { it == ":server" || it.startsWith(":apps") }
                    .map { "$name -> $it" }
            }

        assertTrue(
            found.isEmpty(),
            "convention plugins tie shared modules to server or apps:\n" + found.joinToString("\n"),
        )
    }

    // ---- The scanner itself --------------------------------------------------

    private val sampleCatalog =
        parseCatalog(
            """
            [versions]
            ktor = "3.6.2"

            [libraries]
            ktor-client-core = { module = "io.ktor:ktor-client-core", version.ref = "ktor" }
            ktor-server-core = { module = "io.ktor:ktor-server-core", version.ref = "ktor" }
            koin_core = { group = "io.insert-koin", name = "koin-core", version = "4.0.0" }
            exposed-core = "org.jetbrains.exposed:exposed-core:1.6.1"
            logback-classic = { module = "ch.qos.logback:logback-classic", version = "1.6.8" }

            [bundles]
            server = ["ktor-server-core", "exposed-core"]

            [plugins]
            kotlin-multiplatform = { id = "org.jetbrains.kotlin.multiplatform", version.ref = "kotlin" }
            """.trimIndent(),
        )

    @Test
    fun `AC-4 the scanner finds project dependencies in every notation`() {
        val script =
            """
            dependencies {
                implementation(project(":shared:domain"))
                api(project(path = ":shared:api"))
                implementation(projects.shared.planner)
                implementation(projects.apps.android)
                // implementation(project(":server"))
            }
            """.trimIndent()

        assertEquals(
            setOf(":shared:domain", ":shared:api", ":shared:planner", ":apps:android"),
            projectDependencies(script),
        )
    }

    @Test
    fun `AC-4 the scanner maps catalog aliases bundles raw coordinates and compose accessors`() {
        val script =
            """
            commonMain.dependencies {
                implementation(libs.ktor.client.core)
                implementation(libs.koin.core)
                implementation(libs.bundles.server)
                implementation("ch.qos.logback:logback-classic:1.6.8")
                implementation(compose.runtime)
                implementation(libs.no.such.thing)
            }
            plugins { alias(libs.plugins.kotlin.multiplatform) }
            """.trimIndent()

        assertEquals(
            setOf(
                "io.ktor:ktor-client-core",
                "io.insert-koin:koin-core",
                "io.ktor:ktor-server-core",
                "org.jetbrains.exposed:exposed-core",
                "ch.qos.logback:logback-classic",
                "org.jetbrains.compose:runtime",
                "unknown catalog alias: no.such.thing",
            ),
            libraryDependencies(script, sampleCatalog),
        )
    }

    @Test
    fun `AC-4 the allow list rejects server-only and unknown libraries`() {
        listOf(
            "io.ktor:ktor-server-core",
            "org.jetbrains.exposed:exposed-core",
            "org.mariadb.jdbc:mariadb-java-client",
            "com.zaxxer:HikariCP",
            "org.slf4j:slf4j-api",
            "ch.qos.logback:logback-classic",
            "com.google.firebase:firebase-analytics",
            "unknown catalog alias: no.such.thing",
        ).forEach { assertTrue(!isAllowed(it), "should be rejected: $it") }
    }

    @Test
    fun `AC-4 the allow list accepts the libraries plan 003 names`() {
        listOf(
            "org.jetbrains.kotlin:kotlin-test",
            "org.jetbrains.kotlinx:kotlinx-coroutines-core",
            "org.jetbrains.kotlinx:kotlinx-coroutines-test",
            "org.jetbrains.kotlinx:kotlinx-serialization-json",
            "org.jetbrains.kotlinx:kotlinx-datetime",
            "org.jetbrains.compose:runtime",
            "org.jetbrains.compose.material3:material3",
            "org.jetbrains.compose.components:components-resources",
            "org.jetbrains.androidx.navigation:navigation-compose",
            "org.jetbrains.androidx.lifecycle:lifecycle-viewmodel-compose",
            "io.insert-koin:koin-compose",
            "io.ktor:ktor-client-core",
            "io.ktor:ktor-client-mock",
            "io.ktor:ktor-serialization-kotlinx-json",
            "app.cash.sqldelight:sqlite-driver",
            "androidx.activity:activity-compose",
        ).forEach { assertTrue(isAllowed(it), "should be accepted: $it") }
    }

    @Test
    fun `AC-4 the import scanner catches server and app imports`() {
        assertTrue(forbiddenImport.containsMatchIn("import app.stow.server.routes.MeResponse"))
        assertTrue(forbiddenImport.containsMatchIn("import app.stow.android.MainActivity"))
        assertTrue(!forbiddenImport.containsMatchIn("import app.stow.api.StowJson"))
        assertTrue(!forbiddenImport.containsMatchIn("import app.stow.serverless.Thing"))
    }
}
