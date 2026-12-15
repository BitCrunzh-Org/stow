package app.stow.client.auth

/**
 * An in-memory [TokenStore] for tests (T-4). The real stores are the
 * Keychain and Android Keystore `actual`s of T-5.
 */
class FakeTokenStore(
    private var token: String? = null,
) : TokenStore {
    override suspend fun get(): String? = token

    override suspend fun set(token: String) {
        this.token = token
    }

    override suspend fun clear() {
        token = null
    }
}
