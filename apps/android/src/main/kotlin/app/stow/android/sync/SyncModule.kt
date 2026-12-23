package app.stow.android.sync

import android.content.Context
import app.stow.client.auth.TokenStore
import app.stow.client.sync.BackgroundSync
import app.stow.client.sync.SyncSchedule
import org.koin.core.module.Module
import org.koin.dsl.module

/** The Android background sync pieces (spec 004 T-14): the WorkManager schedule and the run its worker makes. */
fun syncModule(context: Context): Module =
    module {
        single<SyncSchedule> { WorkManagerSyncSchedule(context) }
        single {
            val tokens = get<TokenStore>()
            BackgroundSync(get(), get(), signedIn = tokens::hasSession)
        }
    }

/** Whether a session token is stored, the "signed in" of a process without UI. */
suspend fun TokenStore.hasSession(): Boolean = get() != null
