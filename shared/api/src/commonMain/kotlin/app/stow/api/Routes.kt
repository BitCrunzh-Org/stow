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

    /** The helper's changes to that plan; the body and the answer are those of [ACTIONS]. */
    const val HELPER_ACTIONS = "/api/helper/actions"

    /** What a push of the rest of that user's day would do now. */
    const val HELPER_PUSH_PREVIEW = "/api/helper/push-preview"

    /** What the helper marks Handled in Attention. */
    const val HELPER_HANDLED = "/api/helper/handled"

    /** How the helper wants their alerts. */
    const val HELPER_ALERT_SETTINGS = "/api/helper/alert-settings"

    /** The user's own side of the connection: their invitation, their helper and what the helper asks for. */
    const val HELPERS = "/api/helpers"
    const val HELPERS_INVITATION = "/api/helpers/invitation"
    const val HELPERS_CONNECTION = "/api/helpers/connection"

    /** Temporary setup rights for the helper, and pausing them. */
    const val HELPERS_SETUP = "/api/helpers/setup"
    const val HELPERS_PAUSE = "/api/helpers/pause"

    /** What the helper changed, newest first; with `?before=<id>` the entries older than that one. */
    const val HELPERS_ACTIVITY = "/api/helpers/activity"

    /** The alerts the helper was sent, newest first, in pages as [HELPERS_ACTIVITY]. */
    const val HELPERS_ALERTS = "/api/helpers/alerts"

    /** What the user's helper sees now: the same answer as [HELPER_PLAN]. */
    const val HELPERS_PREVIEW = "/api/helpers/preview"

    /** Whether the user is asked before a task the helper adds is in the plan. */
    const val HELPERS_ASK_FIRST = "/api/helpers/ask-first"

    /** The tasks that wait for the user, and the user's answer to one; `{id}` is the proposal id. */
    const val HELPERS_PROPOSALS = "/api/helpers/proposals"
    const val HELPERS_PROPOSAL = "/api/helpers/proposals/{id}"

    /** The user's answer to a request for permissions; `{id}` is the request id. */
    const val HELPERS_REQUEST = "/api/helpers/requests/{id}"

    /** The helper's side: typing the code, answering the offer, the connection and asking for more. */
    const val HELPER_INVITATION = "/api/helper/invitation"
    const val HELPER_ANSWER = "/api/helper/answer"
    const val HELPER_CONNECTION = "/api/helper/connection"
    const val HELPER_CONNECTION_SEEN = "/api/helper/connection/seen"
    const val HELPER_REQUESTS = "/api/helper/requests"
}
