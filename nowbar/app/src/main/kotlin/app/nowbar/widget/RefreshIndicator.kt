package app.nowbar.widget

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.SystemClock
import androidx.core.content.edit

object RefreshIndicator {
    private const val PREFS = "refresh_indicator"
    private const val KEY = "since"

    // A refresh that never reports back must not spin forever; Scheduler.endSpinnerLater redraws after this.
    const val MAX_MS = 60_000L

    fun start(context: Context): Boolean { // offline, the refresh waits for the network, maybe for hours
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val online = cm?.getNetworkCapabilities(cm.activeNetwork)
            ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
        if (online) prefs(context).edit { putLong(KEY, SystemClock.elapsedRealtime()) }
        return online
    }

    fun stop(context: Context) = prefs(context).edit { remove(KEY) }

    fun isOn(context: Context): Boolean {
        val since = prefs(context).getLong(KEY, -1L)
        return since >= 0 && SystemClock.elapsedRealtime() - since in 0..MAX_MS
    }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
