package app.quartz.bridge

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Handler

enum class Feature(val key: String, val title: String) {
    HOTSPOT("hotspot", "VPN over hotspot"),
    MOCK_MARK("mock_mark", "Hide the mock mark"),
}

enum class State(val text: String) {
    ON("on"),
    CRASHED("switched off after a crash, reboot the phone to try again"),
    UNSUPPORTED("not supported by this phone's Android"),
    FAILED("couldn't start, see Vector's log"),
}

/** Waits for Android to finish starting, then answers the module's own status screen. */
@SuppressLint("PrivateApi", "DiscouragedPrivateApi")
class Responder(
    private val feature: Feature,
    private val state: State,
    private val worker: Handler,
    private val log: (String) -> Unit,
    private val onReady: ((Context) -> Unit)?,
) {
    private val inSystem = feature == Feature.MOCK_MARK
    private var waits = 0

    fun start() {
        worker.post(::poll)
    }

    private fun poll() {
        try {
            val context = if (ready()) processContext() else null
            if (context != null) {
                onReady?.invoke(context)
                register(context)
            } else if (waits++ < MAX_WAITS) {
                worker.postDelayed(::poll, WAIT_MILLIS)
            }
        } catch (error: Throwable) {
            log("${feature.key}: couldn't finish starting, $error")
        }
    }

    // sys.boot_completed keeps its "1" when only Android's services restart, which is how temporary
    // root tools load Vector, so the system process asks its own activity manager instead.
    private fun ready(): Boolean {
        if (!inSystem) return true
        val type = Class.forName("android.app.ActivityManagerInternal")
        val manager = Class.forName("com.android.server.LocalServices")
            .getMethod("getService", Class::class.java)
            .invoke(null, type) ?: return false
        return type.getMethod("isBooted").invoke(manager) == true
    }

    private fun processContext(): Context? {
        val type = Class.forName("android.app.ActivityThread")
        if (!inSystem) return type.getMethod("currentApplication").invoke(null) as Context?
        val current = type.getMethod("currentActivityThread").invoke(null) ?: return null
        return type.getMethod("getSystemContext").invoke(current) as Context?
    }

    @SuppressLint("UnspecifiedRegisterReceiverFlag")
    private fun register(context: Context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = quietly {
                getResultExtras(true).apply {
                    putInt(Ping.VERSION, BuildConfig.VERSION_CODE)
                    putString(feature.key, state.name)
                }
                resultCode = Ping.ANSWERED
            }
        }
        val filter = IntentFilter(Ping.ACTION)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.registerReceiver(receiver, filter, Ping.PERMISSION, worker, Context.RECEIVER_EXPORTED)
        } else {
            context.registerReceiver(receiver, filter, Ping.PERMISSION, worker)
        }
    }

    private companion object {
        const val WAIT_MILLIS = 1_000L
        const val MAX_WAITS = 600
    }
}
