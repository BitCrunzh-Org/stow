package app.stow.ui.di

import app.stow.client.auth.SessionManager
import app.stow.client.net.StowApi
import app.stow.client.store.DriverFactory
import app.stow.client.store.LocalStore
import app.stow.client.store.SqlDelightStore
import app.stow.client.sync.ActionQueue
import app.stow.client.sync.SyncEngine
import app.stow.ui.OpenedLinks
import org.koin.core.module.Module
import org.koin.dsl.module
import org.koin.dsl.onClose

/**
 * The client parts as one of each for the whole app (plan 003 `di`), so every
 * view sees the same store and sync engine. The app shell passes the server's
 * [baseUrl] and a [platform] module that provides `DriverFactory`,
 * `TokenStore`, `HttpClientEngine` and `kotlin.time.Clock`.
 */
fun stowModules(
    baseUrl: String,
    platform: Module,
): List<Module> = listOf(platform, clientModule(baseUrl))

private fun clientModule(baseUrl: String): Module =
    module {
        single<LocalStore> { SqlDelightStore(get<DriverFactory>().createDriver()) }
        single { StowApi(baseUrl, get(), get()) } onClose { it?.close() }
        single { ActionQueue(get(), get()) }
        single { SyncEngine(get(), get(), get(), get()) }
        single { SessionManager(get(), get(), get()) }
        single { OpenedLinks() }
    }
