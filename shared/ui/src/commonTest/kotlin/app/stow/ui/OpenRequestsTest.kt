package app.stow.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * Spec 004 T-13 (AC-15): a tapped reminder opens the app on that task's sheet, a tapped daily bundle opens
 * Today. The phone's app shell hands the tap to one holder in `shared/ui` (as with [OpenedLinks]); the main
 * screen takes it from there and marks it taken, so it opens once only.
 *
 * API (names chosen by these tests), package `app.stow.ui`:
 * - `sealed interface OpenRequest` with `data class TaskSheet(val occurrenceId: String)` and
 *   `data object Today`
 * - `class OpenRequests` (one per app, Koin `single`) with `val pending: StateFlow<OpenRequest?>`,
 *   `fun open(request: OpenRequest)` and `fun taken(request: OpenRequest)`; a newer request opened meanwhile
 *   stays pending
 * - `fun handleOpenRequest(request: OpenRequest)` next to `handleOpenedUrl` in `App.kt`, for the app shells
 *
 * T-13a (OQ-5, issue 180): the morning note is a notification now, and tapping it opens Week, so
 * `OpenRequest` gains `data object Week`. A tapped question opens Today (`OpenRequest.Today`), where its card
 * is answered.
 */
class OpenRequestsTest {
    @Test
    fun `AC-15 nothing is pending before any reminder is tapped`() {
        assertNull(OpenRequests().pending.value)
    }

    @Test
    fun `AC-15 a tapped reminder keeps the request for its task sheet`() {
        val requests = OpenRequests()

        requests.open(OpenRequest.TaskSheet("occ-laundry"))

        assertEquals(OpenRequest.TaskSheet("occ-laundry"), requests.pending.value)
    }

    @Test
    fun `AC-15 a tapped daily bundle keeps the request for Today`() {
        val requests = OpenRequests()

        requests.open(OpenRequest.Today)

        assertEquals(OpenRequest.Today, requests.pending.value)
    }

    @Test
    fun `AC-15 the latest tap wins`() {
        val requests = OpenRequests()

        requests.open(OpenRequest.Today)
        requests.open(OpenRequest.TaskSheet("occ-medicine"))

        assertEquals(OpenRequest.TaskSheet("occ-medicine"), requests.pending.value)
    }

    @Test
    fun `AC-15 a request the app has opened is cleared so it opens once only`() {
        val requests = OpenRequests()
        requests.open(OpenRequest.TaskSheet("occ-laundry"))

        requests.taken(OpenRequest.TaskSheet("occ-laundry"))

        assertNull(requests.pending.value)
    }

    @Test
    fun `AC-15 taking an old request keeps a newer tap made meanwhile`() {
        val requests = OpenRequests()
        requests.open(OpenRequest.TaskSheet("occ-laundry"))
        requests.open(OpenRequest.Today)

        requests.taken(OpenRequest.TaskSheet("occ-laundry"))

        assertEquals(OpenRequest.Today, requests.pending.value)
    }

    @Test
    fun `AC-15 a tapped morning note keeps the request for Week`() {
        val requests = OpenRequests()

        requests.open(OpenRequest.Week)

        assertEquals(OpenRequest.Week, requests.pending.value)
    }

    @Test
    fun `AC-15 a question tapped after the morning note wins and asks for Today`() {
        val requests = OpenRequests()

        requests.open(OpenRequest.Week)
        requests.open(OpenRequest.Today)

        assertEquals(OpenRequest.Today, requests.pending.value)
    }

    @Test
    fun `AC-15 taking the Week request clears it`() {
        val requests = OpenRequests()
        requests.open(OpenRequest.Week)

        requests.taken(OpenRequest.Week)

        assertNull(requests.pending.value)
    }
}
