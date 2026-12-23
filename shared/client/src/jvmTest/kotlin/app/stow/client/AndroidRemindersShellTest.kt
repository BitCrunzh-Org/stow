package app.stow.client

import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Spec 004 T-13 the Android reminder pieces in `apps/android` (AC-9, AC-10, AC-13, AC-14): static checks of
 * the manifest and the app's wiring that need no Android SDK, so they run in the agent sandbox as well as in
 * CI (as [AndroidShellTest]). The behaviour itself is tested in `apps/android/src/test` with fakes.
 *
 * What the tests expect:
 * - `uses-permission` for `POST_NOTIFICATIONS` (Android 13+), `SCHEDULE_EXACT_ALARM` (Android 12+; asked on
 *   Android 14+) and `RECEIVE_BOOT_COMPLETED`.
 * - Receivers whose intent filters cover `BOOT_COMPLETED`, `TIME_SET`, `TIMEZONE_CHANGED` and
 *   `SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED` (AC-9 reschedule triggers).
 * - Every receiver that does not listen for one of those system broadcasts (the alarm receiver and the
 *   notification-button receiver) has `android:exported="false"`, so no other app can fire a reminder or
 *   press Done for the user (design §8, permissions).
 * - The app's main sources make an `AndroidReminderScheduler`, start a `ReminderSync` with it (AC-9 "on app
 *   start"), provide it as the `ExactAlarms` answer for the Reminders settings page (AC-10), build the
 *   notification text with `NotificationText` from `shared/ui` (AC-7, AC-23), and answer buttons through
 *   `NotificationAnswers` (AC-13, AC-14).
 */
class AndroidRemindersShellTest {
    private fun repoRoot(): File {
        val start = File(System.getProperty("user.dir")).absoluteFile
        return generateSequence(start) { it.parentFile }
            .firstOrNull { File(it, "settings.gradle.kts").isFile && File(it, "shared/planner").isDirectory }
            ?: error("No repository root with settings.gradle.kts above $start")
    }

    private val app by lazy { File(repoRoot(), "apps/android") }

    private val manifest: Element by lazy {
        val file = File(app, "src/main/AndroidManifest.xml")
        val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
        factory.newDocumentBuilder().parse(file).documentElement
    }

    private fun Element.android(name: String): String = getAttributeNS(ANDROID_NS, name)

    private fun Element.children(tag: String): List<Element> {
        val nodes = getElementsByTagName(tag)
        return (0 until nodes.length).map { nodes.item(it) as Element }
    }

    private val receivers by lazy { manifest.children("receiver") }

    private fun Element.filterActions(): Set<String> =
        children("intent-filter").flatMap { filter -> filter.children("action").map { it.android("name") } }.toSet()

    private val mainSources: String by lazy {
        File(app, "src/main")
            .walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .joinToString("\n") { it.readText() }
    }

    @Test
    fun `AC-10 the Android app may post notifications and set exact alarms`() {
        val permissions = manifest.children("uses-permission").map { it.android("name") }.toSet()

        for (permission in listOf(POST_NOTIFICATIONS, SCHEDULE_EXACT_ALARM)) {
            assertTrue(permission in permissions, "the manifest should ask for $permission")
        }
    }

    @Test
    fun `AC-9 the Android app hears when the phone has booted`() {
        val permissions = manifest.children("uses-permission").map { it.android("name") }.toSet()

        assertTrue(RECEIVE_BOOT_COMPLETED in permissions, "the manifest should ask for $RECEIVE_BOOT_COMPLETED")
    }

    @Test
    fun `AC-9 a receiver reschedules after a reboot and when the clock or time zone changes`() {
        val heard = receivers.flatMap { it.filterActions() }.toSet()

        for (action in RESCHEDULE_ACTIONS) {
            assertTrue(action in heard, "a <receiver> should listen for $action")
        }
    }

    @Test
    fun `AC-13 the alarm and button receivers cannot be called by other apps`() {
        val own = receivers.filter { receiver -> receiver.filterActions().none { it in RESCHEDULE_ACTIONS } }
        assertTrue(own.size >= 2, "the manifest should declare the alarm receiver and the notification-button receiver")

        for (receiver in own) {
            assertTrue(receiver.android("exported") == "false", "${receiver.android("name")} should not be exported")
        }
    }

    @Test
    fun `AC-9 the Android app starts rescheduling reminders with the Android scheduler`() {
        val scheduler = Regex("""\bAndroidReminderScheduler\s*\(""")
        assertTrue(scheduler.containsMatchIn(mainSources), "the app makes an AndroidReminderScheduler")
        assertTrue(Regex("""\bReminderSync\s*\(""").containsMatchIn(mainSources), "the app makes a ReminderSync")
        assertTrue(Regex("""\.start\s*\(""").containsMatchIn(mainSources), "the app starts the ReminderSync")
    }

    @Test
    fun `AC-10 the Android app gives the settings page the exact-alarm answer`() {
        assertTrue(Regex("""\bExactAlarms\b""").containsMatchIn(mainSources), "the app should provide ExactAlarms")
    }

    @Test
    fun `AC-13 the Android app answers notification buttons through NotificationAnswers`() {
        val answers = Regex("""\bNotificationAnswers\s*\(""")
        assertTrue(answers.containsMatchIn(mainSources), "the app makes NotificationAnswers for the buttons")
    }

    @Test
    fun `AC-7 the Android notifications take their words from NotificationText`() {
        val text = Regex("""\bNotificationText\b""")
        assertTrue(text.containsMatchIn(mainSources), "the app takes notification words from NotificationText")
    }

    private companion object {
        const val ANDROID_NS = "http://schemas.android.com/apk/res/android"
        const val POST_NOTIFICATIONS = "android.permission.POST_NOTIFICATIONS"
        const val SCHEDULE_EXACT_ALARM = "android.permission.SCHEDULE_EXACT_ALARM"
        const val RECEIVE_BOOT_COMPLETED = "android.permission.RECEIVE_BOOT_COMPLETED"
        val RESCHEDULE_ACTIONS =
            setOf(
                "android.intent.action.BOOT_COMPLETED",
                "android.intent.action.TIME_SET",
                "android.intent.action.TIMEZONE_CHANGED",
                "android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED",
            )
    }
}
