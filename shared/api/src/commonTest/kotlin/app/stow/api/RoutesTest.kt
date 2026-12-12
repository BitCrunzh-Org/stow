package app.stow.api

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * T-2 (spec 003, supports AC-5, AC-6, AC-10, AC-14, AC-15, AC-28, AC-38): the
 * route paths shared by the server and the app, matching the paths the
 * slice 002 server serves today (`/api/...` routes are mounted under `/api`).
 */
class RoutesTest {
    @Test
    fun `AC-5 Routes names the sign-in link request path`() {
        assertEquals("/auth/link", Routes.AUTH_LINK)
    }

    @Test
    fun `AC-6 Routes names the session path`() {
        assertEquals("/auth/session", Routes.AUTH_SESSION)
    }

    @Test
    fun `AC-6 Routes names the sign-in page path the link opens`() {
        assertEquals("/sign-in", Routes.SIGN_IN)
    }

    @Test
    fun `AC-10 Routes names the sign-out and account paths`() {
        assertEquals("/auth/sign-out", Routes.AUTH_SIGN_OUT)
        assertEquals("/api/me", Routes.ME)
    }

    @Test
    fun `AC-14 Routes names the actions path`() {
        assertEquals("/api/actions", Routes.ACTIONS)
    }

    @Test
    fun `AC-15 Routes names the changes path`() {
        assertEquals("/api/changes", Routes.CHANGES)
    }

    @Test
    fun `AC-28 Routes names the push preview path`() {
        assertEquals("/api/push-preview", Routes.PUSH_PREVIEW)
    }

    @Test
    fun `AC-38 Routes names the task moves path with an id placeholder`() {
        assertEquals("/api/tasks/{id}/moves", Routes.TASK_MOVES)
    }
}
