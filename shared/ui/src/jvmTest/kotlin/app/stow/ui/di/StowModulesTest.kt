package app.stow.ui.di

import app.stow.client.auth.SessionManager
import app.stow.client.auth.TokenStore
import app.stow.client.helpers.Helpers
import app.stow.client.net.StowApi
import app.stow.client.store.DriverFactory
import app.stow.client.store.LocalStore
import app.stow.client.sync.ActionQueue
import app.stow.client.sync.SyncEngine
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import io.ktor.http.Url
import kotlinx.coroutines.runBlocking
import org.koin.core.KoinApplication
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * T-16 Koin modules (plan 003 `shared/ui` `di`: "Koin modules (client, view
 * models); app shells pass base URL and platform pieces").
 *
 * API (names chosen by these tests): in package `app.stow.ui.di`,
 * `fun stowModules(baseUrl: String, platform: Module): List<Module>`, where the
 * app shell's `platform` module provides `DriverFactory`, `TokenStore`,
 * `HttpClientEngine` and `kotlin.time.Clock`.
 *
 * Needs `ktor-client-mock` (in the catalog) on the `shared/ui` JVM test classpath.
 */
class StowModulesTest {
    private val requests = mutableListOf<Url>()
    private val engine =
        MockEngine { request ->
            requests += request.url
            respond("", HttpStatusCode.Unauthorized)
        }

    private val tokens =
        object : TokenStore {
            var token: String? = null

            override suspend fun get(): String? = token

            override suspend fun set(token: String) {
                this.token = token
            }

            override suspend fun clear() {
                token = null
            }
        }

    private val fixedClock =
        object : Clock {
            override fun now(): Instant = Instant.parse("2026-12-16T08:00:00Z")
        }

    private val platform =
        module {
            single { DriverFactory() }
            single<TokenStore> { tokens }
            single<HttpClientEngine> { engine }
            single<Clock> { fixedClock }
        }

    private val app: KoinApplication = koinApplication { modules(stowModules("https://stow.example.org", platform)) }

    @AfterTest
    fun close() = app.close()

    @Test
    fun `AC-21 the app modules build every client part from the platform pieces`() {
        val koin = app.koin
        koin.get<LocalStore>()
        koin.get<StowApi>()
        koin.get<ActionQueue>()
        koin.get<SyncEngine>()
        koin.get<SessionManager>()
    }

    @Test
    fun `AC-16 the app has one sync engine and one store so every view sees the same plan`() {
        val koin = app.koin
        assertSame(koin.get<SyncEngine>(), koin.get<SyncEngine>())
        assertSame(koin.get<LocalStore>(), koin.get<LocalStore>())
        assertSame(koin.get<SessionManager>(), koin.get<SessionManager>())
    }

    @Test
    fun `slice 005 AC-6 the app has one Helpers so an invitation stays when its page is left`() {
        assertSame(app.koin.get<Helpers>(), app.koin.get<Helpers>())
    }

    @Test
    fun `AC-21 the API talks to the base URL the app shell passes`() {
        // StowApi sends nothing without a session token (AC-8), so give it one.
        tokens.token = "t"
        runBlocking { app.koin.get<StowApi>().me() }

        assertEquals("stow.example.org", requests.single().host)
    }
}
