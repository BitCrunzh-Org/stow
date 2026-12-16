package app.stow.client

import org.w3c.dom.Document
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * T-17 Android shell (AC-2, AC-7 Android, AC-44 Android, AC-45 part): static
 * checks of `apps/android` that need no Android SDK, so they run in the agent
 * sandbox as well as in CI (ADR-0014: `apps/android` itself is only built
 * where an SDK exists). Like [BuildSetupTest], they read the files; they do
 * not build the app. CI also runs `:apps:android:assembleDebug` through
 * `check` (plan 003 "Test strategy").
 *
 * What the tests expect (plan 003 "App shells"):
 * - `apps/android/src/main/AndroidManifest.xml`: `android:allowBackup="false"`;
 *   `android:dataExtractionRules="@xml/…"` whose `cloud-backup` and
 *   `device-transfer` sections include nothing and exclude every domain
 *   (`root` or `file`+`database`+`sharedpref`, `device_root` or the three
 *   `device_*` domains, and `external`, each with `path="."`); an optional
 *   `android:fullBackupContent` is `false` or excludes the same; the
 *   `INTERNET` permission; an `android:name` Application class.
 * - No plain HTTP in release: the release manifest (main, with
 *   `src/release/AndroidManifest.xml` overriding when it exists) has a
 *   `networkSecurityConfig` whose base config says
 *   `cleartextTrafficPermitted="false"` and no domain allows it, or (with no
 *   such config) `android:usesCleartextTraffic="false"`. A debug-only
 *   overlay (`src/debug/`) may allow HTTP to a local server.
 * - An exported activity with an App Links filter: `autoVerify="true"`, VIEW,
 *   DEFAULT, BROWSABLE, scheme `https` only, host from a manifest placeholder
 *   (`${name}`, set through `manifestPlaceholders` in the build scripts) and
 *   `android:path="/sign-in"` (AC-7, AC-51).
 * - Build scripts (`apps/android/build.gradle.kts` and the `stow.android-app`
 *   convention plugin): minSdk 26, targetSdk the newest stable (API 37,
 *   Android 17, on 2026-12-16), `buildConfig = true` and a String
 *   `BuildConfig.BASE_URL` read from the Gradle property `stow.baseUrl`,
 *   and `check` depends on `assembleDebug`.
 * - Sources: the Application starts Koin with `stowModules(…)`; `MainActivity`
 *   shows `StowApp()` and passes opened links to `handleOpenedUrl(…)` (plan
 *   003 `App.kt`); no logging and no analytics, crash or ads SDKs (AC-45).
 */
class AndroidShellTest {
    private fun repoRoot(): File {
        val start = File(System.getProperty("user.dir")).absoluteFile
        return generateSequence(start) { it.parentFile }
            .firstOrNull { File(it, "settings.gradle.kts").isFile && File(it, "shared/planner").isDirectory }
            ?: error("No repository root with settings.gradle.kts above $start")
    }

    private val app by lazy { File(repoRoot(), "apps/android") }

    private fun existing(file: File): File {
        assertTrue(file.isFile, "$file should exist")
        return file
    }

    private fun parse(file: File): Document =
        DocumentBuilderFactory
            .newInstance()
            .apply { isNamespaceAware = true }
            .newDocumentBuilder()
            .parse(existing(file))

    private fun Element.android(name: String): String = getAttributeNS(ANDROID_NS, name)

    private fun Element.children(tag: String): List<Element> {
        val nodes = getElementsByTagName(tag)
        return (0 until nodes.length).map { nodes.item(it) as Element }
    }

    private val mainManifest by lazy { parse(File(app, "src/main/AndroidManifest.xml")) }

    private val releaseManifest by lazy {
        File(app, "src/release/AndroidManifest.xml").takeIf { it.isFile }?.let { parse(it) }
    }

    private fun Document.application(): Element? = documentElement.children("application").firstOrNull()

    private val mainApplication by lazy {
        mainManifest.application() ?: fail("the main manifest should have an <application>")
    }

    /** An application attribute as the release build sees it: the release manifest wins over main. */
    private fun releaseAttribute(name: String): String =
        releaseManifest?.application()?.android(name)?.takeIf { it.isNotEmpty() } ?: mainApplication.android(name)

    /** `@xml/name` -> the variant's `res/xml/name.xml`, else main's. */
    private fun xmlResource(
        reference: String,
        variant: String,
    ): File {
        assertTrue(reference.startsWith("@xml/"), "$reference should point to an XML resource (@xml/…)")
        val name = reference.removePrefix("@xml/")
        val inVariant = File(app, "src/$variant/res/xml/$name.xml")
        return existing(if (inVariant.isFile) inVariant else File(app, "src/main/res/xml/$name.xml"))
    }

    private val buildScripts by lazy {
        listOf(
            File(app, "build.gradle.kts"),
            File(repoRoot(), "build-logic/src/main/kotlin/stow.android-app.gradle.kts"),
        ).filter { it.isFile }.joinToString("\n") { it.readText() }
    }

    private val buildLogicConstants by lazy {
        File(repoRoot(), "build-logic/src/main/kotlin")
            .walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .flatMap { CONST_INT.findAll(it.readText()) }
            .associate { it.groupValues[1] to it.groupValues[2].toInt() }
    }

    /** The SDK level set for [property] in the build scripts: a number or a build-logic `const val`. */
    private fun sdkLevel(property: String): Int {
        val match =
            Regex("\\b$property\\b").find(buildScripts)
                ?: fail("the Android build scripts should set $property")
        val window = buildScripts.substring(match.range.last + 1).take(SDK_WINDOW)
        return Regex("\\w+")
            .findAll(window)
            .map { it.value }
            .firstNotNullOfOrNull { it.toIntOrNull() ?: buildLogicConstants[it] }
            ?: fail("could not read the value of $property from the Android build scripts")
    }

    private fun mainSources(): List<File> =
        File(app, "src/main")
            .walkTopDown()
            .filter { it.isFile && (it.extension == "kt" || it.extension == "java") }
            .toList()

    private fun sourceOf(className: String): String =
        mainSources().firstOrNull { it.nameWithoutExtension == className }?.readText()
            ?: fail("apps/android/src/main should have a source file for $className")

    /** Domains excluded with `path="."` in [section], after checking it includes nothing. */
    private fun assertExcludesEverything(
        section: Element,
        what: String,
    ) {
        assertTrue(section.children("include").isEmpty(), "$what should include nothing")
        val domains =
            section
                .children("exclude")
                .filter { it.getAttribute("path") == "." }
                .map { it.getAttribute("domain") }
                .toSet()
        val appData = "root" in domains || domains.containsAll(listOf("file", "database", "sharedpref"))
        val deviceData =
            "device_root" in domains ||
                domains.containsAll(listOf("device_file", "device_database", "device_sharedpref"))
        assertTrue(appData, "$what should exclude the app's data (domain root, path .); excluded: $domains")
        assertTrue(
            deviceData,
            "$what should exclude device-protected data (domain device_root, path .); excluded: $domains",
        )
        assertTrue("external" in domains, "$what should exclude external app files (domain external, path .)")
    }

    private fun dataExtractionSection(tag: String): Element {
        val reference = mainApplication.android("dataExtractionRules")
        assertTrue(reference.isNotEmpty(), "the application should set android:dataExtractionRules (Android 12+)")
        val rules = parse(xmlResource(reference, "main")).documentElement
        assertEquals("data-extraction-rules", rules.tagName)
        return rules.children(tag).singleOrNull() ?: fail("the data extraction rules should have one <$tag>")
    }

    private val activities by lazy { mainApplication.children("activity") }

    private fun Element.actions() = children("action").map { it.android("name") }.toSet()

    private fun Element.categories() = children("category").map { it.android("name") }.toSet()

    private fun Element.data(attribute: String): List<String> {
        val values = children("data").map { it.android(attribute) }
        return values.filter { it.isNotEmpty() }
    }

    /** The one intent filter that opens `/sign-in` links. */
    private fun signInFilter(): Element {
        val filters =
            activities
                .flatMap { it.children("intent-filter") }
                .filter { VIEW in it.actions() && "/sign-in" in it.data("path") }
        assertEquals(1, filters.size, "one activity should have a VIEW intent filter with android:path=\"/sign-in\"")
        return filters.single()
    }

    @Test
    fun `AC-44 the Android app turns backups off`() {
        assertEquals("false", mainApplication.android("allowBackup"))
    }

    @Test
    fun `AC-44 no build variant turns Android backups back on`() {
        val manifests =
            File(app, "src")
                .listFiles()
                .orEmpty()
                .map { File(it, "AndroidManifest.xml") }
                .filter { it.isFile }
        for (manifest in manifests) {
            val value = parse(manifest).application()?.android("allowBackup").orEmpty()
            assertTrue(value.isEmpty() || value == "false", "$manifest should not set android:allowBackup=\"$value\"")
        }
    }

    @Test
    fun `AC-44 the data extraction rules exclude everything from cloud backup`() {
        assertExcludesEverything(dataExtractionSection("cloud-backup"), "<cloud-backup>")
    }

    @Test
    fun `AC-44 the data extraction rules exclude everything from device transfer`() {
        assertExcludesEverything(dataExtractionSection("device-transfer"), "<device-transfer>")
    }

    @Test
    fun `AC-44 full backup rules for older Android exclude everything when set`() {
        val reference = mainApplication.android("fullBackupContent")
        if (reference.isEmpty() || reference == "false") return
        val rules = parse(xmlResource(reference, "main")).documentElement
        assertEquals("full-backup-content", rules.tagName)
        assertExcludesEverything(rules, "<full-backup-content>")
    }

    @Test
    fun `AC-45 release builds allow no plain HTTP`() {
        val config = releaseAttribute("networkSecurityConfig")
        if (config.isEmpty()) {
            assertEquals(
                "false",
                releaseAttribute("usesCleartextTraffic"),
                "the release application should set android:usesCleartextTraffic=\"false\" " +
                    "(or a network security config that permits no cleartext)",
            )
            return
        }
        val root = parse(xmlResource(config, "release")).documentElement
        val base =
            root.children("base-config").singleOrNull()
                ?: fail("the release network config should have a <base-config>")
        assertEquals(
            "false",
            base.getAttribute("cleartextTrafficPermitted"),
            "release <base-config> cleartextTrafficPermitted",
        )
        val permitting =
            root.children("domain-config").filter { it.getAttribute("cleartextTrafficPermitted") == "true" }
        assertTrue(permitting.isEmpty(), "no release <domain-config> may permit cleartext traffic")
    }

    @Test
    fun `AC-45 the Android main and release sources hold no plain http address`() {
        val files =
            listOf("src/main", "src/release")
                .map { File(app, it) }
                .filter { it.isDirectory }
                .flatMap { dir -> dir.walkTopDown().filter { it.isFile && it.extension in SOURCE_EXTENSIONS }.toList() }
        for (file in files) {
            val withoutNamespaces = file.readText().replace("http://schemas.android.com/", "")
            assertTrue("http://" !in withoutNamespaces, "$file should hold no http:// address (release is HTTPS only)")
        }
    }

    @Test
    fun `AC-2 the Android app may reach the Stow server`() {
        val permissions = mainManifest.documentElement.children("uses-permission").map { it.android("name") }
        assertTrue(
            "android.permission.INTERNET" in permissions,
            "the manifest should ask for android.permission.INTERNET",
        )
    }

    @Test
    fun `AC-7 Android opens sign-in links in an exported activity with a browsable VIEW filter`() {
        val filter = signInFilter()
        assertTrue(
            filter.categories().containsAll(listOf(DEFAULT, BROWSABLE)),
            "the /sign-in filter needs DEFAULT and BROWSABLE",
        )
        val activity = filter.parentNode as Element
        assertEquals("true", activity.android("exported"), "the activity that opens /sign-in links must be exported")
    }

    @Test
    fun `AC-7 the sign-in link filter asks Android to verify App Links`() {
        assertEquals("true", signInFilter().android("autoVerify"))
    }

    @Test
    fun `AC-7 the sign-in link filter accepts only https`() {
        assertEquals(setOf("https"), signInFilter().data("scheme").toSet())
    }

    @Test
    fun `AC-7 the sign-in link host is a manifest placeholder the build sets`() {
        val hosts = signInFilter().data("host").toSet()
        assertEquals(1, hosts.size, "the /sign-in filter should name one host; found $hosts")
        val placeholder =
            PLACEHOLDER.matchEntire(hosts.single())?.groupValues?.get(1)
                ?: fail("the /sign-in host should be a manifest placeholder like \${name}, not ${hosts.single()}")
        assertTrue("manifestPlaceholders" in buildScripts, "the Android build should set manifestPlaceholders")
        assertTrue("\"$placeholder\"" in buildScripts, "the Android build should set the placeholder \"$placeholder\"")
    }

    @Test
    fun `AC-2 the Android app builds with minimum SDK 26`() {
        assertEquals(26, sdkLevel("minSdk"))
    }

    @Test
    fun `AC-2 the Android app targets the newest stable SDK`() {
        val target = sdkLevel("targetSdk")
        assertTrue(
            target >= NEWEST_STABLE_SDK,
            "targetSdk should be at least $NEWEST_STABLE_SDK (Android 17), was $target",
        )
    }

    @Test
    fun `AC-2 the Android build puts the base URL in BuildConfig`() {
        assertTrue(
            Regex("buildConfig\\W+true").containsMatchIn(buildScripts),
            "the Android build should turn on buildConfig",
        )
        assertTrue(
            Regex("buildConfigField\\W+String\\W+BASE_URL").containsMatchIn(buildScripts),
            "the Android build should declare a String BuildConfig field BASE_URL",
        )
    }

    @Test
    fun `AC-2 the Android base URL comes from the stow baseUrl Gradle property`() {
        assertTrue("\"stow.baseUrl\"" in buildScripts, "the Android build should read the Gradle property stow.baseUrl")
    }

    @Test
    fun `AC-2 check builds the debug Android app`() {
        assertTrue(
            Regex("named\\(\"check\"\\)[\\s\\S]*?dependsOn\\(\"assembleDebug\"\\)").containsMatchIn(buildScripts),
            "the Android build should make check depend on assembleDebug",
        )
    }

    @Test
    fun `AC-2 the Android Application starts Koin with the shared modules`() {
        val name = mainApplication.android("name")
        assertTrue(name.isNotEmpty(), "the manifest should name an Application class (android:name)")
        val source = sourceOf(name.substringAfterLast('.'))
        assertTrue("startKoin" in source, "the Application should start Koin")
        assertTrue("stowModules(" in source, "the Application should load stowModules(baseUrl, platform)")
        assertTrue("BuildConfig.BASE_URL" in source, "the Application should pass BuildConfig.BASE_URL as the base URL")
    }

    @Test
    fun `AC-2 the Android main activity shows the shared app`() {
        assertTrue("StowApp(" in sourceOf("MainActivity"), "MainActivity should set StowApp() as its content")
    }

    @Test
    fun `AC-7 the Android main activity hands opened links to the shared app`() {
        assertTrue(
            "handleOpenedUrl(" in sourceOf("MainActivity"),
            "MainActivity should pass opened links to handleOpenedUrl",
        )
    }

    @Test
    fun `AC-45 the Android shell logs nothing`() {
        for (file in mainSources()) {
            val text = file.readText()
            for (call in LOG_CALLS) {
                assertTrue(call !in text, "$file should not log ($call)")
            }
        }
    }

    @Test
    fun `AC-45 the Android app declares no analytics crash-reporting or advertising SDK`() {
        val scripts = buildScripts.lowercase()
        for (sdk in TRACKING_SDKS) {
            assertTrue(sdk !in scripts, "the Android build should not use $sdk")
        }
    }

    private companion object {
        const val ANDROID_NS = "http://schemas.android.com/apk/res/android"
        const val VIEW = "android.intent.action.VIEW"
        const val DEFAULT = "android.intent.category.DEFAULT"
        const val BROWSABLE = "android.intent.category.BROWSABLE"

        /** Android 17 (API 37) is the newest stable release on 2026-12-16. */
        const val NEWEST_STABLE_SDK = 37

        /** How far after `minSdk`/`targetSdk` the value is looked for. */
        const val SDK_WINDOW = 80

        val CONST_INT = Regex("const val (\\w+)\\s*=\\s*(\\d+)")
        val PLACEHOLDER = Regex("\\$\\{(\\w+)}")
        val SOURCE_EXTENSIONS = setOf("kt", "java", "xml")
        val LOG_CALLS =
            listOf("android.util.Log", "Log.d(", "Log.i(", "Log.w(", "Log.e(", "Log.v(", "println(", "printStackTrace(")
        val TRACKING_SDKS =
            listOf(
                "firebase",
                "crashlytics",
                "sentry",
                "bugsnag",
                "appcenter",
                "amplitude",
                "mixpanel",
                "com.segment",
                "play-services-ads",
                "play-services-analytics",
            )
    }
}
