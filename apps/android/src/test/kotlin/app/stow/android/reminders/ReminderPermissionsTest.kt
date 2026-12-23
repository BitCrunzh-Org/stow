package app.stow.android.reminders

import app.stow.android.reminders.Kit.appointment
import app.stow.android.reminders.Kit.planOf
import app.stow.android.reminders.Kit.planned
import app.stow.client.reminders.PlannedNotification
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * T-13 the permission flow (spec 004 AC-10; ADR-0008, ADR-0013): which permission the app explains and then
 * asks for, decided in plain Kotlin; the activity shows the explanation screen and then the system request.
 *
 * API (names chosen by these tests), in `app.stow.android.reminders`:
 * - `enum class PermissionAsk { NOTIFICATIONS, EXACT_ALARMS }`
 * - `interface PermissionMarks { fun asked(ask: PermissionAsk): Boolean; fun markAsked(ask: PermissionAsk) }`
 *   (kept on the phone across app starts)
 * - `class ReminderPermissions(sdk: Int, notificationsGranted: () -> Boolean, exactAlarmsAllowed: () -> Boolean,
 *   marks: PermissionMarks)` with `fun next(notifications: List<PlannedNotification>): PermissionAsk?` (null:
 *   ask nothing now) and `fun asked(ask: PermissionAsk)` (records that the explanation and request were shown).
 *
 * Readings chosen:
 * - Notification permission exists from Android 13 (API 33); it is asked the first time there is a reminder
 *   to schedule, and only that once: after a refusal the app does not ask again (Android itself stops showing
 *   the request after refusals). The fallback for refused notifications is not in the spec.
 * - The exact-alarm request is asked on Android 14 (API 34) and later, at the same moment (a reminder to
 *   schedule; ADR-0008 says "during setup", the spec gives no other moment), after the notification
 *   permission, and once; after a refusal the app falls back to inexact alarms and says so in settings (the
 *   note is [AndroidReminderSchedulerTest] and T-12).
 * - The explanation screen's words are not in the spec; they are Compose resources (AC-23) and are checked in
 *   the walk-through (AC-25).
 */
class ReminderPermissionsTest {
    private val marks = FakePermissionMarks()
    private var notificationsGranted = false
    private var exactAllowed = false
    private val due: List<PlannedNotification> = planned(planOf(appointment("dentist", 12)))

    private fun permissions(sdk: Int) = ReminderPermissions(sdk, { notificationsGranted }, { exactAllowed }, marks)

    @Test
    fun `AC-10 on Android 13 the notification permission is asked when the first reminder is due`() {
        assertEquals(PermissionAsk.NOTIFICATIONS, permissions(sdk = 33).next(due))
    }

    @Test
    fun `AC-10 nothing is asked while there is no reminder to schedule`() {
        assertNull(permissions(sdk = 35).next(emptyList()))
    }

    @Test
    fun `AC-10 the notification permission is asked only once`() {
        val flow = permissions(sdk = 33)
        flow.asked(PermissionAsk.NOTIFICATIONS)

        assertNull(flow.next(due))
    }

    @Test
    fun `AC-10 the notification permission is remembered as asked after an app restart`() {
        permissions(sdk = 33).asked(PermissionAsk.NOTIFICATIONS)

        assertNull(permissions(sdk = 33).next(due))
    }

    @Test
    fun `AC-10 before Android 13 the notification permission is never asked`() {
        notificationsGranted = true

        assertNull(permissions(sdk = 32).next(due))
    }

    @Test
    fun `AC-10 a granted notification permission is not asked for`() {
        notificationsGranted = true
        exactAllowed = true

        assertNull(permissions(sdk = 36).next(due))
    }

    @Test
    fun `AC-10 on Android 14 the exact-alarm permission is asked when it is not allowed`() {
        notificationsGranted = true

        assertEquals(PermissionAsk.EXACT_ALARMS, permissions(sdk = 34).next(due))
    }

    @Test
    fun `AC-10 the notification permission is asked before the exact-alarm permission`() {
        val flow = permissions(sdk = 34)

        assertEquals(PermissionAsk.NOTIFICATIONS, flow.next(due))
        flow.asked(PermissionAsk.NOTIFICATIONS)
        notificationsGranted = true
        assertEquals(PermissionAsk.EXACT_ALARMS, flow.next(due))
    }

    @Test
    fun `AC-10 a refused exact-alarm permission is not asked again`() {
        notificationsGranted = true
        val flow = permissions(sdk = 34)
        flow.asked(PermissionAsk.EXACT_ALARMS)

        assertNull(flow.next(due))
    }

    @Test
    fun `AC-10 before Android 14 the exact-alarm permission is not asked`() {
        notificationsGranted = true

        assertNull(permissions(sdk = 33).next(due))
    }
}
