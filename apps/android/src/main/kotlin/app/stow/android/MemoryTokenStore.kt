package app.stow.android

import app.stow.client.auth.TokenStore

/**
 * Keeps the session token in memory only, so it never reaches disk or a
 * backup (AC-44). A stand-in until T-5's Android Keystore token store; the
 * user signs in again after the app process ends.
 */
internal class MemoryTokenStore : TokenStore {
    @Volatile
    private var token: String? = null

    override suspend fun get(): String? = token

    override suspend fun set(token: String) {
        this.token = token
    }

    override suspend fun clear() {
        token = null
    }
}
