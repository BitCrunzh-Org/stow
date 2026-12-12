package app.stow.api

/** The paths the server serves and the app calls. `/api/...` routes need a session. */
object Routes {
    const val AUTH_LINK = "/auth/link"
    const val AUTH_SESSION = "/auth/session"
    const val AUTH_SIGN_OUT = "/auth/sign-out"

    /** The page a sign-in link opens, with `?token=…`. */
    const val SIGN_IN = "/sign-in"
    const val ME = "/api/me"
    const val ACTIONS = "/api/actions"
    const val CHANGES = "/api/changes"
    const val PUSH_PREVIEW = "/api/push-preview"

    /** Every move of one task; `{id}` is the task id. */
    const val TASK_MOVES = "/api/tasks/{id}/moves"
}
