package app.stow.client.auth

/**
 * Where the session token lives (plan 003 `auth/TokenStore.kt`, AC-8). The
 * secure platform stores are T-5; [app.stow.client.net.StowApi] reads the
 * token from here on every call.
 */
interface TokenStore {
    /** The session token, or null when signed out. */
    suspend fun get(): String?

    suspend fun set(token: String)

    suspend fun clear()
}
