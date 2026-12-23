package app.stow.android

import android.app.Application
import android.content.Context
import app.stow.android.auth.KeystoreTokenCipher
import app.stow.android.auth.KeystoreTokenStore
import app.stow.android.auth.PrivateTokenPrefs
import app.stow.android.reminders.reminderModule
import app.stow.client.auth.TokenStore
import app.stow.client.reminders.ReminderSync
import app.stow.client.store.DriverFactory
import app.stow.ui.di.stowModules
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.android.Android
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.koin.core.context.startKoin
import org.koin.core.module.Module
import org.koin.dsl.module
import kotlin.time.Clock

/**
 * Starts Koin with the shared modules, the server's base URL and the Android pieces (plan 003 "App shells";
 * AC-2), and keeps the reminders in step with the shown plan for as long as the process runs (spec 004 AC-9).
 */
class StowApplication : Application() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onCreate() {
        super.onCreate()
        val koin = startKoin { modules(stowModules(BuildConfig.BASE_URL, androidModule(this@StowApplication))) }.koin
        val _ = koin.get<ReminderSync>().start(scope)
    }
}

private fun androidModule(context: Context): Module =
    module {
        includes(reminderModule(context))
        single { DriverFactory(context) }
        single<TokenStore> { KeystoreTokenStore(KeystoreTokenCipher(), PrivateTokenPrefs(context)) }
        single<HttpClientEngine> { Android.create() }
        single<Clock> { Clock.System }
    }
