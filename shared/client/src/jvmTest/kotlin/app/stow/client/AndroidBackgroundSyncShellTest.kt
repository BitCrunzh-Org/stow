package app.stow.client

import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Spec 004 T-14 background sync in `apps/android` (AC-21, and AC-13, AC-14 with the app closed; ADR-0015):
 * static checks of the build, the WorkManager adapter and the app's wiring that need no Android SDK, so they
 * run in the agent sandbox as well as in CI (as [AndroidRemindersShellTest]). What one run does is tested with
 * fakes in `shared/client` (`BackgroundSyncTest`, `BackgroundSyncSwitchTest`) and `apps/android/src/test`
 * (`FiredRemindersSyncSoonTest`).
 *
 * What the tests expect:
 * - The version catalog has a library entry for `androidx.work:work-runtime` (the library table row
 *   "Background sync (phone)"), and the Android app's build (its `build.gradle.kts` or the `stow.android-app`
 *   convention plugin) adds it as `implementation` through the catalog, never by a written coordinate. No
 *   shared module uses WorkManager (apps depend on the shared modules, never the other way round).
 * - A `CoroutineWorker` subclass runs `BackgroundSync` and maps `BackgroundResult.RETRY` to `Result.retry()`
 *   and SUCCESS to `Result.success()`. No work data is used, so no task text goes into WorkManager's database
 *   (design §8); the existing log scan (`PrivacyScanTest`) covers "never logs".
 * - A `SyncSchedule` implementation enqueues unique periodic work with `ExistingPeriodicWorkPolicy.KEEP`, a
 *   `NetworkType.CONNECTED` constraint and `BACKGROUND_SYNC_INTERVAL`; `requestSoon` enqueues unique one-time
 *   work; `stop` cancels unique work.
 * - `StowApplication` starts a `BackgroundSyncSwitch` (periodic sync on at app start when signed in, off on
 *   sign-out), the app makes a `BackgroundSync`, and `FiredReminders` gets `syncSoon`.
 * - Already in slice 003 `SyncEngine` but not called by the Android shell before this task (AC-21 "at once
 *   when the app ... comes to the foreground or gets the network back"): a lifecycle start or resume calls
 *   `onForeground`, a stop or pause calls `onBackground`, and a network callback's `onAvailable` calls
 *   `onNetworkBack`; the manifest asks for `ACCESS_NETWORK_STATE` for that callback. App start is already
 *   covered (`StowApp` starts the engine while signed in).
 *
 * Not checked here: an expedited request. With minSdk 26 an expedited `CoroutineWorker` must also provide
 * `getForegroundInfo` (a notification) on Android 11 and older, so a plain network-constrained one-time job is
 * enough for "soon".
 */
class AndroidBackgroundSyncShellTest {
    private fun repoRoot(): File {
        val start = File(System.getProperty("user.dir")).absoluteFile
        return generateSequence(start) { it.parentFile }
            .firstOrNull { File(it, "settings.gradle.kts").isFile && File(it, "shared/planner").isDirectory }
            ?: error("No repository root with settings.gradle.kts above $start")
    }

    private val root by lazy { repoRoot() }
    private val app by lazy { File(root, "apps/android") }

    /** Code without comments. */
    private fun codeOnly(source: String): String =
        source
            .replace(Regex("""/\*[\s\S]*?\*/"""), " ")
            .replace(Regex("""(?<!:)//[^\n]*"""), " ")

    private fun sourcesUnder(dir: File): List<File> =
        dir
            .walkTopDown()
            .onEnter { it.name != "build" }
            .filter { it.isFile && it.extension == "kt" }
            .toList()

    private val mainFiles: List<File> by lazy { sourcesUnder(File(app, "src/main")) }

    private val mainCode: Map<File, String> by lazy { mainFiles.associateWith { codeOnly(it.readText()) } }

    private val allMainCode: String by lazy { mainCode.values.joinToString("\n") }

    private fun filesMatching(rule: Regex): List<File> {
        val matching = mainCode.filterValues { rule.containsMatchIn(it) }
        return matching.keys.toList()
    }

    private val catalog: String by lazy { File(root, "gradle/libs.versions.toml").readText() }

    private val androidBuilds: String by lazy {
        listOf("apps/android/build.gradle.kts", "build-logic/src/main/kotlin/stow.android-app.gradle.kts")
            .map { File(root, it) }
            .filter { it.isFile }
            .joinToString("\n") { codeOnly(it.readText()) }
    }

    /** The catalog alias of `androidx.work:work-runtime`, or null. */
    private fun workAlias(): String? {
        val entry = Regex("""(?m)^\s*([\w-]+)\s*=\s*\{[^}\n]*module\s*=\s*"androidx\.work:work-runtime"""")
        return entry.find(catalog)?.groupValues?.get(1)
    }

    @Test
    fun `AC-21 the version catalog has WorkManager`() {
        assertTrue(workAlias() != null, "gradle/libs.versions.toml should have a library for $WORK_RUNTIME")
    }

    @Test
    fun `AC-21 the Android app adds WorkManager through the version catalog`() {
        val alias = workAlias() ?: error("gradle/libs.versions.toml has no library for androidx.work:work-runtime")
        val dotted = Regex.escape(alias.replace('-', '.'))
        val byName = """findLibrary\s*\(\s*"${Regex.escape(alias)}"\s*\)"""
        val viaCatalog = Regex(""""?implementation"?\s*\(\s*libs\s*\.\s*($byName|$dotted\b)""")

        assertTrue(viaCatalog.containsMatchIn(androidBuilds), "the Android build should add $alias as implementation")
        assertTrue(
            !androidBuilds.contains("androidx.work:work-runtime:"),
            "WorkManager's version lives in the catalog, not in a build script",
        )
    }

    @Test
    fun `AC-21 only the Android app uses WorkManager`() {
        val shared = File(root, "shared")
        val found =
            shared
                .walkTopDown()
                .onEnter { it.name != "build" && !it.name.endsWith("Test") }
                .filter { it.isFile && (it.extension == "kt" || it.name.endsWith(".gradle.kts")) }
                .filter { codeOnly(it.readText()).contains(Regex("""\bandroidx\.work\b|work-runtime""")) }
                .map { it.relativeTo(root).path }
                .toList()

        assertEquals(emptyList(), found, "shared modules stay free of WorkManager")
    }

    private val workerSubclass = Regex("""\)\s*:\s*CoroutineWorker\s*\(""")

    @Test
    fun `AC-21 a CoroutineWorker runs the background sync and maps its result`() {
        val workers = filesMatching(workerSubclass)
        assertTrue(workers.isNotEmpty(), "apps/android should have a CoroutineWorker subclass")
        val worker = workers.joinToString("\n") { mainCode.getValue(it) }

        assertTrue(Regex("""\bBackgroundSync\b""").containsMatchIn(worker), "the worker runs BackgroundSync")
        assertTrue(Regex("""\bBackgroundResult\.RETRY\b""").containsMatchIn(worker), "the worker reads RETRY")
        assertTrue(Regex("""\bResult\.retry\s*\(\s*\)""").containsMatchIn(worker), "RETRY becomes Result.retry()")
        assertTrue(Regex("""\bResult\.success\s*\(\s*\)""").containsMatchIn(worker), "SUCCESS becomes Result.success()")
    }

    @Test
    fun `AC-21 the background sync puts no task data into WorkManager`() {
        val workData = Regex("""\binputData\b|\bsetInputData\b|\bworkDataOf\b|\bsetProgress\w*\b|\bData\.Builder\b""")
        val found = filesMatching(workData).map { it.relativeTo(root).path }

        assertEquals(emptyList(), found, "work requests carry no data; the worker reads the phone's store")
    }

    private val scheduleImpl = Regex("""[)\w]\s*:\s*([\w.]+\s*,\s*)*SyncSchedule\b""")

    private fun scheduleCode(): String {
        val files = filesMatching(scheduleImpl)
        assertTrue(files.isNotEmpty(), "apps/android should implement SyncSchedule")
        return files.joinToString("\n") { mainCode.getValue(it) }
    }

    @Test
    fun `AC-21 the periodic sync is unique periodic work that keeps a running schedule`() {
        val code = scheduleCode()

        assertTrue(code.contains("enqueueUniquePeriodicWork"), "the periodic sync is unique periodic work")
        assertTrue(code.contains("ExistingPeriodicWorkPolicy.KEEP"), "an app start keeps the existing schedule")
        assertTrue(Regex("""\bPeriodicWorkRequest""").containsMatchIn(code), "it builds a periodic work request")
    }

    @Test
    fun `AC-21 the periodic sync runs only with a network and at the background sync interval`() {
        val code = scheduleCode()

        assertTrue(code.contains("NetworkType.CONNECTED"), "the work needs a connected network")
        assertTrue(Regex("""\bBACKGROUND_SYNC_INTERVAL\b""").containsMatchIn(code), "it uses BACKGROUND_SYNC_INTERVAL")
    }

    @Test
    fun `AC-13 a sync soon is unique one-time work and sign-out cancels the background sync`() {
        val code = scheduleCode()

        assertTrue(code.contains("enqueueUniqueWork"), "requestSoon enqueues unique one-time work")
        assertTrue(Regex("""\bOneTimeWorkRequest""").containsMatchIn(code), "it builds a one-time work request")
        assertTrue(code.contains("cancelUniqueWork"), "stop cancels the unique work")
    }

    @Test
    fun `AC-21 the app starts the background sync switch and makes the background sync`() {
        val application = codeOnly(File(app, "src/main/kotlin/app/stow/android/StowApplication.kt").readText())

        assertTrue(Regex("""\bBackgroundSyncSwitch\b""").containsMatchIn(application), "StowApplication starts it")
        assertTrue(Regex("""\bBackgroundSync\s*\(""").containsMatchIn(allMainCode), "the app makes a BackgroundSync")
    }

    @Test
    fun `AC-13 the notification buttons ask for a sync soon`() {
        assertTrue(
            Regex("""\bsyncSoon\s*=""").containsMatchIn(allMainCode),
            "the app passes syncSoon to FiredReminders",
        )
        assertTrue(Regex("""\brequestSoon\b""").containsMatchIn(allMainCode), "syncSoon is SyncSchedule.requestSoon")
    }

    /** The body of each function in [code], by name (up to the next function); a name can occur more than once. */
    private fun functions(code: String): List<Pair<String, String>> {
        val starts = Regex("""\bfun\s+(?:[\w.]+\.)?(\w+)\s*\(""").findAll(code).toList()
        return starts.withIndex().map { (i, match) ->
            val end = starts.getOrNull(i + 1)?.range?.first ?: code.length
            match.groupValues[1] to code.substring(match.range.first, end)
        }
    }

    /** Whether one of [entries] in some main file calls [target], itself or through functions of the same file. */
    private fun reaches(
        entries: Set<String>,
        target: String,
        codes: Collection<String> = mainCode.values,
    ): Boolean =
        codes.any { code ->
            val bodies = functions(code)

            fun calls(
                text: String,
                names: Set<String>,
            ) = names.any { Regex("""\b$it\s*\(""").containsMatchIn(text) }
            var reaching = setOf(target)
            while (true) {
                val more = bodies.filter { (_, body) -> calls(body, reaching) }.map { it.first }.toSet() + reaching
                if (more == reaching) break
                reaching = more
            }
            bodies.any { (name, body) -> name in entries && calls(body.substringAfter("{"), reaching) }
        }

    @Test
    fun `AC-21 coming to the foreground syncs at once`() {
        assertTrue(reaches(setOf("onStart", "onResume"), "onForeground"), "onStart or onResume calls onForeground")
        assertTrue(reaches(setOf("onStop", "onPause"), "onBackground"), "onStop or onPause calls onBackground")
    }

    @Test
    fun `AC-21 getting the network back syncs at once`() {
        assertTrue(
            Regex("""\bregister(Default)?NetworkCallback\s*\(""").containsMatchIn(allMainCode),
            "the app listens for the network with ConnectivityManager",
        )
        assertTrue(reaches(setOf("onAvailable"), "onNetworkBack"), "the network callback's onAvailable calls it")
    }

    @Test
    fun `AC-21 the manifest may watch the network`() {
        val file = File(app, "src/main/AndroidManifest.xml")
        val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
        val manifest = factory.newDocumentBuilder().parse(file).documentElement
        val nodes = manifest.getElementsByTagName("uses-permission")
        val permissions = (0 until nodes.length).map { (nodes.item(it) as Element).getAttributeNS(ANDROID_NS, "name") }

        assertTrue(ACCESS_NETWORK_STATE in permissions, "the manifest should ask for $ACCESS_NETWORK_STATE")
    }

    @Test
    fun `AC-21 the call-path check finds calls in samples and ignores names that are only mentioned`() {
        val sample =
            """
            override fun onStart() { super.onStart(); resumed() }
            private fun resumed() = engine.onForeground()
            override fun onStop() { val note = "onBackground" }
            """.trimIndent()

        assertTrue(reaches(setOf("onStart"), "onForeground", listOf(sample)), "onStart reaches it through resumed()")
        assertTrue(!reaches(setOf("onStop"), "onBackground", listOf(sample)), "a name in a string is not a call")
        assertTrue(!reaches(setOf("onPause"), "onForeground", listOf(sample)), "a missing entry reaches nothing")
    }

    private companion object {
        const val ANDROID_NS = "http://schemas.android.com/apk/res/android"
        const val WORK_RUNTIME = "androidx.work:work-runtime"
        const val ACCESS_NETWORK_STATE = "android.permission.ACCESS_NETWORK_STATE"
    }
}
