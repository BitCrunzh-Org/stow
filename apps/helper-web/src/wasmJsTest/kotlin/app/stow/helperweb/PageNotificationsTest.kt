// detekt leaves its size and naming rules out of commonTest and jvmTest, but does not know wasmJsTest.
@file:Suppress("FunctionNaming", "TooManyFunctions")

package app.stow.helperweb

import app.stow.client.helper.NotificationPermission
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.time.Duration.Companion.seconds

/**
 * T-23 the browser's notifications (spec 005 AC-37, AC-38), in a real browser with a stand-in for its `Notification`,
 * as a headless one has nobody to ask and no place to show them. That they look right is checked by the owner.
 *
 * API (name chosen here): `internal class PageNotifications : BrowserNotifications`, without parameters. `Main` makes
 * one and gives it to `HelperApp`, and its `permission` to `HelperPlanHolder`.
 * - `permission` is `Notification.permission`: `default` is `NOT_ASKED`, `granted` `ALLOWED` and `denied` `BLOCKED`.
 *   Without `Notification`, as in Safari on an iPhone, it is `UNSUPPORTED`. It is read again when the browser has asked
 *   and each time the page comes into view, as the helper may have been in the browser's settings.
 * - `show` makes a `Notification` with the title, one `tag` for all and no `body`. A press on it brings the page
 *   forward (`window.focus()`), closes it and calls `onOpen`.
 * - Chrome on Android has `Notification`, but `new Notification` throws. From then on `permission` is `UNSUPPORTED`.
 */
class PageNotificationsTest {
    @BeforeTest
    fun standIn() = replaceNotification()

    @AfterTest
    fun putBack() {
        restoreNotification()
        forgetVisibility()
    }

    private suspend fun PageNotifications.awaitPermission(expected: NotificationPermission) {
        // The browser's test runner gives up after 2 seconds.
        withTimeoutOrNull(1.5.seconds) { permission.first { it == expected } }
        assertEquals(expected, permission.value)
    }

    @Test
    fun `AC-37 the permission is what the browser says and opening the page asks for nothing`() {
        mapOf(
            "default" to NotificationPermission.NOT_ASKED,
            "granted" to NotificationPermission.ALLOWED,
            "denied" to NotificationPermission.BLOCKED,
        ).forEach { (says, expected) ->
            setPermission(says)
            assertEquals(expected, PageNotifications().permission.value, says)
        }
        assertEquals(0, timesAsked())
    }

    @Test
    fun `AC-38 a browser without notifications says so and nothing breaks`() {
        removeNotification()
        val notifications = PageNotifications()

        notifications.ask()
        notifications.show("Noget") {}

        assertEquals(NotificationPermission.UNSUPPORTED, notifications.permission.value)
    }

    @Test
    fun `AC-37 the browser asks at once and its answer is the permission`() =
        inPage {
            mapOf(
                "granted" to NotificationPermission.ALLOWED,
                "denied" to NotificationPermission.BLOCKED,
            ).forEach { (answer, expected) ->
                setPermission("default")
                val before = timesAsked()
                val notifications = PageNotifications()

                answerWith(answer)
                notifications.ask()

                assertEquals(before + 1, timesAsked(), "asked in the very press")
                notifications.awaitPermission(expected)
            }
        }

    @Test
    fun `AC-37 a permission changed in the browser's settings is known when the page comes into view`() {
        setPermission("denied")
        val notifications = PageNotifications()

        setVisibility("hidden")
        setPermission("granted")
        setVisibility("visible")

        assertEquals(NotificationPermission.ALLOWED, notifications.permission.value)
    }

    @Test
    fun `AC-38 a notification is the title alone and the next one takes its place`() {
        setPermission("granted")
        val notifications = PageNotifications()

        notifications.show("Noget i Saras plan") {}
        notifications.show("Noget i Saras plan") {}

        assertEquals(2, timesShown())
        assertEquals("Noget i Saras plan", shownTitle())
        assertEquals("", shownOption("body"))
        assertEquals("", shownOption("data"))
        val tag = shownOption("tag")
        assertNotEquals("", tag)
        PageNotifications().show("Noget i Lars' plan") {}
        assertEquals(tag, shownOption("tag"), "another tab has the same")
    }

    @Test
    fun `AC-38 a press brings the page forward and opens it and takes the notification away`() {
        setPermission("granted")
        var opened = 0
        PageNotifications().show("Noget") { opened++ }
        assertEquals("", pressed(), "before the press")

        press()

        assertEquals("close focus", pressed())
        assertEquals(1, opened)
    }

    @Test
    fun `AC-38 nothing is shown while the browser does not allow it`() {
        listOf("default", "denied").forEach { says ->
            setPermission(says)
            PageNotifications().show("Noget") {}
        }

        assertEquals(0, timesShown())
        assertEquals(0, timesAsked())
    }

    @Test
    fun `AC-38 a browser that refuses to make one is one that cannot show them`() {
        setPermission("granted")
        throwWhenMade()
        val notifications = PageNotifications()

        notifications.show("Noget") {}
        assertEquals(NotificationPermission.UNSUPPORTED, notifications.permission.value)

        setVisibility("hidden")
        setVisibility("visible")
        assertEquals(NotificationPermission.UNSUPPORTED, notifications.permission.value, "it still cannot")
        notifications.show("Noget") {}
    }
}
