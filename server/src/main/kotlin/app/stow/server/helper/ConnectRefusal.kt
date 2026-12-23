package app.stow.server.helper

/** Why two accounts cannot be connected (spec 005 AC-9). It never says who is in the way. */
enum class ConnectRefusal {
    /** The user opened their own invitation. */
    OWN_HELPER,

    /** The user already has a helper, connected or waiting. */
    USER_HAS_HELPER,

    /** The helper already helps a user, connected or waiting. */
    HELPER_HAS_USER,
}
