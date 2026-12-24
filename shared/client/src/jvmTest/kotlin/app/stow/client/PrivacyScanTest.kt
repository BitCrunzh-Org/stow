package app.stow.client

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * T-29 privacy checks (AC-45): `shared/client`, `shared/ui` and the app shells log no task text, notes,
 * emails or tokens, the Ktor client logs no bodies or headers, and the apps contain no analytics,
 * crash-reporting or advertising SDKs (design §8.1, §8.5, §8.6, §8.7).
 *
 * A static check like slice 001's `PurityTest`, placed in `shared/client` so it runs in the agent sandbox
 * (plan 003 "Test strategy"); it reads the repository's files by path and builds nothing.
 *
 * Readings chosen:
 * - "log no task text, notes, emails or tokens" is checked as "log nothing at all": these modules have no
 *   log that leaves the phone, and any log call is one argument away from holding task text. So no
 *   `println`/`print`, `printStackTrace`, `System.out`/`System.err`, `android.util.Log`, Napier, Kermit,
 *   Timber, SLF4J, `java.util.logging`, kotlin-logging, `Logger`, `console.log`, `NSLog`/`os_log`, and no
 *   Ktor `Logging` plugin in any of their main sources (Kotlin, Java, and Swift once `apps/ios` exists).
 * - The dependency list is what the build declares: the version catalog, every build script of the
 *   `shared` and `apps` modules, the convention plugins in `build-logic`, the root and settings scripts, and the
 *   iOS package files once `apps/ios` exists. The resolved (transitive) list needs Google's Maven, which the
 *   sandbox cannot reach (OQ-13), so it is not read here.
 *
 * Every scanner is tested on samples too, so a broken scanner cannot pass silently. [NoHttpLoggingTest] and
 * `AndroidShellTest` hold the earlier, narrower checks; this one covers all three code bases at once.
 */
class PrivacyScanTest {
    private fun repoRoot(): File {
        val start = File(System.getProperty("user.dir")).absoluteFile
        return generateSequence(start) { it.parentFile }
            .firstOrNull { File(it, "settings.gradle.kts").isFile && File(it, "shared/planner").isDirectory }
            ?: error("No repository root with settings.gradle.kts above $start")
    }

    // ---- Logging -------------------------------------------------------------

    /**
     * Code without comments, so a comment that mentions `println` is not a finding. A `//` right after a
     * colon is the start of an address (`https://`), not a comment.
     */
    private fun codeOnly(source: String): String =
        source
            .replace(Regex("""/\*[\s\S]*?\*/"""), " ")
            .replace(Regex("""(?<!:)//[^\n]*"""), " ")

    private val logCalls =
        listOf(
            Regex("""\bprintln\s*\("""),
            Regex("""(?<![\w.])print\s*\("""),
            Regex("""\bprintStackTrace\s*\("""),
            Regex("""\bSystem\s*\.\s*(out|err)\b"""),
            Regex("""\bandroid\.util\.Log\b"""),
            Regex("""(?<![\w.])Log\s*\.\s*(v|d|i|w|e|wtf|println)\s*\("""),
            Regex("""\bNapier\b|\bio\.github\.aakira\.napier\b"""),
            Regex("""\bco\.touchlab\.kermit\b|(?<![\w.])Logger\s*\.\s*(v|d|i|w|e|a)\s*[({]"""),
            Regex("""\bTimber\b"""),
            Regex("""\borg\.slf4j\b|\bLoggerFactory\b"""),
            Regex("""\bjava\.util\.logging\b"""),
            Regex("""\bKotlinLogging\b|\bmu\.KLogger\b|\bio\.github\.oshai\b"""),
            Regex("""(?<![\w.])(Logger|logger|log)\s*\.\s*(trace|debug|info|warn|warning|error|log)\s*\("""),
            Regex("""\bconsole\s*(\?\.|[.\[])"""),
            Regex("""\bNSLog\s*\(|\bos_log\s*\(|\bos\.Logger\b|\bimport\s+os\b"""),
            Regex("""\bio\.ktor\.client\.plugins\.logging\b|\binstall\s*\(\s*Logging\b"""),
        )

    private fun logFindings(source: String): List<String> {
        val code = codeOnly(source)
        return logCalls.flatMap { rule -> rule.findAll(code).map { it.value.trim() }.toList() }
    }

    /** The web app also has a page and a script of its own (slice 005 T-26). */
    private val sourceExtensions = setOf("kt", "java", "swift", "m", "js", "mjs", "html")

    /** Main source sets: every `src/<set>` that is not a test set (`commonMain`, `jvmMain`, `main`, `release` …). */
    private fun mainSources(module: File): List<File> =
        File(module, "src")
            .listFiles()
            .orEmpty()
            .filter { it.isDirectory && !it.name.endsWith("Test") && it.name != "test" && it.name != "androidTest" }
            .flatMap { dir -> dir.walkTopDown().filter { it.isFile && it.extension in sourceExtensions }.toList() }

    /** The iOS shell, once it exists: Swift and Objective-C files outside build output and tests. */
    private fun iosSources(): List<File> {
        val ios = File(repoRoot(), "apps/ios")
        if (!ios.isDirectory) return emptyList()
        return ios
            .walkTopDown()
            .onEnter { it.name != "build" && !it.name.endsWith("Tests") && it.name != "DerivedData" }
            .filter { it.isFile && it.extension in setOf("swift", "m") }
            .toList()
    }

    private fun phoneSources(): List<File> {
        val root = repoRoot()
        return listOf("shared/client", "shared/ui", "apps/android", "apps/helper-web")
            .map { File(root, it) }
            .filter { it.isDirectory }
            .flatMap { mainSources(it) } + iosSources()
    }

    @Test
    fun `AC-45 the log scan reads the main sources of shared client shared ui and the Android shell`() {
        val root = repoRoot()
        val sources = phoneSources().map { it.relativeTo(root).invariantSeparatorsPath }

        listOf("shared/client/src/commonMain/", "shared/ui/src/commonMain/", "apps/android/src/main/").forEach { dir ->
            assertTrue(sources.any { it.startsWith(dir) }, "the log scan found no sources under $dir")
        }
    }

    @Test
    fun `AC-45 the log scan reads the main sources of the helper web app`() {
        // Slice 005 T-1a: the web app says control names aloud, and a name can hold a task title.
        val root = repoRoot()
        val sources = phoneSources().map { it.relativeTo(root).invariantSeparatorsPath }

        listOf("kotlin/app/stow/helperweb/Main.kt", "resources/start.js", "resources/index.html").forEach {
            assertTrue("apps/helper-web/src/wasmJsMain/$it" in sources, "the scans do not read the web app's $it")
        }
    }

    @Test
    fun `AC-45 shared client shared ui and the app shells log nothing that could hold task text or tokens`() {
        val root = repoRoot()
        val found =
            phoneSources().flatMap { file ->
                logFindings(file.readText()).map { "${file.relativeTo(root)}: $it" }
            }

        assertTrue(
            found.isEmpty(),
            "log calls in the phone code (task text, notes, emails and tokens must never be logged):\n" +
                found.joinToString("\n"),
        )
    }

    @Test
    fun `AC-45 the log scanner finds log calls in samples`() {
        listOf(
            "println(task.title)",
            "print(note)",
            "e.printStackTrace()",
            "System.out.write(token.encodeToByteArray())",
            "System.err.write(bytes)",
            "import android.util.Log",
            "Log.d(TAG, title)",
            "Log.wtf(TAG, email)",
            "Napier.d(title)",
            "import co.touchlab.kermit.Logger",
            "Logger.i { title }",
            "Timber.d(title)",
            "private val log = LoggerFactory.getLogger(Foo::class.java)",
            "import java.util.logging.Logger",
            "private val logger = KotlinLogging.logger {}",
            "logger.info(\"sent ${'$'}title\")",
            "log.debug(token)",
            "console.log(title)",
            "js(\"console.table(plan)\")",
            "globalThis.console?.error(title)",
            "console['log'](title)",
            "NSLog(\"%@\", title)",
            "os_log(\"%@\", title)",
            "import io.ktor.client.plugins.logging.LogLevel",
            "install(Logging) { level = LogLevel.ALL }",
        ).forEach { sample -> assertEquals(1, logFindings(sample).size, "should find one log call in: $sample") }
    }

    @Test
    fun `AC-45 the log scanner leaves ordinary code and comments alone`() {
        listOf(
            "val printed = blueprint(title)",
            "fun printable(): Boolean = true",
            "// println(task.title) is not allowed here",
            "/* Log.d(TAG, title) */",
            "val logo = painterResource(Res.drawable.logo)",
            "dialog.dismiss()",
            "catalog.entries()",
            "install(ContentNegotiation) { json(StowJson) }",
            "val login = Login(email)",
            "Modifier.testTag(\"log\")",
        ).forEach { sample -> assertEquals(emptyList(), logFindings(sample), "should find nothing in: $sample") }
    }

    // ---- Tracking SDKs -------------------------------------------------------

    /**
     * Analytics, crash-reporting and advertising SDKs, as group or artifact fragments (lower case). Firebase is
     * banned whole (Analytics, Crashlytics, Performance and Messaging all report to Google).
     */
    private val trackingSdks =
        listOf(
            "firebase",
            "crashlytics",
            "io.sentry",
            "sentry-",
            "bugsnag",
            "appcenter",
            "mixpanel",
            "amplitude",
            "com.segment",
            "segment.analytics",
            "analytics-kotlin",
            "google-analytics",
            "play-services-analytics",
            "play-services-measurement",
            "play-services-ads",
            "admob",
            "com.facebook",
            "facebook-",
            "flurry",
            "datadog",
            "newrelic",
            "instabug",
            "io.embrace",
            "posthog",
            "appsflyer",
            "com.adjust",
            "io.branch",
            "onesignal",
            "countly",
            "matomo",
            "rollbar",
            "raygun",
            "logrocket",
            "applovin",
            "unity3d.ads",
            "ironsource",
        )

    private fun trackingFindings(text: String): List<String> {
        val lower = text.lowercase()
        return trackingSdks.filter { it in lower }
    }

    /** The version catalog without TOML comments. */
    private fun catalogCode(toml: String): String = toml.lines().joinToString("\n") { it.substringBefore('#') }

    private val iosPackageFiles = setOf("Podfile", "Podfile.lock", "Package.swift", "Package.resolved", "Cartfile")

    /** Every file that declares what the apps are built from. */
    private fun dependencyFiles(): List<File> {
        val root = repoRoot()
        val moduleScripts =
            listOf("shared", "apps")
                .map { File(root, it) }
                .filter { it.isDirectory }
                .flatMap { dir ->
                    dir
                        .walkTopDown()
                        .onEnter { it.name != "build" && it.name != "src" }
                        .filter { it.isFile && it.name == "build.gradle.kts" }
                        .toList()
                }
        val conventionPlugins =
            File(root, "build-logic/src/main/kotlin")
                .walkTopDown()
                .filter { it.isFile && it.name.endsWith(".gradle.kts") }
                .toList()
        val rootScripts =
            listOf("settings.gradle.kts", "build.gradle.kts", "build-logic/build.gradle.kts")
                .map { File(root, it) }
                .filter { it.isFile }
        val iosPackages =
            File(root, "apps/ios")
                .takeIf { it.isDirectory }
                ?.walkTopDown()
                ?.onEnter { it.name != "build" && it.name != "DerivedData" }
                ?.filter { it.isFile && (it.name in iosPackageFiles || it.extension == "pbxproj") }
                ?.toList()
                .orEmpty()
        return moduleScripts + conventionPlugins + rootScripts + iosPackages
    }

    @Test
    fun `AC-45 the version catalog holds no analytics crash-reporting or advertising SDK`() {
        val catalog = File(repoRoot(), "gradle/libs.versions.toml")
        assertTrue(catalog.isFile, "$catalog should exist")

        val found = trackingFindings(catalogCode(catalog.readText()))

        assertTrue(found.isEmpty(), "tracking SDKs in the version catalog: $found")
    }

    @Test
    fun `AC-45 no build script declares an analytics crash-reporting or advertising SDK`() {
        val root = repoRoot()
        val files = dependencyFiles()
        val names = files.map { it.relativeTo(root).invariantSeparatorsPath }
        listOf("shared/client/build.gradle.kts", "shared/ui/build.gradle.kts", "apps/android/build.gradle.kts")
            .forEach { assertTrue(it in names, "the dependency scan should read $it; read $names") }

        val found =
            files.flatMap { file ->
                val text = if (file.extension == "kts") codeOnly(file.readText()) else file.readText()
                trackingFindings(text).map { "${file.relativeTo(root)}: $it" }
            }

        assertTrue(found.isEmpty(), "tracking SDKs in the build:\n" + found.joinToString("\n"))
    }

    @Test
    fun `AC-45 no build applies a tracking Gradle plugin`() {
        val pluginIds =
            Regex("""com\.google\.gms\.google-services|com\.google\.firebase\.\w+|io\.sentry\.\w+|com\.bugsnag\.\w+""")
        val root = repoRoot()
        val found =
            (dependencyFiles() + File(root, "gradle/libs.versions.toml")).flatMap { file ->
                pluginIds.findAll(file.readText()).map { "${file.relativeTo(root)}: ${it.value}" }.toList()
            }

        assertTrue(found.isEmpty(), "tracking Gradle plugins in the build:\n" + found.joinToString("\n"))
    }

    @Test
    fun `AC-45 the Android app ships no Google services config file`() {
        val app = File(repoRoot(), "apps/android")
        val configs =
            app
                .walkTopDown()
                .onEnter { it.name != "build" }
                .filter { it.isFile && it.name in setOf("google-services.json", "GoogleService-Info.plist") }
                .toList()

        assertTrue(configs.isEmpty(), "Firebase/Google services config files: $configs")
    }

    @Test
    fun `AC-45 the tracking scanner finds SDKs in samples and passes the libraries plan 003 names`() {
        listOf(
            "implementation(\"com.google.firebase:firebase-crashlytics-ktx:19.0.0\")",
            "firebase-bom = { module = \"com.google.firebase:firebase-bom\", version = \"34.0.0\" }",
            "sentry = { module = \"io.sentry:sentry-kotlin-multiplatform\", version = \"0.12.0\" }",
            "implementation(\"com.bugsnag:bugsnag-android:6.0.0\")",
            "implementation(\"com.microsoft.appcenter:appcenter-crashes:5.0.0\")",
            "implementation(\"com.mixpanel.android:mixpanel-android:8.0.0\")",
            "implementation(\"com.amplitude:analytics-android:1.0.0\")",
            "implementation(\"com.segment.analytics.kotlin:android:1.0.0\")",
            "implementation(\"com.google.android.gms:play-services-ads:23.0.0\")",
            "implementation(\"com.facebook.android:facebook-core:17.0.0\")",
            "pod 'Firebase/Analytics'",
        ).forEach { sample -> assertTrue(trackingFindings(sample).isNotEmpty(), "should be found: $sample") }

        listOf(
            "io.ktor:ktor-client-core",
            "io.ktor:ktor-client-android",
            "io.ktor:ktor-client-content-negotiation",
            "app.cash.sqldelight:android-driver",
            "org.jetbrains.compose.material3:material3",
            "org.jetbrains.compose.components:components-resources",
            "org.jetbrains.androidx.navigation:navigation-compose",
            "androidx.activity:activity-compose",
            "io.insert-koin:koin-compose",
            "org.jetbrains.kotlinx:kotlinx-serialization-json",
        ).forEach { assertEquals(emptyList(), trackingFindings(it), "wrongly flagged: $it") }
    }

    // ---- HTTPS only ----------------------------------------------------------

    @Test
    fun `AC-45 the default Stow server address is https`() {
        val properties = java.util.Properties()
        File(repoRoot(), "gradle.properties").reader().use { properties.load(it) }
        val baseUrl = properties.getProperty("stow.baseUrl")

        assertTrue(baseUrl != null, "gradle.properties should set stow.baseUrl")
        assertTrue(baseUrl.trim().startsWith("https://"), "stow.baseUrl should be an https address, was $baseUrl")
    }

    /** In any quotes, as the web app's JavaScript has them; one in backquotes in the midst of words is a comment. */
    private val address = Regex("""(["']|[(=:,+]\s*`)[^"'`\n]*\b(https?|wss?)://[^"'`\n]*""")

    @Test
    fun `AC-45 the phone code names no server address of its own`() {
        val root = repoRoot()
        val found =
            phoneSources().flatMap { file ->
                val withoutNamespaces = codeOnly(file.readText()).replace("http://schemas.android.com/", "")
                address.findAll(withoutNamespaces).map { "${file.relativeTo(root)}: ${it.value}" }.toList()
            }

        assertTrue(
            found.isEmpty(),
            "task data goes only to the configured Stow server (BuildConfig / Info.plist), " +
                "so no address is written in code:\n" + found.joinToString("\n"),
        )
    }

    @Test
    fun `AC-45 the address scanner finds a written address but not one in a comment`() {
        assertTrue(address.containsMatchIn(codeOnly("val url = \"https://api.example.com/track\"")))
        assertTrue(address.containsMatchIn(codeOnly("HttpClient().get(\"http://10.0.2.2:8080/v1/me\")")))
        assertTrue(address.containsMatchIn(codeOnly("new WebSocket('wss://example.com')")))
        assertTrue(address.containsMatchIn(codeOnly("fetch(`https://example.com/${'$'}{id}`)")))
        assertFalse(address.containsMatchIn(codeOnly("// such as `https://stow.example.org`")))
        assertFalse(address.containsMatchIn(codeOnly(" * @param baseUrl such as `https://stow.example.org`.")))
    }

    // ---- Slice 004 reminders (spec 004 AC-24) ------------------------------
    //
    // T-16 widens the scans to the Android reminder code. The log, tracking-SDK and address scans above already
    // read every main source of `apps/android` (so the `reminders` package too) and every build script; the
    // reach test below pins that. The checks after it are new: the reminder code reaches no network by itself,
    // the manifest declares no push messaging, and the shown text stays in the phone-local notification (it is
    // never put in an intent or the stored schedule, and a task's note is never read).

    private val remindersPackage = "apps/android/src/main/kotlin/app/stow/android/reminders"

    private fun reminderSources(): List<File> {
        val dir = File(repoRoot(), remindersPackage)
        assertTrue(dir.isDirectory, "missing $dir")
        val files = dir.walkTopDown().filter { it.isFile && it.extension in sourceExtensions }.toList()
        assertTrue(files.isNotEmpty(), "$dir holds no sources to check")
        return files
    }

    /** Code without comments, imports and the package line. */
    private fun bodyOnly(source: String): String =
        codeOnly(source)
            .lines()
            .filterNot { it.trimStart().startsWith("import ") || it.trimStart().startsWith("package ") }
            .joinToString("\n")

    @Test
    fun `AC-24 the log tracking and address scans read the Android reminders package`() {
        val root = repoRoot()
        val sources = phoneSources().map { it.relativeTo(root).invariantSeparatorsPath }
        val reminders = reminderSources().map { it.relativeTo(root).invariantSeparatorsPath }

        assertTrue(reminders.all { it in sources }, "the phone scans miss: ${reminders.filterNot { it in sources }}")
    }

    private val networkCalls =
        listOf(
            Regex("""\bio\.ktor\b|\bHttpClient\b"""),
            Regex("""\bjava\.net\b|\bjavax\.net\b|\bHttpURLConnection\b|\bHttpsURLConnection\b"""),
            Regex("""(?<![\w.])(URL|Socket)\s*\("""),
            Regex("""\bokhttp3?\b|\bretrofit2?\b|\bVolley\b"""),
            Regex("""\bFirebaseMessaging\w*\b|\bRemoteMessage\b|\bMESSAGING_EVENT\b"""),
        )

    private fun networkFindings(source: String): List<String> {
        val code = codeOnly(source)
        return networkCalls.flatMap { rule -> rule.findAll(code).map { it.value.trim() }.toList() }
    }

    @Test
    fun `AC-24 the Android reminder code reaches no network and no push service by itself`() {
        val root = repoRoot()
        val found =
            reminderSources().flatMap { file ->
                networkFindings(file.readText()).map { "${file.relativeTo(root)}: $it" }
            }

        assertTrue(
            found.isEmpty(),
            "reminders are scheduled on the phone; task data goes to the Stow server only through shared/client:\n" +
                found.joinToString("\n"),
        )
    }

    @Test
    fun `AC-24 the network scanner finds network and push calls in samples and leaves ordinary code alone`() {
        listOf(
            "import io.ktor.client.HttpClient",
            "val client = HttpClient(Android)",
            "import java.net.URL",
            "URL(address).openConnection()",
            "val socket = Socket(host, 443)",
            "import okhttp3.OkHttpClient",
            "class Push : FirebaseMessagingService()",
            "override fun onMessageReceived(message: RemoteMessage) {}",
        ).forEach { sample -> assertTrue(networkFindings(sample).isNotEmpty(), "should find a call in: $sample") }

        listOf(
            "val uri = Uri.parse(\"package:${'$'}{activity.packageName}\")",
            "manager.createNotificationChannels(channels)",
            "// HttpClient is not used here",
            "val url = BuildConfig.STOW_BASE_URL",
        ).forEach { sample -> assertEquals(emptyList(), networkFindings(sample), "should find nothing in: $sample") }
    }

    @Test
    fun `AC-24 the Android manifest declares no push messaging service or permission`() {
        val root = repoRoot()
        val push = Regex("""com\.google\.firebase|MESSAGING_EVENT|c2dm|C2D_MESSAGE|FirebaseMessagingService""")
        val manifests =
            File(root, "apps/android/src")
                .listFiles()
                .orEmpty()
                .map { File(it, "AndroidManifest.xml") }
                .filter { it.isFile }
        assertTrue(manifests.isNotEmpty(), "apps/android has no manifest")

        val found =
            manifests.flatMap { manifest ->
                push.findAll(manifest.readText()).map { "${manifest.relativeTo(root)}: ${it.value}" }.toList()
            }

        assertTrue(found.isEmpty(), "push messaging in the Android manifest:\n" + found.joinToString("\n"))
    }

    /**
     * Where task text could leave the shown notification: put in an intent extra or in stored data, a task's
     * note read at all (it is never shown, spec 004 AC-7), or the shown text used anywhere but as the
     * notification's own words.
     */
    private val shownTextCalls = Regex("""\b(setContentTitle|setContentText|setTicker)\s*\(""")

    private fun taskTextFindings(source: String): List<String> {
        val body = bodyOnly(source)
        val stored = Regex("""\b(putExtra|putString|putStringSet|put)\s*\([^\n]*\.(title|note|notes|text)\b""")
        val note = Regex("""\.(note|notes)\b""")
        val title = Regex("""\.title\b""")
        val shownText = Regex("""\.text\b""")
        return body.lines().flatMap { line ->
            buildList {
                stored.find(line)?.let { add(it.value.trim()) }
                if (stored.find(line) == null) {
                    note.find(line)?.let { add(it.value) }
                    title.find(line)?.let { add(it.value) }
                    if (!shownTextCalls.containsMatchIn(line)) shownText.find(line)?.let { add(it.value) }
                }
            }
        }
    }

    @Test
    fun `AC-24 the reminder code keeps task text in the phone-local notification only`() {
        val root = repoRoot()
        val found =
            reminderSources().flatMap { file ->
                taskTextFindings(file.readText()).map { "${file.relativeTo(root)}: $it" }
            }

        assertTrue(
            found.isEmpty(),
            "task text in the reminder code outside the notification's own words (intents and the stored " +
                "schedule carry ids and keys only; the note is never read):\n" + found.joinToString("\n"),
        )
    }

    @Test
    fun `AC-24 the task text scanner finds text in intents stored data and notes in samples`() {
        listOf(
            "intent.putExtra(EXTRA_TITLE, task.title)",
            "intent.putExtra(\"text\", reminder.text)",
            "prefs.edit().putString(\"last\", shown.text).apply()",
            "json.put(\"note\", task.note)",
            ".setContentText(task.note)",
            "val words = occurrence.overrides?.title ?: task.title",
            "val label = reminder.text.take(20)",
        ).forEach { sample -> assertEquals(1, taskTextFindings(sample).size, "should find one in: $sample") }

        listOf(
            ".setContentTitle(reminder.text)",
            ".put(\"text\", notification.textKey.name)",
            "intent.putExtra(EXTRA_NOTIFICATION, reminder.notificationId)",
            "import app.stow.ui.text.NotificationText",
            "text = NotificationText::text,",
            ".setTitle(title)",
            "ReminderChannel.BUNDLE_AND_NOTES to R.string.channel_bundle_and_notes",
            "// reminder.text is never logged",
        ).forEach { sample -> assertEquals(emptyList(), taskTextFindings(sample), "should find nothing in: $sample") }
    }
}
