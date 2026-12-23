package app.stow.api

/** The paths the server serves and the app calls. `/api/...` routes need a session. */
object Routes {
    const val AUTH_LINK = "/auth/link"
    const val AUTH_SESSION = "/auth/session"
    const val AUTH_SIGN_OUT = "/auth/sign-out"

    /** The page a sign-in link opens, with `?token=…`. */
    const val SIGN_IN = "/sign-in"

    /** The helper web app; a sign-in link asked for there opens it with `#token=…`. */
    const val HELPER = "/helper"

    /** iOS universal links file for the sign-in link (served only when configured). */
    const val APPLE_APP_SITE_ASSOCIATION = "/.well-known/apple-app-site-association"

    /** Android App Links file for the sign-in link (served only when configured). */
    const val ASSET_LINKS = "/.well-known/assetlinks.json"
    const val ME = "/api/me"
    const val ACTIONS = "/api/actions"
    const val CHANGES = "/api/changes"
    const val PUSH_PREVIEW = "/api/push-preview"

    /** Every move of one task; `{id}` is the task id. */
    const val TASK_MOVES = "/api/tasks/{id}/moves"

    /** Everything a helper sees of the plan of the user they help. */
    const val HELPER_PLAN = "/api/helper/plan"
}
