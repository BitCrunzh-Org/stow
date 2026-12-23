package app.stow.android.sync

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import app.stow.client.sync.SyncEngine

/**
 * Syncs at once when the app comes to the foreground or the network comes back (spec 004 AC-21; slice 003
 * AC-15): while the observed screen is started it tells [engine] about the foreground and listens to the
 * default network; stopped, the engine's timer stops and the listening ends.
 */
class ForegroundSync(
    context: Context,
    private val engine: SyncEngine,
) : DefaultLifecycleObserver {
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private var listening = false

    private val network =
        object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                engine.onNetworkBack()
            }
        }

    override fun onStart(owner: LifecycleOwner) {
        engine.onForeground()
        if (!listening) connectivity.registerDefaultNetworkCallback(network)
        listening = true
    }

    override fun onStop(owner: LifecycleOwner) {
        if (listening) connectivity.unregisterNetworkCallback(network)
        listening = false
        engine.onBackground()
    }
}
