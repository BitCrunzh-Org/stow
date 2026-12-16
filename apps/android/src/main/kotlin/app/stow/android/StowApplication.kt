package app.stow.android

import android.app.Application
import android.content.Context
import app.stow.client.auth.TokenStore
import app.stow.client.store.DriverFactory
import app.stow.ui.di.stowModules
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.android.Android
import org.koin.core.context.startKoin
import org.koin.core.module.Module
import org.koin.dsl.module
import kotlin.time.Clock

/** Starts Koin with the shared modules, the server's base URL and the Android pieces (plan 003 "App shells"; AC-2). */
class StowApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        startKoin { modules(stowModules(BuildConfig.BASE_URL, androidModule(this@StowApplication))) }
    }
}

private fun androidModule(context: Context): Module =
    module {
        single { DriverFactory(context) }
        // Until T-5 brings the Keystore-backed store, the session lives only while the app runs.
        single<TokenStore> { MemoryTokenStore() }
        single<HttpClientEngine> { Android.create() }
        single<Clock> { Clock.System }
    }
