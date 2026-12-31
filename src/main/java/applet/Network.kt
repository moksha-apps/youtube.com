package applet

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Whether the phone has any network. It says nothing about whether YouTube answers. */
class Reach(context: Context) {
    private val manager = context.getSystemService(ConnectivityManager::class.java)
    var offline by mutableStateOf(manager != null && manager.activeNetwork == null)
        private set
    private val news = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) { offline = false }
        override fun onLost(network: Network) { offline = true }
    }
    init { manager?.registerDefaultNetworkCallback(news, Handler(Looper.getMainLooper())) }
    fun end() { runCatching { manager?.unregisterNetworkCallback(news) } }
}
